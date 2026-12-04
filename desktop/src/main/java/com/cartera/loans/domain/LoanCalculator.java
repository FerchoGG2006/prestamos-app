package com.cartera.loans.domain;

import com.cartera.domain.money.Money;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Calculadora financiera determinista en BigDecimal:
 * - Soporta modalidad tradicional (interés plano sobre capital inicial, por defecto).
 * - Soporta amortización sobre saldos (sistema francés / cuota fija).
 * - Calcula Tasa Efectiva Anual (EA%) equivalente y evaluación frente al tope de usura SFC configurable.
 */
public final class LoanCalculator {

    private static final MathContext MC = new MathContext(12, RoundingMode.HALF_UP);

    private LoanCalculator() { }

    public static LoanQuote quote(Money principal, BigDecimal interestRate, int installmentCount) {
        Objects.requireNonNull(principal, "principal is required");
        Objects.requireNonNull(interestRate, "interest rate is required");
        if (!principal.isPositive() || interestRate.signum() < 0 || installmentCount < 1) {
            throw new IllegalArgumentException("Invalid loan terms");
        }
        var interest = principal.multiply(interestRate);
        var total = principal.add(interest);
        var installment = new Money(total.amount().divide(BigDecimal.valueOf(installmentCount), 0, RoundingMode.HALF_UP));
        var paperwork = calculatePaperworkFee(principal);
        var netDisbursement = principal.subtract(paperwork);
        return new LoanQuote(principal, interestRate, interest, total, installmentCount, installment, paperwork, netDisbursement);
    }

    /**
     * Cotiza un crédito en modalidad de amortización sobre saldos (Sistema Francés / cuota fija).
     * Garantiza exactitud en BigDecimal: la suma de amortización a capital de todas las cuotas
     * equivale exactamente al capital inicial (ajustando el residuo de redondeo en la última cuota).
     *
     * @param principal capital inicial
     * @param periodicRate tasa por periodo de cuota en decimal (ej. 0.02 = 2% por cuota/periodo)
     * @param installmentCount número total de cuotas
     * @param feePer100k tarifa de papelería por cada $100.000 (puede ser 0)
     */
    public static FrenchLoanQuote quoteFrench(
            Money principal,
            BigDecimal periodicRate,
            int installmentCount,
            BigDecimal feePer100k
    ) {
        Objects.requireNonNull(principal, "principal is required");
        Objects.requireNonNull(periodicRate, "periodicRate is required");
        if (!principal.isPositive() || periodicRate.signum() < 0 || installmentCount < 1) {
            throw new IllegalArgumentException("Invalid French loan terms");
        }

        BigDecimal p = principal.amount();
        BigDecimal regularPayment;
        if (periodicRate.signum() == 0) {
            regularPayment = p.divide(BigDecimal.valueOf(installmentCount), 0, RoundingMode.HALF_UP);
        } else {
            BigDecimal onePlusR = BigDecimal.ONE.add(periodicRate, MC);
            BigDecimal pow = onePlusR.pow(installmentCount, MC);
            BigDecimal numerator = p.multiply(periodicRate, MC).multiply(pow, MC);
            BigDecimal denominator = pow.subtract(BigDecimal.ONE, MC);
            regularPayment = numerator.divide(denominator, 0, RoundingMode.HALF_UP);
        }

        List<FrenchInstallmentRow> rows = new ArrayList<>(installmentCount);
        BigDecimal remaining = p.setScale(0, RoundingMode.HALF_UP);
        BigDecimal totalInterest = BigDecimal.ZERO;
        BigDecimal totalAgreed = BigDecimal.ZERO;

        for (int n = 1; n <= installmentCount; n++) {
            BigDecimal interestPart = remaining.multiply(periodicRate).setScale(0, RoundingMode.HALF_UP);
            BigDecimal principalPart;
            BigDecimal paymentAmt;
            if (n == installmentCount) {
                principalPart = remaining;
                paymentAmt = principalPart.add(interestPart);
            } else {
                principalPart = regularPayment.subtract(interestPart).setScale(0, RoundingMode.HALF_UP);
                if (principalPart.signum() < 0) {
                    principalPart = BigDecimal.ZERO;
                }
                if (principalPart.compareTo(remaining) > 0) {
                    principalPart = remaining;
                }
                paymentAmt = principalPart.add(interestPart);
            }
            remaining = remaining.subtract(principalPart);
            totalInterest = totalInterest.add(interestPart);
            totalAgreed = totalAgreed.add(paymentAmt);
            rows.add(new FrenchInstallmentRow(
                    n,
                    new Money(paymentAmt),
                    new Money(principalPart),
                    new Money(interestPart),
                    new Money(remaining)
            ));
        }

        Money paperwork = calculatePaperworkFee(principal, feePer100k != null ? feePer100k : BigDecimal.ZERO);
        Money netDisbursement = principal.subtract(paperwork);
        return new FrenchLoanQuote(
                principal,
                periodicRate,
                new Money(totalInterest),
                new Money(totalAgreed),
                installmentCount,
                new Money(regularPayment),
                paperwork,
                netDisbursement,
                List.copyOf(rows)
        );
    }

    /**
     * Calcula la Tasa Efectiva Anual (EA en porcentaje, p. ej. 28.45 = 28.45% EA) equivalente
     * de un préstamo con pagos uniformes mediante método numérico de bisección sobre el TIR periódico.
     */
    public static BigDecimal calculateEffectiveAnnualRatePercent(
            Money principal,
            Money installmentAmount,
            int installmentCount,
            String frequency
    ) {
        if (principal == null || installmentAmount == null || !principal.isPositive() || installmentCount < 1) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        double p = principal.amount().doubleValue();
        double pmt = installmentAmount.amount().doubleValue();
        if (pmt * installmentCount <= p) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }

