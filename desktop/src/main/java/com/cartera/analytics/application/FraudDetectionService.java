package com.cartera.analytics.application;

import com.cartera.infrastructure.persistence.entity.AuditLogEntity;
import com.cartera.infrastructure.persistence.entity.CashMovementEntity;
import com.cartera.infrastructure.persistence.entity.DailySettlementEntity;
import com.cartera.infrastructure.persistence.entity.PaymentEntity;
import com.cartera.infrastructure.persistence.repository.AuditLogRepository;
import com.cartera.infrastructure.persistence.repository.CashMovementRepository;
import com.cartera.infrastructure.persistence.repository.DailySettlementRepository;
import com.cartera.infrastructure.persistence.repository.PaymentRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Detector Determinista de Anomalías y Antifraude Operativo (sin APIs externas):
 * 1. Anulaciones / reversos reiterados por el mismo usuario (>= 3 en el mismo día).
 * 2. Pagos registrados fuera del horario operativo configurado (por defecto 06:00–21:00).
 * 3. Gastos de ruta atípicos (> 2.5x del gasto promedio histórico y > $50.000).
 * 4. Diferencias de arqueo recurrentes (>= 2 liquidaciones con descuadre en los últimos 7 días).
 */
@Service
public class FraudDetectionService {

    public enum Severity { HIGH, MEDIUM }

    public record FraudAlert(
            String ruleCode,
            Severity severity,
            String actorOrRoute,
            String title,
            String detail,
            String detectedDate
    ) {}

    private final PaymentRepository paymentRepository;
    private final CashMovementRepository cashMovementRepository;
    private final DailySettlementRepository settlementRepository;
    private final AuditLogRepository auditLogRepository;

    public FraudDetectionService(
            PaymentRepository paymentRepository,
            CashMovementRepository cashMovementRepository,
            DailySettlementRepository settlementRepository,
            @Autowired(required = false) AuditLogRepository auditLogRepository
    ) {
        this.paymentRepository = paymentRepository;
        this.cashMovementRepository = cashMovementRepository;
        this.settlementRepository = settlementRepository;
        this.auditLogRepository = auditLogRepository;
    }

    @Transactional(readOnly = true)
    public List<FraudAlert> detectAnomalies(LocalDate asOfDate) {
        return detectAnomalies(asOfDate, 6, 21);
    }

    @Transactional(readOnly = true)
    public List<FraudAlert> detectAnomalies(LocalDate asOfDate, int openHour, int closeHour) {
        LocalDate refDate = asOfDate != null ? asOfDate : LocalDate.now();
        List<FraudAlert> alerts = new ArrayList<>();

        detectOffHoursPayments(alerts, openHour, closeHour);
        detectRepeatedReversals(alerts);
        detectOutlierExpenses(alerts, refDate);
        detectRecurringCashDiscrepancies(alerts, refDate);

        alerts.sort((a, b) -> {
            int sev = a.severity().compareTo(b.severity());
            if (sev != 0) return sev;
            return b.detectedDate().compareTo(a.detectedDate());
        });
        return alerts;
    }

    private void detectOffHoursPayments(List<FraudAlert> alerts, int openHour, int closeHour) {
        if (paymentRepository == null) return;
        for (PaymentEntity p : paymentRepository.findAll()) {
            String st = p.getStatus() == null ? "" : p.getStatus().trim().toUpperCase(Locale.ROOT);
            if (!("COMPLETED".equals(st) || "APLICADO".equals(st) || "REGISTRADO".equals(st))) continue;
            LocalDateTime dt = parseDateTime(p.getCreatedAt());
            if (dt == null) continue;
            int hour = dt.getHour();
            if (hour < openHour || hour >= closeHour) {
                alerts.add(new FraudAlert(
                        "OFF_HOURS_PAYMENT",
                        Severity.MEDIUM,
                        p.getCollectorId() != null ? p.getCollectorId() : "N/A",
                        "Cobro fuera de horario operativo",
                        "Pago " + p.getId() + " por $" + safeAmount(p.getAmount()) + " registrado a las "
                                + String.format(Locale.ROOT, "%02d:%02d", dt.getHour(), dt.getMinute())
                                + " (ventana " + openHour + ":00-" + closeHour + ":00).",
                        dt.toLocalDate().toString()
                ));
            }
        }
    }

