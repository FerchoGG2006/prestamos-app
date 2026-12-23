/**
 * CALCULADORA FINANCIERA Y MOTOR DE CARTERA
 * 
 * Reglas deterministas, auditables y sin efectos secundarios.
 * Toda la lógica financiera está desacoplada de la UI.
 */

import {
  Loan,
  Installment,
  InstallmentStatus,
  Payment,
  PaymentBreakdownItem,
  PaymentMethod,
  LoanFrequency,
  CollectionSession,
} from './types';
import {
  DEFAULT_BUSINESS_CONFIG,
  LoanBusinessConfig,
  PaperworkConfig,
  DelinquencyStrategyConfig,
  addDays,
} from '../config/business-rules';
import {
  addMoney,
  subMoney,
  multiplyRateHalfUp,
  divideIntHalfUp,
  ceilToThousand,
  roundHalfUp,
} from './money';

export interface LoanCalculationSummary {
  principal: number;
  interestRate: number;
  interestAmount: number;
  totalAgreed: number;
  installmentCount: number;
  installmentAmount: number;
}

/**
 * Calcula el total pactado y el valor de cada cuota.
 * Regla actual: Interés = Capital Inicial × Tasa (ej. $150.000 × 20% = $30.000).
 * Total = $180.000. Cuota (ej. 30 días) = $6.000/día.
 */
export function calculateLoanSummary(
  principal: number,
  interestRate: number = DEFAULT_BUSINESS_CONFIG.loan.defaultInterestRate,
  installmentCount: number = DEFAULT_BUSINESS_CONFIG.loan.defaultInstallmentsCount
): LoanCalculationSummary {
  if (principal <= 0) throw new Error('El capital debe ser mayor a 0');
  if (installmentCount <= 0) throw new Error('El número de cuotas debe ser mayor a 0');

  const interestAmount = multiplyRateHalfUp(principal, interestRate, 0);
  const totalAgreed = addMoney(principal, interestAmount);
  const installmentAmount = divideIntHalfUp(totalAgreed, installmentCount, 0);

  return {
    principal,
    interestRate,
    interestAmount,
    totalAgreed,
    installmentCount,
    installmentAmount,
  };
}

export function calculatePaperworkFee(
  principal: number,
  config: PaperworkConfig = DEFAULT_BUSINESS_CONFIG.paperwork
): number {
  if (principal <= 0) return 0;
  if (!config.rate || config.rate <= 0) return 0;

  const rawFee = multiplyRateHalfUp(principal, config.rate / config.base, 2);
  return ceilToThousand(rawFee);
}

/**
 * Calcula el desglose financiero de una renovación.
 * REGLA CRÍTICA:
 * Capital nuevo: $200.000 (NO $130.000)
 * Menos saldo anterior: $60.000
 * Menos papelería: $10.000
 * Desembolso real entregado en mano: $130.000
 */
export function calculateRenewalDisbursement(
  newPrincipal: number,
  previousLoanRemainingBalance: number,
  paperworkFee?: number,
  paperworkConfig: PaperworkConfig = DEFAULT_BUSINESS_CONFIG.paperwork
) {
  const calculatedPaperwork = paperworkFee !== undefined 
    ? paperworkFee 
    : calculatePaperworkFee(newPrincipal, paperworkConfig);

  const actualCashDisbursed = subMoney(subMoney(newPrincipal, previousLoanRemainingBalance), calculatedPaperwork);

  if (actualCashDisbursed < 0) {
    throw new Error(
      `El desembolso resultante es negativo ($${actualCashDisbursed}). El nuevo crédito no cubre el saldo anterior y los gastos.`
    );
  }

  return {
    newPrincipal,
    previousBalanceDeducted: previousLoanRemainingBalance,
    paperworkDeducted: calculatedPaperwork,
    actualCashDisbursed,
  };
}

/**
 * Genera el plan de cuotas para un crédito según su modalidad (DIARIO, SEMANAL, QUINCENAL, MENSUAL).
 * Excluye domingos si excludeSundays está habilitado.
 */
