package com.cartera.analytics.application;

import com.cartera.infrastructure.persistence.entity.InstallmentEntity;
import com.cartera.infrastructure.persistence.entity.LoanEntity;
import com.cartera.infrastructure.persistence.entity.PaymentPromiseEntity;
import com.cartera.infrastructure.persistence.repository.InstallmentRepository;
import com.cartera.infrastructure.persistence.repository.LoanRepository;
import com.cartera.infrastructure.persistence.repository.PaymentPromiseRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Motor de Analítica Ejecutiva de Cartera (BI Nivel Fintech) y Scoring Crediticio Interno:
 * - PAR 1, PAR 7, PAR 30, PAR 90 (Portfolio At Risk en monto y porcentaje sobre cartera activa).
 * - Análisis de Cosechas Mensuales (Vintage Analysis: colocación, recaudo, saldo vencido y tasa de recuperación).
 * - Proyección de Flujo de Caja a 7, 15 y 30 días basada en cuotas programadas pendientes.
 * - Scoring Crediticio Interno (0–1000, bandas A/B/C/D) con cupo máximo sugerido basado en historial propio.
 */
@Service
public class PortfolioAnalyticsService {

    public record ParMetrics(
            BigDecimal totalActivePortfolio,
            BigDecimal par1Amount,
            BigDecimal par1Percent,
            BigDecimal par7Amount,
            BigDecimal par7Percent,
            BigDecimal par30Amount,
            BigDecimal par30Percent,
            BigDecimal par90Amount,
            BigDecimal par90Percent,
            int activeLoansCount,
            int delinquentLoansCount
    ) {}

    public record VintageCohort(
            String cohortMonth,
            int loansCount,
            BigDecimal principalPlaced,
            BigDecimal totalAgreed,
            BigDecimal totalCollected,
            BigDecimal overdueBalance,
            BigDecimal recoveryRatePercent
    ) {}

    public record CashflowProjection(
            LocalDate asOfDate,
            BigDecimal expectedNext7Days,
            BigDecimal expectedNext15Days,
            BigDecimal expectedNext30Days
    ) {}

    public record CreditScoreResult(
            String customerId,
            int score,
            String band,
            BigDecimal recommendedLimit,
            int completedLoansCount,
            int maxOverdueDays,
            int brokenPromisesCount,
            String summary
    ) {}

    private final LoanRepository loanRepository;
    private final InstallmentRepository installmentRepository;
    private final PaymentPromiseRepository promiseRepository;

    public PortfolioAnalyticsService(
            LoanRepository loanRepository,
            InstallmentRepository installmentRepository,
            @Autowired(required = false) PaymentPromiseRepository promiseRepository
    ) {
        this.loanRepository = loanRepository;
        this.installmentRepository = installmentRepository;
        this.promiseRepository = promiseRepository;
    }

