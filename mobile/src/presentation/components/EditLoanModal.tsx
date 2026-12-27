import React, { useEffect, useMemo, useState } from 'react';
import {
  Alert,
  KeyboardAvoidingView,
  Modal,
  Platform,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  TouchableOpacity,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import {
  Calendar,
  ChevronLeft,
  ChevronRight,
  Edit3,
  ShieldCheck,
  X,
} from 'lucide-react-native';
import { Customer, Installment, Loan, LoanFrequency, UserRole } from '../../core/domain/types';
import { addDays as addDaysToDate, formatCOP } from '../../core/config/business-rules';
import {
  calculateLoanSummary,
  calculatePaperworkFee,
  computeDefaultFirstDueDate,
  getNextAgreedWeekdayDate,
  getUpcomingWeekdayDate,
  reschedulePendingInstallmentDates,
} from '../../core/domain/calculator';
import { localStore } from '../../infrastructure/storage/local-store';
import { COLORS, FONT_FAMILY } from '../theme/colors';

export type EditLoanModalMode = 'EDIT_UNPAID' | 'RESCHEDULE_DATES';

interface EditLoanModalProps {
  visible: boolean;
  mode: EditLoanModalMode;
  customer: Customer | null;
  loan: Loan | null;
  installments: Installment[];
  todayStr: string;
  userRole: UserRole;
  userId: string;
  onClose: () => void;
  onSuccess: (message: string) => void;
}

const WEEKDAYS: Array<{ label: string; dow: number }> = [
  { label: 'Lun', dow: 1 },
  { label: 'Mar', dow: 2 },
  { label: 'Mié', dow: 3 },
  { label: 'Jue', dow: 4 },
  { label: 'Vie', dow: 5 },
  { label: 'Sáb', dow: 6 },
];

const FREQ_OPTIONS: Array<{
  key: LoanFrequency;
  label: string;
  unitLabel: string;
  defaultCount: number;
  quickCounts: number[];
}> = [
  { key: 'DAILY', label: 'Diario', unitLabel: 'días', defaultCount: 30, quickCounts: [20, 24, 30, 36] },
  { key: 'WEEKLY', label: 'Semanal', unitLabel: 'semanas', defaultCount: 4, quickCounts: [4, 6, 8, 10] },
  { key: 'BIWEEKLY', label: 'Quincenal', unitLabel: 'quincenas', defaultCount: 2, quickCounts: [2, 4, 6] },
  { key: 'MONTHLY', label: 'Mensual', unitLabel: 'meses', defaultCount: 1, quickCounts: [1, 2, 3, 6] },
  { key: 'FIXED_DATE', label: 'Fecha Fija', unitLabel: 'pago único', defaultCount: 1, quickCounts: [] },
];

const formatShortDateEs = (isoDate: string): string => {
  if (!isoDate || !/^\d{4}-\d{2}-\d{2}$/.test(isoDate)) return isoDate;
  const d = new Date(isoDate + 'T00:00:00');
  const days = ['Dom', 'Lun', 'Mar', 'Mié', 'Jue', 'Vie', 'Sáb'];
  const months = ['ene', 'feb', 'mar', 'abr', 'may', 'jun', 'jul', 'ago', 'sep', 'oct', 'nov', 'dic'];
  return `${days[d.getDay()]} ${d.getDate()} ${months[d.getMonth()]}`;
};

export const EditLoanModal: React.FC<EditLoanModalProps> = ({
  visible,
  mode,
  customer,
  loan,
  installments,
  todayStr,
  userRole,
  userId,
  onClose,
  onSuccess,
}) => {
  const insets = useSafeAreaInsets();
  const officeConfig = localStore.getOfficeConfig();
  const excludeSundays = officeConfig.excludeSundays ?? true;

  const loanInstallments = useMemo(
    () =>
      loan
        ? installments
            .filter((i) => i.loanId === loan.id)
            .sort((a, b) => a.installmentNumber - b.installmentNumber)
        : [],
    [installments, loan]
  );

  const firstPendingInst = useMemo(
    () => loanInstallments.find((i) => i.pendingAmount > 0 && i.status !== 'PAGADA'),
    [loanInstallments]
  );
  const paidInstallmentsCount = useMemo(
    () => loanInstallments.filter((i) => i.status === 'PAGADA' || (i.paidAmount || 0) > 0).length,
    [loanInstallments]
  );

  const [principalStr, setPrincipalStr] = useState('200000');
  const [interestPercentStr, setInterestPercentStr] = useState('20');
  const [frequency, setFrequency] = useState<LoanFrequency>('DAILY');
  const [installmentCountStr, setInstallmentCountStr] = useState('30');
  const [targetDateStr, setTargetDateStr] = useState(todayStr);
  const [reason, setReason] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [formError, setFormError] = useState('');

  const [calendarVisible, setCalendarVisible] = useState(false);
  const [calendarYear, setCalendarYear] = useState(() => parseInt(todayStr.slice(0, 4), 10) || new Date().getFullYear());
  const [calendarMonth, setCalendarMonth] = useState(() => (parseInt(todayStr.slice(5, 7), 10) || 1) - 1);

  useEffect(() => {
    if (!visible || !loan) return;
    setFormError('');
    setReason('');
    setPrincipalStr(String(Math.round(loan.principal || 0)));
    setInterestPercentStr(String(Math.round((loan.interestRate || 0.2) * 100)));
    const initFreq: LoanFrequency = loan.frequency || 'DAILY';
    setFrequency(initFreq);
    setInstallmentCountStr(String(initFreq === 'FIXED_DATE' ? 1 : loan.installmentCount || 30));

    const initialDate =
      mode === 'RESCHEDULE_DATES'
        ? firstPendingInst?.dueDate || todayStr
        : loanInstallments[0]?.dueDate ||
          loan.fixedDueDate ||
          computeDefaultFirstDueDate(loan.startDate || todayStr, initFreq, excludeSundays);
    setTargetDateStr(initialDate);
    if (/^\d{4}-\d{2}-\d{2}$/.test(initialDate)) {
      setCalendarYear(parseInt(initialDate.slice(0, 4), 10));
      setCalendarMonth(parseInt(initialDate.slice(5, 7), 10) - 1);
    }
  }, [visible, loan, mode, todayStr, excludeSundays, firstPendingInst?.dueDate]);

  const isEditUnpaid = mode === 'EDIT_UNPAID';

  const reschedulePreview = useMemo(() => {
    if (!loan || isEditUnpaid || !/^\d{4}-\d{2}-\d{2}$/.test(targetDateStr)) return null;
    try {
      return reschedulePendingInstallmentDates({
        installments: loanInstallments,
        frequency: loan.frequency,
        nextPendingDueDateStr: targetDateStr,
        excludeSundays,
      });
    } catch {
      return null;
    }
  }, [loan, isEditUnpaid, loanInstallments, loan?.frequency, targetDateStr, excludeSundays]);

  if (!customer || !loan) return null;

  const isFixedDate = frequency === 'FIXED_DATE';
  const principal = parseInt(principalStr.replace(/\D/g, ''), 10) || 0;
  const interestRate = Math.max(0, (parseFloat(interestPercentStr.replace(',', '.')) || 0) / 100);
  const effectiveCount = isFixedDate ? 1 : parseInt(installmentCountStr.replace(/\D/g, ''), 10) || 0;
  const freqConfig = FREQ_OPTIONS.find((f) => f.key === frequency) || FREQ_OPTIONS[0];

  const editSummary =
    isEditUnpaid && principal > 0 && effectiveCount > 0
      ? calculateLoanSummary(principal, interestRate, effectiveCount)
      : null;

  const isPaperworkEnabled = officeConfig.paperworkFeeEnabled ?? true;
  const newPaperwork =
    principal > 0 && isPaperworkEnabled
      ? calculatePaperworkFee(principal, {
          rate: officeConfig.paperworkRate || 5000,
          base: 100000,
          calculationMode: 'PROPORTIONAL',
        })
      : 0;
  const principalChanged = principal !== Math.round(loan.principal || 0);

  const handleSelectFreq = (nextFreq: LoanFrequency, defaultCount: number) => {
    setFrequency(nextFreq);
    setInstallmentCountStr(String(defaultCount));
    const suggested = computeDefaultFirstDueDate(loan.startDate || todayStr, nextFreq, excludeSundays);
    setTargetDateStr(suggested);
  };

  const openCalendar = () => {
    if (/^\d{4}-\d{2}-\d{2}$/.test(targetDateStr)) {
      setCalendarYear(parseInt(targetDateStr.slice(0, 4), 10));
      setCalendarMonth(parseInt(targetDateStr.slice(5, 7), 10) - 1);
    }
    setCalendarVisible(true);
  };

  const handleSave = async () => {
    setFormError('');
    if (!/^\d{4}-\d{2}-\d{2}$/.test(targetDateStr.trim())) {
      setFormError('Selecciona una fecha válida (YYYY-MM-DD).');
      return;
    }

    setIsSubmitting(true);
    try {
      if (isEditUnpaid) {
        if (principal <= 0) {
          setFormError('El capital debe ser mayor a $0.');
          setIsSubmitting(false);
          return;
        }
        if (!isFixedDate && effectiveCount <= 0) {
          setFormError('La cantidad de cuotas debe ser mayor a 0.');
          setIsSubmitting(false);
          return;
        }
        const res = await localStore.editUnpaidLoan({
          loanId: loan.id,
          principal,
          interestRate,
          installmentCount: effectiveCount,
          frequency,
          firstDueDate: targetDateStr.trim(),
          fixedDueDate: isFixedDate ? targetDateStr.trim() : undefined,
          reason: reason.trim() || 'Corrección de condiciones del crédito sin abonos',
          userRole,
          userId,
          todayStr,
        });
        onSuccess(
          `Crédito ${res.loan.loanNumber} actualizado (${freqConfig.label}, ${res.loan.installmentCount} cuotas, 1ª cuota ${formatShortDateEs(res.installments[0]?.dueDate || targetDateStr)}).`
        );
        onClose();
      } else {
        const res = await localStore.rescheduleLoanDueDates({
          loanId: loan.id,
          nextDueDate: targetDateStr.trim(),
          reason: reason.trim() || 'Reprogramación de día de cobro acordada con el cliente',
          userRole,
          userId,
        });
        onSuccess(
          `Fechas de ${res.updatedCount} cuota(s) pendiente(s) reprogramadas desde ${formatShortDateEs(targetDateStr.trim())}.`
        );
        onClose();
      }
    } catch (err: any) {
      const msg = err?.message || 'No se pudieron guardar los cambios.';
      setFormError(msg);
      Alert.alert('No se pudo actualizar', msg);
    } finally {
      setIsSubmitting(false);
    }
  };

  const selectedDow = /^\d{4}-\d{2}-\d{2}$/.test(targetDateStr)
    ? new Date(targetDateStr + 'T00:00:00').getDay()
    : -1;

  return (
    <Modal visible={visible} transparent animationType="slide" statusBarTranslucent={false} onRequestClose={onClose}>
      <KeyboardAvoidingView
        behavior={Platform.OS === 'ios' ? 'padding' : 'height'}
        style={[styles.overlay, { paddingTop: Math.max(insets.top, 12) }]}
      >
        <View style={[styles.sheet, { paddingBottom: Math.max(insets.bottom, 12) + 8 }]}>
          <View style={styles.handle} />

          <View style={styles.header}>
            <View style={{ flex: 1, paddingRight: 10 }}>
              <Text style={styles.title}>
                {isEditUnpaid ? 'Editar Crédito sin Abonos' : 'Reprogramar Día de Pago'}
              </Text>
              <Text style={styles.subtitle}>
                {customer.fullName} • {loan.loanNumber}
              </Text>
            </View>
            <TouchableOpacity onPress={onClose} style={styles.closeBtn}>
              <X size={20} color="#475569" />
            </TouchableOpacity>
          </View>

          <ScrollView
            style={styles.body}
            contentContainerStyle={{ paddingBottom: 14 }}
            keyboardShouldPersistTaps="handled"
            showsVerticalScrollIndicator={false}
          >
            {/* Garantía contable */}
            <View style={styles.safetyBanner}>
              <ShieldCheck size={16} color="#0F766E" style={{ marginRight: 8, marginTop: 1 }} />
              <Text style={styles.safetyText}>
                {isEditUnpaid
                  ? 'Edita modalidad, cuotas, tasa, capital o 1ª cuota en el mismo contrato sin borrar al cliente ni perder su historial.'
                  : `Solo se actualizarán las fechas de las ${loanInstallments.length - paidInstallmentsCount} cuotas pendientes. Las ${paidInstallmentsCount} cuotas pagadas, montos y tu Base en caja quedan intactos.`}
              </Text>
            </View>

            {isEditUnpaid ? (
              <>
                <Text style={styles.label}>Capital del Crédito ($ COP)</Text>
                <TextInput
                  style={styles.input}
                  keyboardType="numeric"
                  value={principalStr}
                  onChangeText={(v) => setPrincipalStr(v.replace(/\D/g, ''))}
                  placeholder="400000"
                  placeholderTextColor="#94A3B8"
                />

                <Text style={styles.label}>Modalidad de Pago</Text>
                <ScrollView
                  horizontal
                  showsHorizontalScrollIndicator={false}
                  style={{ marginBottom: 12 }}
                  contentContainerStyle={{ gap: 6 }}
                >
                  {FREQ_OPTIONS.map((f) => {
                    const active = frequency === f.key;
                    return (
                      <TouchableOpacity
                        key={f.key}
                        style={[styles.pillBtn, active && styles.pillBtnActive]}
                        onPress={() => handleSelectFreq(f.key, f.defaultCount)}
                      >
                        <Text style={[styles.pillBtnText, active && styles.pillBtnTextActive]}>
                          {f.label}
                        </Text>
                      </TouchableOpacity>
                    );
                  })}
                </ScrollView>

                {!isFixedDate && (
                  <>
                    <Text style={styles.label}>Cantidad de Cuotas ({freqConfig.unitLabel})</Text>
                    <View style={styles.rowGap}>
                      <TextInput
                        style={[styles.input, { width: 88, marginBottom: 0, textAlign: 'center' }]}
                        keyboardType="number-pad"
                        maxLength={3}
                        value={installmentCountStr}
                        onChangeText={(v) => setInstallmentCountStr(v.replace(/\D/g, '').slice(0, 3))}
                      />
                      <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={{ gap: 6 }}>
                        {freqConfig.quickCounts.map((cnt) => (
                          <TouchableOpacity
                            key={cnt}
                            style={[styles.countChip, effectiveCount === cnt && styles.countChipActive]}
                            onPress={() => setInstallmentCountStr(String(cnt))}
                          >
                            <Text style={[styles.countChipText, effectiveCount === cnt && styles.countChipTextActive]}>
                              {cnt} {freqConfig.unitLabel}
                            </Text>
                          </TouchableOpacity>
                        ))}
                      </ScrollView>
                    </View>
                  </>
                )}

                <View style={{ marginTop: 12, marginBottom: 12 }}>
                  <Text style={styles.label}>Interés Pactado (%)</Text>
                  <View style={styles.rowGap}>
                    <TextInput
                      style={[styles.input, { width: 88, marginBottom: 0, textAlign: 'center' }]}
                      keyboardType="numeric"
                      value={interestPercentStr}
                      onChangeText={setInterestPercentStr}
                    />
                    {[10, 15, 20, 25].map((r) => (
                      <TouchableOpacity
                        key={r}
                        style={[styles.countChip, parseFloat(interestPercentStr) === r && styles.countChipActive]}
                        onPress={() => setInterestPercentStr(String(r))}
                      >
                        <Text
                          style={[
                            styles.countChipText,
                            parseFloat(interestPercentStr) === r && styles.countChipTextActive,
                          ]}
                        >
                          {r}%
                        </Text>
                      </TouchableOpacity>
                    ))}
                  </View>
                </View>
              </>
            ) : null}

            {/* Selector de Fecha Acordada (1ª cuota o Próxima cuota pendiente) */}
            <View style={styles.dateBox}>
              <View style={styles.dateHeaderRow}>
                <Text style={styles.dateBoxTitle}>
                  {isEditUnpaid
                    ? isFixedDate
                      ? 'Fecha fija de pago'
                      : 'Fecha acordada de 1ª cuota'
                    : `Nueva fecha de próxima cuota (#${firstPendingInst?.installmentNumber || 1})`}
                </Text>
                <TouchableOpacity style={styles.dateBadgeBtn} onPress={openCalendar}>
                  <Calendar size={13} color="#0F766E" />
                  <Text style={styles.dateBadgeText}>{formatShortDateEs(targetDateStr)}</Text>
                </TouchableOpacity>
              </View>

              {(isEditUnpaid ? frequency === 'WEEKLY' : loan.frequency === 'WEEKLY') ? (
                <View style={styles.weekdayRow}>
                  {WEEKDAYS.map((w) => {
                    const target = isEditUnpaid
                      ? getNextAgreedWeekdayDate(loan.startDate || todayStr, w.dow)
                      : getUpcomingWeekdayDate(todayStr, w.dow);
                    const active = selectedDow === w.dow;
                    return (
                      <TouchableOpacity
                        key={w.dow}
                        style={[styles.weekdayChip, active && styles.weekdayChipActive]}
                        onPress={() => setTargetDateStr(target)}
                      >
                        <Text style={[styles.weekdayChipText, active && styles.weekdayChipTextActive]}>
                          {w.label}
                        </Text>
                      </TouchableOpacity>
                    );
                  })}
                </View>
              ) : (
                <View style={styles.weekdayRow}>
                  <TouchableOpacity
                    style={[styles.weekdayChip, targetDateStr === todayStr && styles.weekdayChipActive]}
                    onPress={() => setTargetDateStr(todayStr)}
                  >
                    <Text style={[styles.weekdayChipText, targetDateStr === todayStr && styles.weekdayChipTextActive]}>
                      Hoy
                    </Text>
                  </TouchableOpacity>
                  <TouchableOpacity
                    style={[
                      styles.weekdayChip,
                      targetDateStr === addDaysToDate(todayStr, 1) && styles.weekdayChipActive,
                    ]}
                    onPress={() => setTargetDateStr(addDaysToDate(todayStr, 1))}
                  >
                    <Text
                      style={[
                        styles.weekdayChipText,
                        targetDateStr === addDaysToDate(todayStr, 1) && styles.weekdayChipTextActive,
                      ]}
                    >
                      Mañana
                    </Text>
                  </TouchableOpacity>
                  <TouchableOpacity
                    style={[styles.weekdayChip, { flex: 1.4 }]}
                    onPress={openCalendar}
                  >
                    <Text style={styles.weekdayChipText}>Elegir en Calendario</Text>
                  </TouchableOpacity>
                </View>
              )}
            </View>

            {/* Resumen en vivo */}
            {isEditUnpaid && editSummary ? (
              <View style={styles.summaryCard}>
                <View style={styles.summaryRow}>
                  <Text style={styles.summaryLabel}>Total a cobrar:</Text>
                  <Text style={styles.summaryVal}>{formatCOP(editSummary.totalAgreed)}</Text>
                </View>
                <View style={styles.summaryRow}>
                  <Text style={styles.summaryLabel}>Cuota ({editSummary.installmentCount} {freqConfig.unitLabel}):</Text>
                  <Text style={[styles.summaryVal, { color: COLORS.primary }]}>
                    {formatCOP(editSummary.installmentAmount)}
                  </Text>
                </View>
                <View style={styles.summaryRow}>
                  <Text style={styles.summaryLabel}>Primera cuota:</Text>
                  <Text style={styles.summaryVal}>{formatShortDateEs(targetDateStr)}</Text>
                </View>
                <View style={styles.summaryRow}>
                  <Text style={styles.summaryLabel}>Efecto en Base en caja:</Text>
                  <Text style={[styles.summaryVal, { color: principalChanged ? '#B45309' : '#0F766E' }]}>
                    {principalChanged
                      ? `Nuevo desembolso neto: ${formatCOP(Math.max(0, principal - newPaperwork))}`
                      : 'Sin cambios ($0)'}
                  </Text>
                </View>
              </View>
            ) : !isEditUnpaid && reschedulePreview ? (
              <View style={styles.summaryCard}>
                <View style={styles.summaryRow}>
                  <Text style={styles.summaryLabel}>Cuotas reprogramadas:</Text>
                  <Text style={styles.summaryVal}>{reschedulePreview.rescheduledCount}</Text>
                </View>
                <View style={styles.summaryRow}>
                  <Text style={styles.summaryLabel}>Nueva próxima cuota:</Text>
                  <Text style={[styles.summaryVal, { color: COLORS.primary }]}>
                    {formatShortDateEs(targetDateStr)}
                  </Text>
                </View>
                <View style={styles.summaryRow}>
                  <Text style={styles.summaryLabel}>Nueva fecha final:</Text>
                  <Text style={styles.summaryVal}>{formatShortDateEs(reschedulePreview.newEndDate)}</Text>
                </View>
              </View>
            ) : null}

            <Text style={styles.label}>Motivo del ajuste (auditoría)</Text>
            <TextInput
              style={styles.input}
              value={reason}
              onChangeText={setReason}
              placeholder={
                isEditUnpaid
                  ? 'Ej. Se registró diario por error, corresponde semanal los sábados'
                  : 'Ej. Cliente acordó pagar todos los sábados'
              }
              placeholderTextColor="#94A3B8"
            />

            {formError ? (
              <View style={styles.errorBox}>
                <Text style={styles.errorText}>{formError}</Text>
              </View>
            ) : null}
          </ScrollView>

          <TouchableOpacity
            style={[styles.saveBtn, isSubmitting && { opacity: 0.55 }]}
            disabled={isSubmitting}
            onPress={handleSave}
          >
            <Edit3 size={17} color="#FFFFFF" style={{ marginRight: 8 }} />
            <Text style={styles.saveBtnText}>
              {isSubmitting
                ? 'Guardando...'
                : isEditUnpaid
                ? 'Guardar Cambios del Crédito'
                : 'Guardar Nuevo Día de Pago'}
            </Text>
          </TouchableOpacity>
        </View>
      </KeyboardAvoidingView>

      {/* Calendario selector */}
      <Modal visible={calendarVisible} transparent animationType="fade" onRequestClose={() => setCalendarVisible(false)}>
        <View style={styles.calBackdrop}>
          <View style={styles.calCard}>
            <View style={styles.calHeader}>
              <Text style={styles.calTitle}>Seleccionar Fecha</Text>
              <TouchableOpacity onPress={() => setCalendarVisible(false)} style={styles.closeBtn}>
                <X size={18} color="#475569" />
              </TouchableOpacity>
            </View>
            <View style={styles.calMonthRow}>
              <TouchableOpacity
                style={styles.monthNav}
                onPress={() => {
                  if (calendarMonth === 0) {
                    setCalendarMonth(11);
                    setCalendarYear(calendarYear - 1);
                  } else {
                    setCalendarMonth(calendarMonth - 1);
                  }
                }}
              >
                <ChevronLeft size={18} color="#0F172A" />
              </TouchableOpacity>
              <Text style={styles.monthName}>
                {
                  [
                    'Enero', 'Febrero', 'Marzo', 'Abril', 'Mayo', 'Junio',
                    'Julio', 'Agosto', 'Septiembre', 'Octubre', 'Noviembre', 'Diciembre',
                  ][calendarMonth]
                }{' '}
                {calendarYear}
              </Text>
              <TouchableOpacity
                style={styles.monthNav}
                onPress={() => {
                  if (calendarMonth === 11) {
                    setCalendarMonth(0);
                    setCalendarYear(calendarYear + 1);
                  } else {
                    setCalendarMonth(calendarMonth + 1);
                  }
                }}
              >
                <ChevronRight size={18} color="#0F172A" />
              </TouchableOpacity>
            </View>
            <View style={styles.calWeekRow}>
              {['Do', 'Lu', 'Ma', 'Mi', 'Ju', 'Vi', 'Sá'].map((d) => (
                <Text key={d} style={styles.calWeekTxt}>{d}</Text>
              ))}
            </View>
            <View style={styles.calGrid}>
              {(() => {
                const firstIdx = new Date(calendarYear, calendarMonth, 1).getDay();
                const daysInMonth = new Date(calendarYear, calendarMonth + 1, 0).getDate();
                const cells = [];
                for (let i = 0; i < firstIdx; i++) {
                  cells.push(<View key={`e-${i}`} style={styles.calCellEmpty} />);
                }
                for (let day = 1; day <= daysInMonth; day++) {
                  const iso = `${calendarYear}-${String(calendarMonth + 1).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
                  const selected = iso === targetDateStr;
                  cells.push(
                    <TouchableOpacity
                      key={iso}
                      style={[styles.calCell, selected && styles.calCellSelected]}
                      onPress={() => {
                        setTargetDateStr(iso);
                        setCalendarVisible(false);
                      }}
                    >
                      <Text style={[styles.calCellText, selected && styles.calCellTextSelected]}>{day}</Text>
                    </TouchableOpacity>
                  );
                }
                return cells;
              })()}
            </View>
          </View>
        </View>
      </Modal>
    </Modal>
  );
};

const styles = StyleSheet.create({
  overlay: { flex: 1, backgroundColor: 'rgba(15, 23, 42, 0.62)', justifyContent: 'flex-end' },
  sheet: {
    backgroundColor: '#FFFFFF',
    borderTopLeftRadius: 26,
    borderTopRightRadius: 26,
    paddingHorizontal: 18,
    paddingTop: 10,
    maxHeight: '90%',
  },
  handle: {
    width: 40,
    height: 4,
    borderRadius: 2,
    backgroundColor: '#CBD5E1',
    alignSelf: 'center',
    marginBottom: 10,
  },
  header: { flexDirection: 'row', alignItems: 'center', marginBottom: 12 },
  title: { fontFamily: FONT_FAMILY, fontSize: 18, fontWeight: '900', color: '#0F172A' },
  subtitle: { fontFamily: FONT_FAMILY, fontSize: 12.5, fontWeight: '600', color: '#64748B', marginTop: 2 },
  closeBtn: {
    width: 34,
    height: 34,
    borderRadius: 17,
    backgroundColor: '#F1F5F9',
    alignItems: 'center',
    justifyContent: 'center',
  },
  body: { maxHeight: 520 },
  safetyBanner: {
    flexDirection: 'row',
    backgroundColor: '#F0FDFA',
    borderWidth: 1,
    borderColor: '#99F6E4',
    borderRadius: 12,
    padding: 10,
    marginBottom: 14,
  },
  safetyText: { flex: 1, fontFamily: FONT_FAMILY, fontSize: 12, fontWeight: '600', color: '#115E59', lineHeight: 17 },
  label: { fontFamily: FONT_FAMILY, fontSize: 12, fontWeight: '800', color: '#334155', marginBottom: 6 },
  input: {
    height: 42,
    backgroundColor: '#F8FAFC',
    borderWidth: 1,
    borderColor: '#CBD5E1',
    borderRadius: 10,
    paddingHorizontal: 12,
    fontFamily: FONT_FAMILY,
    fontSize: 14,
    fontWeight: '700',
    color: '#0F172A',
    marginBottom: 12,
  },
  rowGap: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  pillBtn: {
    paddingHorizontal: 14,
    paddingVertical: 8,
    borderRadius: 10,
    backgroundColor: '#F1F5F9',
    borderWidth: 1,
    borderColor: '#E2E8F0',
  },
  pillBtnActive: { backgroundColor: COLORS.primary, borderColor: COLORS.primary },
  pillBtnText: { fontFamily: FONT_FAMILY, fontSize: 12.5, fontWeight: '700', color: '#475569' },
  pillBtnTextActive: { color: '#FFFFFF', fontWeight: '800' },
  countChip: {
    paddingHorizontal: 11,
    paddingVertical: 9,
    borderRadius: 9,
    backgroundColor: '#F8FAFC',
    borderWidth: 1,
    borderColor: '#CBD5E1',
  },
  countChipActive: { backgroundColor: '#0F766E', borderColor: '#0F766E' },
  countChipText: { fontFamily: FONT_FAMILY, fontSize: 12, fontWeight: '700', color: '#334155' },
  countChipTextActive: { color: '#FFFFFF', fontWeight: '800' },
  dateBox: {
    backgroundColor: '#F8FAFC',
    borderWidth: 1,
    borderColor: '#CBD5E1',
    borderRadius: 12,
    padding: 12,
    marginBottom: 12,
    gap: 10,
  },
  dateHeaderRow: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', gap: 8 },
  dateBoxTitle: { flex: 1, fontFamily: FONT_FAMILY, fontSize: 12.5, fontWeight: '800', color: '#0F172A' },
  dateBadgeBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 5,
    backgroundColor: '#F0FDFA',
    borderWidth: 1,
    borderColor: '#5EEAD4',
    borderRadius: 8,
    paddingHorizontal: 10,
    paddingVertical: 5,
  },
  dateBadgeText: { fontFamily: FONT_FAMILY, fontSize: 12, fontWeight: '800', color: '#0F766E' },
  weekdayRow: { flexDirection: 'row', flexWrap: 'wrap', gap: 6 },
  weekdayChip: {
    flex: 1,
    minWidth: 44,
    paddingVertical: 8,
    borderRadius: 8,
    borderWidth: 1,
    borderColor: '#CBD5E1',
    backgroundColor: '#FFFFFF',
    alignItems: 'center',
  },
  weekdayChipActive: { backgroundColor: '#0F766E', borderColor: '#0F766E' },
  weekdayChipText: { fontFamily: FONT_FAMILY, fontSize: 11.5, fontWeight: '800', color: '#334155' },
  weekdayChipTextActive: { color: '#FFFFFF' },
  summaryCard: {
    backgroundColor: '#F8FAFC',
    borderWidth: 1,
    borderColor: '#E2E8F0',
    borderRadius: 12,
    padding: 12,
    marginBottom: 12,
    gap: 6,
  },
  summaryRow: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' },
  summaryLabel: { fontFamily: FONT_FAMILY, fontSize: 12, fontWeight: '600', color: '#64748B' },
  summaryVal: { fontFamily: FONT_FAMILY, fontSize: 13, fontWeight: '800', color: '#0F172A' },
  errorBox: {
    backgroundColor: '#FEF2F2',
    borderWidth: 1,
    borderColor: '#FECACA',
    borderRadius: 10,
    padding: 10,
    marginBottom: 8,
  },
  errorText: { fontFamily: FONT_FAMILY, fontSize: 12, fontWeight: '700', color: '#DC2626' },
  saveBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    height: 48,
    borderRadius: 14,
    backgroundColor: '#0F766E',
    marginTop: 6,
  },
  saveBtnText: { fontFamily: FONT_FAMILY, fontSize: 14.5, fontWeight: '800', color: '#FFFFFF' },
  calBackdrop: {
    flex: 1,
    backgroundColor: 'rgba(15, 23, 42, 0.55)',
    justifyContent: 'center',
    alignItems: 'center',
    padding: 20,
  },
  calCard: {
    width: '100%',
    maxWidth: 340,
    backgroundColor: '#FFFFFF',
    borderRadius: 18,
    padding: 16,
  },
  calHeader: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 10 },
  calTitle: { fontFamily: FONT_FAMILY, fontSize: 16, fontWeight: '800', color: '#0F172A' },
  calMonthRow: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 10 },
  monthNav: { padding: 6, borderRadius: 8, backgroundColor: '#F1F5F9' },
  monthName: { fontFamily: FONT_FAMILY, fontSize: 14, fontWeight: '800', color: '#0F172A' },
  calWeekRow: { flexDirection: 'row', marginBottom: 6 },
  calWeekTxt: { flex: 1, textAlign: 'center', fontSize: 11, fontWeight: '700', color: '#64748B' },
  calGrid: { flexDirection: 'row', flexWrap: 'wrap' },
  calCellEmpty: { width: '14.28%', height: 36 },
  calCell: {
    width: '14.28%',
    height: 36,
    alignItems: 'center',
    justifyContent: 'center',
    borderRadius: 8,
  },
  calCellSelected: { backgroundColor: '#0F766E' },
  calCellText: { fontSize: 13, fontWeight: '700', color: '#1E293B' },
  calCellTextSelected: { color: '#FFFFFF', fontWeight: '900' },
});