export function generateInstallments(
  loanId: string,
  summary: LoanCalculationSummary,
  startDateStr: string, // YYYY-MM-DD
  frequency: LoanFrequency = 'DAILY',
  config: LoanBusinessConfig = DEFAULT_BUSINESS_CONFIG.loan,
  fixedDueDate?: string,
  firstDueDateStr?: string
): Installment[] {
  // Modalidad Pago Único a Fecha Fija
  if (frequency === 'FIXED_DATE') {
    const finalDueDate = fixedDueDate || firstDueDateStr || startDateStr;
    return [
      {
        id: `${loanId}-cuota-1`,
        loanId,
        installmentNumber: 1,
        dueDate: finalDueDate,
        expectedAmount: summary.totalAgreed,
        paidAmount: 0,
        pendingAmount: summary.totalAgreed,
        status: 'PENDIENTE',
      },
    ];
  }

  const installments: Installment[] = [];
  const hasExplicitFirstDue = Boolean(firstDueDateStr && /^\d{4}-\d{2}-\d{2}$/.test(firstDueDateStr.trim()));
  const anchorIso = hasExplicitFirstDue ? firstDueDateStr!.trim() : '';
  const currentDate = new Date((hasExplicitFirstDue ? anchorIso : startDateStr) + 'T00:00:00');

  // Regla de Negocio: Si no se pactó una fecha explícita de primera cuota,
  // la primera fecha de cobro se genera desde el día siguiente (DIARIO),
  // semana siguiente (SEMANAL), quincena siguiente (QUINCENAL) o mes siguiente (MENSUAL).
  if (!hasExplicitFirstDue) {
    switch (frequency) {
      case 'WEEKLY':
        currentDate.setDate(currentDate.getDate() + 7);
        break;
      case 'BIWEEKLY':
        currentDate.setDate(currentDate.getDate() + 15);
        break;
      case 'MONTHLY':
        currentDate.setMonth(currentDate.getMonth() + 1);
        break;
      case 'DAILY':
      default:
        currentDate.setDate(currentDate.getDate() + 1);
        break;
    }
  }

  const formatLocalDate = (d: Date): string => {
    const y = d.getFullYear();
    const m = String(d.getMonth() + 1).padStart(2, '0');
    const day = String(d.getDate()).padStart(2, '0');
    return `${y}-${m}-${day}`;
  };

  let monthlyAnchorIso = formatLocalDate(currentDate);
  if (config.excludeSundays && currentDate.getDay() === 0) {
    currentDate.setDate(currentDate.getDate() + 1);
    monthlyAnchorIso = formatLocalDate(currentDate);
  }

  let count = 0;
  while (count < summary.installmentCount) {
    // Si excludeSundays es true y es domingo (getDay() === 0), saltar al lunes
    if (config.excludeSundays && currentDate.getDay() === 0) {
      currentDate.setDate(currentDate.getDate() + 1);
      continue;
    }

    count++;
    const dueDateStr = formatLocalDate(currentDate);

    // Ajuste de redondeo en la última cuota si existieran diferencias de centavos
    const isLast = count === summary.installmentCount;
    const accumulatedPrevious = summary.installmentAmount * (summary.installmentCount - 1);
    const expectedAmount = isLast
      ? summary.totalAgreed - accumulatedPrevious
      : summary.installmentAmount;

    installments.push({
      id: `${loanId}-cuota-${count}`,
      loanId,
      installmentNumber: count,
      dueDate: dueDateStr,
      expectedAmount,
      paidAmount: 0,
      pendingAmount: expectedAmount,
      status: 'PENDIENTE',
    });

    // Avanzar a la siguiente fecha según la frecuencia acordada
    switch (frequency) {
      case 'WEEKLY':
        currentDate.setDate(currentDate.getDate() + 7);
        break;
      case 'BIWEEKLY':
        currentDate.setDate(currentDate.getDate() + 15);
        break;
      case 'MONTHLY': {
        const nextMonthly = addMonthsClamped(monthlyAnchorIso, count);
        const [ny, nm, nd] = nextMonthly.split('-').map(Number);
        currentDate.setFullYear(ny, nm - 1, nd);
        break;
      }
      case 'DAILY':
      default:
        currentDate.setDate(currentDate.getDate() + 1);
        break;
    }
  }

  return installments;
}