    /** Calcula PAR 1, PAR 7, PAR 30 y PAR 90 sobre la cartera activa a la fecha indicada. */
    @Transactional(readOnly = true)
    public ParMetrics computeParMetrics(LocalDate asOfDate, String routeIdFilter) {
        LocalDate refDate = asOfDate != null ? asOfDate : LocalDate.now();
        List<LoanEntity> activeLoans = filterByRoute(loanRepository.findAll(), routeIdFilter).stream()
                .filter(PortfolioAnalyticsService::isActiveLoan)
                .toList();

        Map<String, List<InstallmentEntity>> instByLoan = groupInstallmentsByLoan(installmentRepository.findAll());

        BigDecimal totalActive = zero();
        BigDecimal par1 = zero();
        BigDecimal par7 = zero();
        BigDecimal par30 = zero();
        BigDecimal par90 = zero();
        int delinquentCount = 0;

        for (LoanEntity loan : activeLoans) {
            List<InstallmentEntity> insts = instByLoan.getOrDefault(loan.getId(), List.of());
            BigDecimal loanRemaining = zero();
            int maxOverdueDays = 0;

            for (InstallmentEntity inst : insts) {
                BigDecimal rem = remaining(inst);
                if (rem.signum() <= 0) continue;
                loanRemaining = loanRemaining.add(rem);
                LocalDate due = parseDate(inst.getDueDate());
                if (due != null && due.isBefore(refDate)) {
                    int days = (int) ChronoUnit.DAYS.between(due, refDate);
                    if (days > maxOverdueDays) maxOverdueDays = days;
                }
            }

            if (loanRemaining.signum() <= 0) continue;
            totalActive = totalActive.add(loanRemaining);

            // Estándar microfinanciero PAR-X: todo el saldo pendiente del crédito entra al tramo si su cuota más vencida >= X días
            if (maxOverdueDays >= 1) {
                delinquentCount++;
                par1 = par1.add(loanRemaining);
            }
            if (maxOverdueDays >= 7) {
                par7 = par7.add(loanRemaining);
            }
            if (maxOverdueDays >= 30) {
                par30 = par30.add(loanRemaining);
            }
            if (maxOverdueDays >= 90) {
                par90 = par90.add(loanRemaining);
            }
        }

        return new ParMetrics(
                totalActive,
                par1, pct(par1, totalActive),
                par7, pct(par7, totalActive),
                par30, pct(par30, totalActive),
                par90, pct(par90, totalActive),
                activeLoans.size(),
                delinquentCount
        );
    }

    /** Genera el análisis de cosechas mensuales (Vintage Analysis) ordenado del mes más reciente al más antiguo. */
    @Transactional(readOnly = true)
    public List<VintageCohort> computeMonthlyVintages(LocalDate asOfDate, String routeIdFilter) {
        LocalDate refDate = asOfDate != null ? asOfDate : LocalDate.now();
        List<LoanEntity> loans = filterByRoute(loanRepository.findAll(), routeIdFilter).stream()
                .filter(l -> !isCancelledLoan(l))
                .toList();
        Map<String, List<InstallmentEntity>> instByLoan = groupInstallmentsByLoan(installmentRepository.findAll());

        Map<String, List<LoanEntity>> byMonth = new LinkedHashMap<>();
        for (LoanEntity loan : loans) {
            String start = loan.getStartDate() != null && loan.getStartDate().length() >= 7
                    ? loan.getStartDate().substring(0, 7)
                    : "SIN-FECHA";
            byMonth.computeIfAbsent(start, k -> new ArrayList<>()).add(loan);
        }

        List<VintageCohort> result = new ArrayList<>();
        for (Map.Entry<String, List<LoanEntity>> entry : byMonth.entrySet()) {
            BigDecimal principal = zero();
            BigDecimal agreed = zero();
            BigDecimal collected = zero();
            BigDecimal overdue = zero();

            for (LoanEntity loan : entry.getValue()) {
                principal = principal.add(safeBd(loan.getPrincipal()));
                agreed = agreed.add(safeBd(loan.getTotalAgreed()));
                for (InstallmentEntity inst : instByLoan.getOrDefault(loan.getId(), List.of())) {
                    collected = collected.add(safeBd(inst.getPaidAmount()));
                    BigDecimal rem = remaining(inst);
                    if (rem.signum() > 0 && isActiveLoan(loan)) {
                        LocalDate due = parseDate(inst.getDueDate());
                        if (due != null && due.isBefore(refDate)) {
                            overdue = overdue.add(rem);
                        }
                    }
                }
            }

            result.add(new VintageCohort(
                    entry.getKey(),
                    entry.getValue().size(),
                    principal,
                    agreed,
                    collected,
                    overdue,
                    pct(collected, agreed)
            ));
        }
        result.sort(Comparator.comparing(VintageCohort::cohortMonth).reversed());
        return result;
    }