        // Bisección determinista para tasa periódica r tal que PV(pmt, r, n) == p
        double low = 0.0;
        double high = 5.0; // hasta 500% por período
        for (int iter = 0; iter < 120; iter++) {
            double mid = (low + high) / 2.0;
            double pv = presentValue(pmt, mid, installmentCount);
            if (pv > p) {
                low = mid;
            } else {
                high = mid;
            }
        }
        double periodicRate = (low + high) / 2.0;
        double periodsPerYear = periodsPerYearForFrequency(frequency);
        double ea = (Math.pow(1.0 + periodicRate, periodsPerYear) - 1.0) * 100.0;
        if (!Double.isFinite(ea) || ea < 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        // Tope de representación segura para evitar overflow extremo en microcréditos diarios cortos
        double capped = Math.min(ea, 9999.99);
        return BigDecimal.valueOf(capped).setScale(2, RoundingMode.HALF_UP);
    }

    /** Evalúa si la Tasa Efectiva Anual (EA%) cumple el tope de usura configurado por la oficina (SFC). */
    public static UsuryCheckResult evaluateUsuryCompliance(BigDecimal effectiveAnnualPercent, BigDecimal configuredUsuryCapEaPercent) {
        BigDecimal ea = effectiveAnnualPercent == null ? BigDecimal.ZERO : effectiveAnnualPercent.setScale(2, RoundingMode.HALF_UP);
        if (configuredUsuryCapEaPercent == null || configuredUsuryCapEaPercent.signum() <= 0) {
            return new UsuryCheckResult(ea, BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), false, "Tope de usura no configurado");
        }
        BigDecimal cap = configuredUsuryCapEaPercent.setScale(2, RoundingMode.HALF_UP);
        boolean exceeds = ea.compareTo(cap) > 0;
        String message = exceeds
                ? "ALERTA LEGAL: Tasa EA equivalente (" + ea + "%) supera el tope configurado (" + cap + "% EA)."
                : "Dentro del límite configurado (" + ea + "% EA <= " + cap + "% EA).";
        return new UsuryCheckResult(ea, cap, exceeds, message);
    }

    private static double presentValue(double pmt, double r, int n) {
        if (r <= 1e-12) return pmt * n;
        return pmt * (1.0 - Math.pow(1.0 + r, -n)) / r;
    }

    public static double periodsPerYearForFrequency(String frequency) {
        String f = frequency == null ? "DAILY" : frequency.trim().toUpperCase(Locale.ROOT);
        return switch (f) {
            case "DIARIO", "DAILY" -> 312.0; // ~26 días hábiles/mes (excluyendo domingos)
            case "SEMANAL", "WEEKLY" -> 52.0;
            case "QUINCENAL", "BIWEEKLY" -> 24.0;
            case "MENSUAL", "MONTHLY" -> 12.0;
            default -> 312.0;
        };
    }

    /**
     * Calcula el descuento de papelería / cartulina ($5.000 por cada $100.000 de capital).
     * Si el resultado da fracciones intermedias (ej. $13.500, $15.500, $17.500),
     * se redondea hacia arriba al siguiente millar ($1.000).
     */
    public static Money calculatePaperworkFee(Money principal) {
        return calculatePaperworkFee(principal, BigDecimal.valueOf(5000));
    }

    public static Money calculatePaperworkFee(Money principal, BigDecimal feePer100k) {
        if (principal == null || !principal.isPositive()) {
            return Money.ZERO;
        }
        BigDecimal rate = (feePer100k != null && feePer100k.compareTo(BigDecimal.ZERO) >= 0)
                ? feePer100k
                : BigDecimal.valueOf(5000);
        if (rate.compareTo(BigDecimal.ZERO) == 0) {
            return Money.ZERO;
        }
        BigDecimal rawFee = principal.amount().multiply(rate)
                .divide(BigDecimal.valueOf(100000), 2, RoundingMode.HALF_UP);
        BigDecimal thousands = rawFee.divide(BigDecimal.valueOf(1000), 0, RoundingMode.CEILING);
        return new Money(thousands.multiply(BigDecimal.valueOf(1000)));
    }

    public record LoanQuote(Money principal, BigDecimal interestRate, Money interest,
                            Money totalAgreed, int installmentCount, Money regularInstallment,
                            Money paperworkFee, Money netDisbursement) {
        public LoanQuote(Money principal, BigDecimal interestRate, Money interest,
                         Money totalAgreed, int installmentCount, Money regularInstallment) {
            this(principal, interestRate, interest, totalAgreed, installmentCount, regularInstallment,
                 calculatePaperworkFee(principal), principal.subtract(calculatePaperworkFee(principal)));
        }
    }

    public record FrenchInstallmentRow(
            int installmentNumber,
            Money paymentAmount,
            Money principalPortion,
            Money interestPortion,
            Money remainingPrincipal
    ) {}

    public record FrenchLoanQuote(
            Money principal,
            BigDecimal periodicRate,
            Money totalInterest,
            Money totalAgreed,
            int installmentCount,
            Money regularInstallment,
            Money paperworkFee,
            Money netDisbursement,
            List<FrenchInstallmentRow> schedule
    ) {}

    public record UsuryCheckResult(
            BigDecimal effectiveAnnualPercent,
            BigDecimal usuryCapEaPercent,
            boolean exceedsCap,
            String message
    ) {}
}