const formatIsoDate = (d: Date): string => {
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${day}`;
};

const addMonthsClamped = (dateStr: string, monthsDelta: number): string => {
  const [y, m, d] = dateStr.split('-').map(Number);
  const totalMonths = y * 12 + (m - 1) + monthsDelta;
  const targetYear = Math.floor(totalMonths / 12);
  const targetMonthZero = ((totalMonths % 12) + 12) % 12;
  const maxDay = new Date(targetYear, targetMonthZero + 1, 0).getDate();
  const clampedDay = Math.min(d, maxDay);
  return `${targetYear}-${String(targetMonthZero + 1).padStart(2, '0')}-${String(clampedDay).padStart(2, '0')}`;
};

/**
 * Retorna la próxima ocurrencia (>= todayStr) del día de semana solicitado.
 * targetDayOfWeek: 1 = Lunes, 2 = Martes, 3 = Miércoles, 4 = Jueves, 5 = Viernes, 6 = Sábado.
 */
export function getUpcomingWeekdayDate(todayStr: string, targetDayOfWeek: number): string {
  const base = new Date(todayStr + 'T00:00:00');
  const currentDow = base.getDay(); // 0=Dom..6=Sáb
  const diff = (targetDayOfWeek - currentDow + 7) % 7;
  base.setDate(base.getDate() + diff);
  return formatIsoDate(base);
}

/**
 * Para préstamos nuevos y renovaciones: retorna la fecha acordada de primera cuota para un día de la semana.
 * Si el día elegido coincide con el día de desembolso (ej. prestar sábado y pagar los sábados),
 * salta +7 días al sábado siguiente; si es otro día (ej. prestar miércoles y pagar los sábados),
 * retorna el sábado de esa misma semana (+3 días).
 */
export function getNextAgreedWeekdayDate(baseDateStr: string, targetDayOfWeek: number): string {
  const base = new Date(baseDateStr + 'T00:00:00');
  const currentDow = base.getDay();
  const rawDiff = (targetDayOfWeek - currentDow + 7) % 7;
  const diff = rawDiff === 0 ? 7 : rawDiff;
  base.setDate(base.getDate() + diff);
  return formatIsoDate(base);
}

/**
 * Calcula la fecha estándar de primera cuota para una modalidad dada, respetando excludeSundays.
 */
export function computeDefaultFirstDueDate(
  startDateStr: string,
  frequency: LoanFrequency,
  excludeSundays: boolean = true
): string {
  if (frequency === 'FIXED_DATE') {
    return stepScheduleDate(startDateStr, 'WEEKLY', 1, excludeSundays);
  }
  const d = new Date(startDateStr + 'T00:00:00');
  switch (frequency) {
    case 'WEEKLY':
      d.setDate(d.getDate() + 7);
      break;
    case 'BIWEEKLY':
      d.setDate(d.getDate() + 15);
      break;
    case 'MONTHLY': {
      const m = addMonthsClamped(startDateStr, 1);
      const md = new Date(m + 'T00:00:00');
      if (excludeSundays && md.getDay() === 0) md.setDate(md.getDate() + 1);
      return formatIsoDate(md);
    }
    case 'DAILY':
    default:
      d.setDate(d.getDate() + 1);
      break;
  }
  if (excludeSundays && d.getDay() === 0) {
    d.setDate(d.getDate() + 1);
  }
  return formatIsoDate(d);
}

/**
 * Valida la fecha acordada de primera cuota según rol y política de domingos.
 * - Nunca permite fechas pasadas (< minDateStr) en préstamos nuevos/renovaciones.
 * - Para Cobrador limita a máximo +45 días para prevenir errores de digitación.
 * - Si excludeSundays está activo, ajusta o advierte si cae en domingo.
 */
export function validateAgreedFirstDueDate(params: {
  firstDueDateStr: string;
  minDateStr: string;
  isCollector: boolean;
  excludeSundays?: boolean;
  maxCollectorDaysAhead?: number;
}): { valid: boolean; normalizedDate: string; error?: string } {
  const clean = (params.firstDueDateStr || '').trim();
  if (!/^\d{4}-\d{2}-\d{2}$/.test(clean)) {
    return { valid: false, normalizedDate: clean, error: 'Ingrese una fecha de primera cuota válida (YYYY-MM-DD).' };
  }
  if (clean < params.minDateStr) {
    return {
      valid: false,
      normalizedDate: clean,
      error: `La primera cuota (${clean}) no puede ser anterior a la fecha del crédito (${params.minDateStr}).`,
    };
  }
  const maxDays = params.maxCollectorDaysAhead ?? 45;
  if (params.isCollector) {
    const start = new Date(params.minDateStr + 'T00:00:00');
    const chosen = new Date(clean + 'T00:00:00');
    const diffDays = Math.round((chosen.getTime() - start.getTime()) / (1000 * 60 * 60 * 24));
    if (diffDays > maxDays) {
      return {
        valid: false,
        normalizedDate: clean,
        error: `Como cobrador, la fecha de primera cuota no puede superar ${maxDays} días desde hoy.`,
      };
    }
  }
  const chosenDate = new Date(clean + 'T00:00:00');
  if ((params.excludeSundays ?? true) && chosenDate.getDay() === 0) {
    chosenDate.setDate(chosenDate.getDate() + 1);
    return { valid: true, normalizedDate: formatIsoDate(chosenDate) };
  }
  return { valid: true, normalizedDate: clean };
}

/**
 * Reprograma únicamente las fechas de vencimiento de las cuotas pendientes (pendingAmount > 0)
 * a partir de una nueva próxima fecha acordada, preservando intactas las cuotas ya pagadas,
 * los montos y el estado contable.
 */
export function reschedulePendingInstallmentDates(params: {
  installments: Installment[];
  frequency: LoanFrequency;
  nextPendingDueDateStr: string;
  excludeSundays?: boolean;
}): { updatedInstallments: Installment[]; newEndDate: string; rescheduledCount: number } {
  const excludeSundays = params.excludeSundays ?? true;
  const sorted = [...params.installments].sort((a, b) => a.installmentNumber - b.installmentNumber);
  const pendingIndices: number[] = [];
  sorted.forEach((inst, idx) => {
    if ((inst.pendingAmount || 0) > 0 && inst.status !== 'PAGADA' && inst.status !== 'ADELANTADA') {
      pendingIndices.push(idx);
    }
  });
  if (pendingIndices.length === 0) {
    return {
      updatedInstallments: sorted,
      newEndDate: sorted[sorted.length - 1]?.dueDate || params.nextPendingDueDateStr,
      rescheduledCount: 0,
    };
  }

  let anchorDate = new Date(params.nextPendingDueDateStr + 'T00:00:00');
  if (excludeSundays && anchorDate.getDay() === 0) {
    anchorDate.setDate(anchorDate.getDate() + 1);
  }
  const anchorIso = formatIsoDate(anchorDate);
  const cursor = new Date(anchorIso + 'T00:00:00');

  const updated = sorted.map((inst) => ({ ...inst }));
  for (let k = 0; k < pendingIndices.length; k++) {
    const idx = pendingIndices[k];
    if (k === 0) {
      updated[idx].dueDate = anchorIso;
    } else if (params.frequency === 'FIXED_DATE') {
      updated[idx].dueDate = anchorIso;
    } else if (params.frequency === 'MONTHLY') {
      const mIso = addMonthsClamped(anchorIso, k);
      const md = new Date(mIso + 'T00:00:00');
      if (excludeSundays && md.getDay() === 0) md.setDate(md.getDate() + 1);
      updated[idx].dueDate = formatIsoDate(md);
    } else if (params.frequency === 'WEEKLY') {
      cursor.setDate(cursor.getDate() + 7);
      if (excludeSundays && cursor.getDay() === 0) cursor.setDate(cursor.getDate() + 1);
      updated[idx].dueDate = formatIsoDate(cursor);
    } else if (params.frequency === 'BIWEEKLY') {
      cursor.setDate(cursor.getDate() + 15);
      if (excludeSundays && cursor.getDay() === 0) cursor.setDate(cursor.getDate() + 1);
      updated[idx].dueDate = formatIsoDate(cursor);
    } else {
      cursor.setDate(cursor.getDate() + 1);
      while (excludeSundays && cursor.getDay() === 0) {
        cursor.setDate(cursor.getDate() + 1);
      }
      updated[idx].dueDate = formatIsoDate(cursor);
    }
  }

  const newEndDate = updated[updated.length - 1]?.dueDate || anchorIso;
  return {
    updatedInstallments: updated,
    newEndDate,
    rescheduledCount: pendingIndices.length,
  };
}

/**
 * Avanza o retrocede una fecha exactamente un periodo según la modalidad.
 */
export function stepScheduleDate(
  dateStr: string,
  frequency: LoanFrequency,
  direction: 1 | -1,
  excludeSundays: boolean = true
): string {
  if (frequency === 'MONTHLY') {
    return addMonthsClamped(dateStr, direction);
  }
  const cursor = new Date(dateStr + 'T00:00:00');
  if (frequency === 'WEEKLY') {
    cursor.setDate(cursor.getDate() + 7 * direction);
    return formatIsoDate(cursor);
  }
  if (frequency === 'BIWEEKLY') {
    cursor.setDate(cursor.getDate() + 15 * direction);
    return formatIsoDate(cursor);
  }
  // DAILY
  cursor.setDate(cursor.getDate() + direction);
  if (excludeSundays && cursor.getDay() === 0) {
    cursor.setDate(cursor.getDate() + direction);
  }
  return formatIsoDate(cursor);
}

/**
 * Genera el plan de cuotas para una migración de cartulina física anclada al "Día de pago"
 * de la próxima cuota pendiente (anchorNum). Las cuotas ya pagadas se proyectan hacia atrás
 * como PAGADA (paz y salvo) y las cuotas futuras hacia adelante como PENDIENTE.
 */
export function generateAnchoredMigrationSchedule(params: {
  loanId: string;
  summary: LoanCalculationSummary;
  frequency: LoanFrequency;
  nextDueDateStr: string;
  paidInstallmentNumbers: number[];
  config?: LoanBusinessConfig;
}): {
  startDate: string;
  endDate: string;
  anchorInstallmentNumber: number;
  installments: Installment[];
} {
  const {
    loanId,
    summary,
    frequency,
    nextDueDateStr,
    paidInstallmentNumbers,
    config = DEFAULT_BUSINESS_CONFIG.loan,
  } = params;
  const excludeSundays = config.excludeSundays ?? true;
  const count = summary.installmentCount;
  const paidSet = new Set<number>(paidInstallmentNumbers);

  let anchorNum = count;
  for (let i = 1; i <= count; i++) {
    if (!paidSet.has(i)) {
      anchorNum = i;
      break;
    }
  }

  const dueDates: string[] = new Array(count);
  dueDates[anchorNum - 1] = nextDueDateStr;

  if (frequency === 'MONTHLY') {
    for (let i = 1; i <= count; i++) {
      if (i === anchorNum) continue;
      dueDates[i - 1] = addMonthsClamped(nextDueDateStr, i - anchorNum);
    }
  } else {
    let backCursor = nextDueDateStr;
    for (let i = anchorNum - 1; i >= 1; i--) {
      backCursor = stepScheduleDate(backCursor, frequency, -1, excludeSundays);
      dueDates[i - 1] = backCursor;
    }
    let fwdCursor = nextDueDateStr;
    for (let i = anchorNum + 1; i <= count; i++) {
      fwdCursor = stepScheduleDate(fwdCursor, frequency, 1, excludeSundays);
      dueDates[i - 1] = fwdCursor;
    }
  }

  const startDate =
    frequency === 'MONTHLY'
      ? addMonthsClamped(nextDueDateStr, -anchorNum)
      : stepScheduleDate(dueDates[0], frequency, -1, excludeSundays);

  const accumulatedPrevious = summary.installmentAmount * (count - 1);
  const installments: Installment[] = dueDates.map((dueDate, idx) => {
    const num = idx + 1;
    const expectedAmount =
      num === count ? summary.totalAgreed - accumulatedPrevious : summary.installmentAmount;
    const isPaid = paidSet.has(num);
    return {
      id: `${loanId}-cuota-${num}`,
      loanId,
      installmentNumber: num,
      dueDate,
      expectedAmount,
      paidAmount: isPaid ? expectedAmount : 0,
      pendingAmount: isPaid ? 0 : expectedAmount,
      status: isPaid ? 'PAGADA' : 'PENDIENTE',
      ...(isPaid ? { lastPaymentDate: dueDate } : {}),
    };
  });

  return {
    startDate,
    endDate: dueDates[dueDates.length - 1] || nextDueDateStr,
    anchorInstallmentNumber: anchorNum,
    installments,
  };
}

/**
 * Aplica un pago entregado por el cliente sobre las cuotas del crédito.
 * 
 * Reglas de aplicación estricta:
 * 1. Orden cronológico de cuotas pendientes (cuotas vencidas o parciales primero).
 * 2. Si el pago es parcial: actualiza paidAmount y pendingAmount, estado = 'PARCIAL'. No crea cuotas nuevas.
 * 3. Si el pago cubre varias cuotas: distribuye el dinero secuencialmente.
 * 4. Si se paga una cuota con fecha futura: queda como 'ADELANTADA' con pendingAmount = 0.
 * 5. Genera el registro inmutable de Payment con su desglose exacto (installmentsBreakdown).
 */
export function applyPaymentToLoan(params: {
  loan: Loan;
  currentInstallments: Installment[];
  amountReceived: number;
  paymentMethod: PaymentMethod;
  collectorId: string;
  sessionId: string;
  todayStr: string; // YYYY-MM-DD
  paymentId: string;
  idempotencyKey: string;
  notes?: string;
}): {
  updatedLoan: Loan;
  updatedInstallments: Installment[];
  payment: Payment;
} {
  const {
    loan,
    currentInstallments,
    amountReceived,
    paymentMethod,
    collectorId,
    sessionId,
    todayStr,
    paymentId,
    idempotencyKey,
    notes,
  } = params;

  if (amountReceived <= 0) {
    throw new Error('El monto a pagar debe ser mayor a 0');
  }

  // Copia profunda para inmutabilidad y validación de saldo pendiente
  const totalPending = currentInstallments.reduce((sum, inst) => sum + inst.pendingAmount, 0);
  if (amountReceived > totalPending) {
    throw new Error('El monto ingresado supera el saldo total pendiente del crédito');
  }
  const updatedInstallments: Installment[] = currentInstallments.map((inst) => ({ ...inst }));

  // Ordenar cuotas por número para aplicación cronológica estricta
  updatedInstallments.sort((a, b) => a.installmentNumber - b.installmentNumber);

  let remainingMoney = amountReceived;
  const breakdown: PaymentBreakdownItem[] = [];

  for (const inst of updatedInstallments) {
    if (remainingMoney <= 0) break;
    if (inst.pendingAmount <= 0) continue; // Ya pagada completamente

    const previousPending = inst.pendingAmount;
    const amountToApply = Math.min(remainingMoney, inst.pendingAmount);

    inst.paidAmount += amountToApply;
    inst.pendingAmount -= amountToApply;
    inst.lastPaymentDate = todayStr;
    remainingMoney -= amountToApply;

    // Determinar nuevo estado de la cuota
    let resultingStatus: InstallmentStatus;
    if (inst.pendingAmount > 0) {
      // Pago parcial
      resultingStatus = 'PARCIAL';
    } else {
      // Totalmente saldada
      if (inst.dueDate > todayStr) {
        resultingStatus = 'ADELANTADA';
      } else {
        resultingStatus = 'PAGADA';
      }
    }
    inst.status = resultingStatus;

    breakdown.push({
      installmentId: inst.id,
      installmentNumber: inst.installmentNumber,
      amountApplied: amountToApply,
      previousPending,
      newPending: inst.pendingAmount,
      resultingStatus,
    });
  }

  // Verificar si todo el crédito quedó pagado
  const allPaid = updatedInstallments.every((inst) => inst.pendingAmount === 0);
  const updatedLoan: Loan = {
    ...loan,
    status: allPaid ? 'PAID' : loan.status,
    updatedAt: todayStr,
  };

  const payment: Payment = {
    id: paymentId,
    idempotencyKey,
    loanId: loan.id,
    customerId: loan.customerId,
    collectorId,
    sessionId,
    amountReceived,
    paymentMethod,
    installmentsBreakdown: breakdown,
    notes,
    status: 'COMPLETED',
    createdAt: todayStr,
  };

  return {
    updatedLoan,
    updatedInstallments,
    payment,
  };
}

/**
 * Métricas de mora deterministas fácticas.
 * Registra días, cuotas y saldo vencido SIN inventar fórmulas no autorizadas.
 */
export interface DelinquencySummary {
  hasDelinquency: boolean;
  overdueDays: number;
  overdueInstallmentsCount: number;
  overdueAmount: number;
  surchargeAmount: number; // Siempre 0 si la estrategia de mora no está definida
}

export function calculateDelinquencyMetrics(
  installments: Installment[],
  todayStr: string,
  config: DelinquencyStrategyConfig = DEFAULT_BUSINESS_CONFIG.delinquency
): DelinquencySummary {
  const today = new Date(todayStr + 'T00:00:00');
  
  let overdueDays = 0;
  let overdueInstallmentsCount = 0;
  let overdueAmount = 0;

  for (const inst of installments) {
    if (inst.pendingAmount <= 0) continue;

    const dueDate = new Date(inst.dueDate + 'T00:00:00');
    const diffTime = today.getTime() - dueDate.getTime();
    const diffDays = Math.floor(diffTime / (1000 * 60 * 60 * 24));

    if (diffDays > config.graceDays) {
      overdueInstallmentsCount++;
      overdueAmount += inst.pendingAmount;
      if (diffDays > overdueDays) {
        overdueDays = diffDays;
      }
    }
  }

  let surchargeAmount = 0;
  if (config.isSurchargeEnabled) {
    // Si en el futuro el negocio activa recargo, se aplica aquí
    if (config.surchargeType === 'PERCENTAGE_DAILY') {
      surchargeAmount = Math.round(overdueAmount * config.surchargeValue * overdueDays);
    } else if (config.surchargeType === 'FIXED') {
      surchargeAmount = config.surchargeValue;
    }
    if (config.maxSurchargeCap && surchargeAmount > config.maxSurchargeCap) {
      surchargeAmount = config.maxSurchargeCap;
    }
  }

  return {
    hasDelinquency: overdueInstallmentsCount > 0,
    overdueDays,
    overdueInstallmentsCount,
    overdueAmount,
    surchargeAmount,
  };
}

/**
 * Resultado del cuadre diario de efectivo (Opción B: balance neto real con signo + base de inicio).
 * - collectedPlusBase = collectedCash + openingRouteBase
 * - signedNetCashFlow conserva el signo real (ej. ($175.000 + $50.000) - $95.000 - $10.000 = $120.000)
 *   para que cada cobro nuevo se refleje de inmediato en el flujo del día sin congelarse en $0.
 * - cashToHandOver representa el efectivo físico esperado a entregar a oficina (mínimo $0).
 * - coveredByBaseDeficit indica cuánto del desembolso/gasto del día fue cubierto por la oficina.
 */
export interface DailyCashReconciliation {
  openingRouteBase: number;
  collectedPlusBase: number;
  signedNetCashFlow: number;
  cashToHandOver: number;
  coveredByBaseDeficit: number;
  isDeficitCoveredByBase: boolean;
}

export function calculateDailyCashReconciliation(params: {
  collectedCash: number;
  openingRouteBase?: number;
  expensesToday: number;
  disbursedToday: number;
  recaudoRetiradoToday?: number;
}): DailyCashReconciliation {
  const collected = Math.round(params.collectedCash || 0);
  const openingBase = Math.max(0, Math.round(params.openingRouteBase || 0));
  const expenses = Math.round(params.expensesToday || 0);
  const disbursed = Math.round(params.disbursedToday || 0);
  const recaudoRetirado = Math.round(params.recaudoRetiradoToday || 0);

  const collectedPlusBase = collected + openingBase;
  const signedNetCashFlow = collectedPlusBase - expenses - disbursed - recaudoRetirado;
  const cashToHandOver = Math.max(0, signedNetCashFlow);
  const coveredByBaseDeficit = signedNetCashFlow < 0 ? Math.abs(signedNetCashFlow) : 0;

  return {
    openingRouteBase: openingBase,
    collectedPlusBase,
    signedNetCashFlow,
    cashToHandOver,
    coveredByBaseDeficit,
    isDeficitCoveredByBase: signedNetCashFlow < 0,
  };
}

/**
 * Filtra exclusivamente los pagos completados correspondientes a la jornada activa (`todayStr`).
 * Mantiene paridad exacta con el cálculo diario de `localStore.getDailyRouteMetrics`.
 */
export function filterSessionDayPayments(
  payments: Payment[],
  todayStr: string,
  session?: Pick<CollectionSession, 'id' | 'date'> | null
): Payment[] {
  const sessionId = session?.id;
  const isCurrentSessionDate = Boolean(sessionId && session?.date === todayStr);
  return (payments || []).filter(
    (p) =>
      p.status === 'COMPLETED' &&
      (Boolean(p.createdAt?.startsWith(todayStr)) ||
        (isCurrentSessionDate && p.sessionId === sessionId))
  );
}

/**
 * Utilidades de fecha para control operativo y renovación automática a las 00:00 horas
 */
export const APP_TIMEZONE = 'America/Bogota';

export function getLocalTodayStr(date: Date = new Date()): string {
  try {
    const parts = new Intl.DateTimeFormat('en-CA', {
      timeZone: APP_TIMEZONE,
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
    }).formatToParts(date);
    const y = parts.find((p) => p.type === 'year')?.value;
    const m = parts.find((p) => p.type === 'month')?.value;
    const d = parts.find((p) => p.type === 'day')?.value;
    if (y && m && d) return y + '-' + m + '-' + d;
  } catch {
    // Fallback al reloj local
  }
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

/** Alias histórico: la implementación única vive en business-rules.addDays. */
export const addDaysToDate = addDays;
export const getLocalDateStr = getLocalTodayStr;

export function getMsUntilNextMidnight(): number {
  const now = new Date();
  try {
    const parts = new Intl.DateTimeFormat('en-US', {
      timeZone: APP_TIMEZONE,
      hour: 'numeric',
      minute: 'numeric',
      second: 'numeric',
      hour12: false,
    }).formatToParts(now);
    const h = Number(parts.find((p) => p.type === 'hour')?.value ?? now.getHours()) % 24;
    const m = Number(parts.find((p) => p.type === 'minute')?.value ?? now.getMinutes());
    const s = Number(parts.find((p) => p.type === 'second')?.value ?? now.getSeconds());
    const elapsedMs = (h * 3600 + m * 60 + s) * 1000 + now.getMilliseconds();
    return Math.max(1000, 86400000 - elapsedMs + 1000);
  } catch {
    const nextMidnight = new Date(now.getFullYear(), now.getMonth(), now.getDate() + 1, 0, 0, 1);
    return Math.max(1000, nextMidnight.getTime() - now.getTime());
  }
}

// =========================================================================
// MATEMÁTICAS FINANCIERAS LEGALES (SISTEMA FRANCÉS, EA% USURA) Y SCORING
// =========================================================================

export interface FrenchInstallmentRow {
  installmentNumber: number;
  paymentAmount: number;
  principalPortion: number;
  interestPortion: number;
  remainingPrincipal: number;
}

export interface FrenchLoanSummary {
  principal: number;
  periodicRate: number;
  totalInterest: number;
  totalAgreed: number;
  installmentCount: number;
  regularInstallment: number;
  schedule: FrenchInstallmentRow[];
}

/** Amortización sobre saldos (Sistema Francés) con reconciliación exacta en la última cuota. */
export function calculateFrenchLoanSummary(
  principal: number,
  periodicRate: number,
  installmentCount: number
): FrenchLoanSummary {
  if (principal <= 0 || periodicRate < 0 || installmentCount < 1) {
    throw new Error('Parámetros inválidos para amortización francesa');
  }

  let regularPayment: number;
  if (periodicRate === 0) {
    regularPayment = divideIntHalfUp(principal, installmentCount, 2);
  } else {
    const pow = Math.pow(1 + periodicRate, installmentCount);
    regularPayment = roundHalfUp((principal * periodicRate * pow) / (pow - 1), 2);
  }

  const schedule: FrenchInstallmentRow[] = [];
  let remaining = roundHalfUp(principal, 2);
  let totalInterest = 0;
  let totalAgreed = 0;

  for (let n = 1; n <= installmentCount; n++) {
    const interestPortion = multiplyRateHalfUp(remaining, periodicRate, 2);
    let principalPortion: number;
    let paymentAmount: number;
    if (n === installmentCount) {
      principalPortion = remaining;
      paymentAmount = addMoney(principalPortion, interestPortion);
    } else {
      principalPortion = subMoney(regularPayment, interestPortion);
      if (principalPortion > remaining) principalPortion = remaining;
      paymentAmount = addMoney(principalPortion, interestPortion);
    }
    remaining = subMoney(remaining, principalPortion);
    totalInterest = addMoney(totalInterest, interestPortion);
    totalAgreed = addMoney(totalAgreed, paymentAmount);
    schedule.push({
      installmentNumber: n,
      paymentAmount,
      principalPortion,
      interestPortion,
      remainingPrincipal: remaining,
    });
  }

  return {
    principal: roundHalfUp(principal, 2),
    periodicRate,
    totalInterest,
    totalAgreed,
    installmentCount,
    regularInstallment: regularPayment,
    schedule,
  };
}

/** Calcula la Tasa Efectiva Anual (EA%) equivalente para evaluar cumplimiento frente al tope de usura SFC. */
export function calculateEffectiveAnnualRatePercent(
  principal: number,
  installmentAmount: number,
  installmentCount: number,
  frequency: LoanFrequency = 'DAILY'
): number {
  if (principal <= 0 || installmentAmount <= 0 || installmentCount < 1) return 0;
  if (installmentAmount * installmentCount <= principal) return 0;

  let low = 0;
  let high = 5.0;
  for (let iter = 0; iter < 120; iter++) {
    const mid = (low + high) / 2;
    const pv = mid <= 1e-12
      ? installmentAmount * installmentCount
      : (installmentAmount * (1 - Math.pow(1 + mid, -installmentCount))) / mid;
    if (pv > principal) low = mid;
    else high = mid;
  }
  const periodicRate = (low + high) / 2;
  const periodsPerYear =
    frequency === 'MONTHLY' ? 12 : frequency === 'BIWEEKLY' ? 24 : frequency === 'WEEKLY' ? 52 : 312;
  const ea = (Math.pow(1 + periodicRate, periodsPerYear) - 1) * 100;
  if (!Number.isFinite(ea) || ea < 0) return 0;
  return roundHalfUp(Math.min(ea, 9999.99), 2);
}

export function evaluateUsuryCompliance(
  effectiveAnnualPercent: number,
  configuredUsuryCapEaPercent: number
): { effectiveAnnualPercent: number; usuryCapEaPercent: number; exceedsCap: boolean; message: string } {
  const ea = roundHalfUp(effectiveAnnualPercent, 2);
  const cap = roundHalfUp(configuredUsuryCapEaPercent, 2);
  if (cap <= 0) {
    return { effectiveAnnualPercent: ea, usuryCapEaPercent: 0, exceedsCap: false, message: 'Tope de usura no configurado' };
  }
  const exceedsCap = ea > cap;
  return {
    effectiveAnnualPercent: ea,
    usuryCapEaPercent: cap,
    exceedsCap,
    message: exceedsCap
      ? `ALERTA LEGAL: Tasa EA equivalente (${ea}%) supera el tope configurado (${cap}% EA).`
      : `Dentro del límite configurado (${ea}% EA <= ${cap}% EA).`,
  };
}

export interface InternalCreditScoreResult {
  score: number;
  band: 'A' | 'B' | 'C' | 'D';
  recommendedLimit: number;
  summary: string;
}

/**
 * Puntaje crediticio interno (0–1000, bandas A/B/C/D) calculado exclusivamente sobre
 * el comportamiento histórico real del cliente dentro de Kredia.
 */
export function calculateInternalCreditScore(params: {
  completedLoansCount: number;
  totalInstallmentsEvaluated: number;
  onTimeInstallments: number;
  currentOverdueDays: number;
  brokenPromisesCount: number;
  lastLoanPrincipal: number;
}): InternalCreditScoreResult {
  let score = 550;
  score += Math.min(200, Math.max(0, params.completedLoansCount) * 50);
  if (params.totalInstallmentsEvaluated > 0) {
    const ratio = Math.max(0, Math.min(1, params.onTimeInstallments / params.totalInstallmentsEvaluated));
    score += Math.round((ratio - 0.5) * 300);
  }
  if (params.currentOverdueDays > 0) {
    score -= Math.min(350, params.currentOverdueDays * 10);
  }
  score -= Math.min(200, Math.max(0, params.brokenPromisesCount) * 40);
  score = Math.max(0, Math.min(1000, score));

  const band: 'A' | 'B' | 'C' | 'D' =
    score >= 800 ? 'A' : score >= 650 ? 'B' : score >= 450 ? 'C' : 'D';
  const basePrincipal = Math.max(100_000, params.lastLoanPrincipal || 100_000);
  const multiplier = band === 'A' ? 1.5 : band === 'B' ? 1.2 : band === 'C' ? 0.8 : 0;
  const recommendedLimit = Math.round((basePrincipal * multiplier) / 10_000) * 10_000;

  return {
    score,
    band,
    recommendedLimit,
    summary:
      band === 'A'
        ? 'Excelente historial: elegible para ampliación de cupo'
        : band === 'B'
          ? 'Buen comportamiento: elegible para renovación estándar'
          : band === 'C'
            ? 'Riesgo moderado: mantener o reducir cupo con seguimiento'
            : 'Alto riesgo: requiere autorización administrativa antes de prestar',
  };
}