    /** Proyecta el recaudo esperado en los próximos 7, 15 y 30 días desde las cuotas pendientes activas. */
    @Transactional(readOnly = true)
    public CashflowProjection computeCashflowProjection(LocalDate asOfDate, String routeIdFilter) {
        LocalDate refDate = asOfDate != null ? asOfDate : LocalDate.now();
        LocalDate d7 = refDate.plusDays(7);
        LocalDate d15 = refDate.plusDays(15);
        LocalDate d30 = refDate.plusDays(30);

        List<LoanEntity> activeLoans = filterByRoute(loanRepository.findAll(), routeIdFilter).stream()
                .filter(PortfolioAnalyticsService::isActiveLoan)
                .toList();
        Map<String, List<InstallmentEntity>> instByLoan = groupInstallmentsByLoan(installmentRepository.findAll());

        BigDecimal p7 = zero();
        BigDecimal p15 = zero();
        BigDecimal p30 = zero();

        for (LoanEntity loan : activeLoans) {
            for (InstallmentEntity inst : instByLoan.getOrDefault(loan.getId(), List.of())) {
                BigDecimal rem = remaining(inst);
                if (rem.signum() <= 0) continue;
                LocalDate due = parseDate(inst.getDueDate());
                if (due == null || due.isBefore(refDate)) continue;
                if (!due.isAfter(d7)) p7 = p7.add(rem);
                if (!due.isAfter(d15)) p15 = p15.add(rem);
                if (!due.isAfter(d30)) p30 = p30.add(rem);
            }
        }

        return new CashflowProjection(refDate, p7, p15, p30);
    }

    /**
     * Calcula el Puntaje Crediticio Interno (0–1000, bandas A/B/C/D) y cupo sugerido de un cliente
     * usando exclusivamente su comportamiento real dentro de Kredia.
     */
    @Transactional(readOnly = true)
    public CreditScoreResult computeCustomerScore(String customerId, LocalDate asOfDate) {
        LocalDate refDate = asOfDate != null ? asOfDate : LocalDate.now();
        List<LoanEntity> loans = loanRepository.findAll().stream()
                .filter(l -> customerId.equals(l.getCustomerId()) && !isCancelledLoan(l))
                .toList();
        Map<String, List<InstallmentEntity>> instByLoan = groupInstallmentsByLoan(installmentRepository.findAll());

        int completedLoans = 0;
        int totalEvaluated = 0;
        int onTime = 0;
        int maxOverdueDays = 0;
        BigDecimal lastPrincipal = BigDecimal.valueOf(100_000);

        List<LoanEntity> sortedLoans = new ArrayList<>(loans);
        sortedLoans.sort(Comparator.comparing(l -> l.getCreatedAt() == null ? "" : l.getCreatedAt()));
        if (!sortedLoans.isEmpty()) {
            BigDecimal lp = sortedLoans.get(sortedLoans.size() - 1).getPrincipal();
            if (lp != null && lp.compareTo(BigDecimal.ZERO) > 0) {
                lastPrincipal = lp;
            }
        }

        for (LoanEntity loan : loans) {
            if (isCompletedLoan(loan)) {
                completedLoans++;
            }
            for (InstallmentEntity inst : instByLoan.getOrDefault(loan.getId(), List.of())) {
                LocalDate due = parseDate(inst.getDueDate());
                BigDecimal rem = remaining(inst);
                boolean paid = rem.signum() <= 0;
                if (paid) {
                    totalEvaluated++;
                    onTime++;
                } else if (due != null && due.isBefore(refDate)) {
                    totalEvaluated++;
                    int days = (int) ChronoUnit.DAYS.between(due, refDate);
                    if (days > maxOverdueDays) maxOverdueDays = days;
                }
            }
        }

        int brokenPromises = 0;
        if (promiseRepository != null) {
            for (PaymentPromiseEntity pr : promiseRepository.findAll()) {
                if (customerId.equals(pr.getCustomerId()) && "INCUMPLIDA".equalsIgnoreCase(pr.getStatus())) {
                    brokenPromises++;
                }
            }
        }

        int score = 550;
        score += Math.min(200, completedLoans * 50);
        if (totalEvaluated > 0) {
            double ratio = (double) onTime / (double) totalEvaluated;
            score += (int) Math.round((ratio - 0.5) * 300.0);
        }
        if (maxOverdueDays > 0) {
            score -= Math.min(350, maxOverdueDays * 10);
        }
        score -= Math.min(200, brokenPromises * 40);
        score = Math.max(0, Math.min(1000, score));

        String band = score >= 800 ? "A" : score >= 650 ? "B" : score >= 450 ? "C" : "D";
        BigDecimal multiplier = switch (band) {
            case "A" -> new BigDecimal("1.50");
            case "B" -> new BigDecimal("1.20");
            case "C" -> new BigDecimal("0.80");
            default -> BigDecimal.ZERO;
        };
        BigDecimal rawLimit = lastPrincipal.multiply(multiplier);
        BigDecimal roundedLimit = rawLimit
                .divide(BigDecimal.valueOf(10_000), 0, RoundingMode.HALF_UP)
                .multiply(BigDecimal.valueOf(10_000))
                .setScale(2, RoundingMode.HALF_UP);

        String summary = switch (band) {
            case "A" -> "Excelente historial: elegible para ampliación de cupo";
            case "B" -> "Buen comportamiento: elegible para renovación estándar";
            case "C" -> "Riesgo moderado: mantener o reducir cupo con seguimiento";
            default -> "Alto riesgo: requiere autorización administrativa antes de prestar";
        };

        return new CreditScoreResult(
                customerId,
                score,
                band,
                roundedLimit,
                completedLoans,
                maxOverdueDays,
                brokenPromises,
                summary
        );
    }