    private void detectRepeatedReversals(List<FraudAlert> alerts) {
        if (auditLogRepository == null) return;
        Map<String, Integer> reversalsByActorDay = new HashMap<>();
        for (AuditLogEntity log : auditLogRepository.findAll()) {
            String act = log.getAction() == null ? "" : log.getAction().toUpperCase(Locale.ROOT);
            if (!(act.contains("REVERS") || act.contains("ANUL") || act.contains("CANCEL_LOAN"))) continue;
            String day = extractDatePart(log.getCreatedAt());
            String actor = log.getUserId() != null ? log.getUserId() : "SISTEMA";
            String key = actor + "|" + day;
            reversalsByActorDay.merge(key, 1, Integer::sum);
        }
        for (Map.Entry<String, Integer> entry : reversalsByActorDay.entrySet()) {
            if (entry.getValue() >= 3) {
                String[] parts = entry.getKey().split("\\|", 2);
                alerts.add(new FraudAlert(
                        "REPEATED_REVERSALS",
                        Severity.HIGH,
                        parts[0],
                        "Múltiples anulaciones/reversos en el mismo día",
                        "El usuario " + parts[0] + " registró " + entry.getValue()
                                + " anulaciones o reversos el " + parts[1] + ".",
                        parts[1]
                ));
            }
        }
    }

    private void detectOutlierExpenses(List<FraudAlert> alerts, LocalDate refDate) {
        if (cashMovementRepository == null) return;
        List<CashMovementEntity> expenses = cashMovementRepository.findAll().stream()
                .filter(cm -> "EXPENSE".equalsIgnoreCase(cm.getCategory()) && cm.getAmount() != null && cm.getAmount().signum() > 0)
                .toList();
        if (expenses.size() < 3) return;

        BigDecimal sum = BigDecimal.ZERO;
        for (CashMovementEntity e : expenses) {
            sum = sum.add(e.getAmount());
        }
        BigDecimal avg = sum.divide(BigDecimal.valueOf(expenses.size()), 2, RoundingMode.HALF_UP);
        BigDecimal threshold = avg.multiply(new BigDecimal("2.50")).max(BigDecimal.valueOf(50_000));

        for (CashMovementEntity e : expenses) {
            if (e.getAmount().compareTo(threshold) > 0) {
                String dateStr = extractDatePart(e.getCreatedAt());
                alerts.add(new FraudAlert(
                        "OUTLIER_EXPENSE",
                        Severity.MEDIUM,
                        e.getRouteId() != null ? e.getRouteId() : "OFICINA",
                        "Gasto operativo atípico detectado",
                        "Gasto de $" + safeAmount(e.getAmount()) + " (" + e.getDescription()
                                + ") supera 2.5x el promedio histórico ($" + avg.toPlainString() + ").",
                        dateStr.isEmpty() ? refDate.toString() : dateStr
                ));
            }
        }
    }

    private void detectRecurringCashDiscrepancies(List<FraudAlert> alerts, LocalDate refDate) {
        if (settlementRepository == null) return;
        LocalDate weekAgo = refDate.minusDays(7);
        int discrepantCount = 0;
        BigDecimal totalAbsDiff = BigDecimal.ZERO;

        for (DailySettlementEntity ds : settlementRepository.findAll()) {
            BigDecimal diff = ds.getCashDifference();
            if (diff == null || diff.compareTo(BigDecimal.ZERO) == 0) continue;
            LocalDate settledDate = parseDate(ds.getSettledAt());
            if (settledDate != null && !settledDate.isBefore(weekAgo) && !settledDate.isAfter(refDate)) {
                discrepantCount++;
                totalAbsDiff = totalAbsDiff.add(diff.abs());
            }
        }

        if (discrepantCount >= 2) {
            alerts.add(new FraudAlert(
                    "RECURRING_ARQUEO_DISCREPANCY",
                    Severity.HIGH,
                    "LIQUIDACIONES",
                    "Diferencias de arqueo recurrentes en 7 días",
                    "Se detectaron " + discrepantCount + " liquidaciones con diferencia de caja en los últimos 7 días (acumulado absoluto: $"
                            + totalAbsDiff.setScale(2, RoundingMode.HALF_UP).toPlainString() + ").",
                    refDate.toString()
            ));
        }
    }

    private static LocalDateTime parseDateTime(String iso) {
        if (iso == null || iso.isBlank()) return null;
        try {
            String s = iso.trim().replace(" ", "T");
            if (s.length() > 19) s = s.substring(0, 19);
            if (s.length() < 16) return null;
            return LocalDateTime.parse(s);
        } catch (Exception ex) {
            return null;
        }
    }

    private static LocalDate parseDate(String iso) {
        String p = extractDatePart(iso);
        if (p.isEmpty()) return null;
        try {
            return LocalDate.parse(p);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String extractDatePart(String iso) {
        if (iso == null || iso.trim().length() < 10) return "";
        return iso.trim().substring(0, 10);
    }

    private static String safeAmount(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