    private static List<LoanEntity> filterByRoute(List<LoanEntity> all, String routeIdFilter) {
        if (routeIdFilter == null || routeIdFilter.isBlank() || "ALL".equalsIgnoreCase(routeIdFilter)) {
            return all;
        }
        String target = routeIdFilter.trim();
        return all.stream()
                .filter(l -> l.getRouteId() != null && target.equalsIgnoreCase(l.getRouteId().trim()))
                .toList();
    }

    private static Map<String, List<InstallmentEntity>> groupInstallmentsByLoan(List<InstallmentEntity> all) {
        Map<String, List<InstallmentEntity>> map = new HashMap<>();
        for (InstallmentEntity inst : all) {
            map.computeIfAbsent(inst.getLoanId(), k -> new ArrayList<>()).add(inst);
        }
        return map;
    }

    private static BigDecimal remaining(InstallmentEntity inst) {
        BigDecimal rem = safeBd(inst.getAmount()).subtract(safeBd(inst.getPaidAmount()));
        return rem.signum() > 0 ? rem : zero();
    }

    private static BigDecimal pct(BigDecimal part, BigDecimal total) {
        if (total == null || total.signum() <= 0 || part == null || part.signum() <= 0) {
            return zero();
        }
        return part.multiply(BigDecimal.valueOf(100)).divide(total, 2, RoundingMode.HALF_UP);
    }

    private static LocalDate parseDate(String iso) {
        if (iso == null || iso.isBlank()) return null;
        try {
            String trimmed = iso.trim();
            return LocalDate.parse(trimmed.length() >= 10 ? trimmed.substring(0, 10) : trimmed);
        } catch (Exception ex) {
            return null;
        }
    }

    private static BigDecimal safeBd(BigDecimal v) {
        return v == null ? zero() : v.setScale(2, RoundingMode.HALF_UP);
    }

    private static boolean isActiveLoan(LoanEntity l) {
        String s = l == null || l.getStatus() == null ? "" : l.getStatus().trim().toUpperCase();
        return "ACTIVE".equals(s) || "ACTIVO".equals(s);
    }

    private static boolean isCancelledLoan(LoanEntity l) {
        String s = l == null || l.getStatus() == null ? "" : l.getStatus().trim().toUpperCase();
        return "CANCELLED".equals(s) || "ANULADO".equals(s);
    }

    private static boolean isCompletedLoan(LoanEntity l) {
        String s = l == null || l.getStatus() == null ? "" : l.getStatus().trim().toUpperCase();
        return "PAID".equals(s) || "PAGADO".equals(s) || "RENEWED".equals(s) || "RENOVADO".equals(s);
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }
}
