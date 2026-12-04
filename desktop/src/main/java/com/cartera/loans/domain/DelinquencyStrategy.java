package com.cartera.loans.domain;

import com.cartera.domain.money.Money;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Estrategia abstracta para el cálculo de recargos por mora.
 *
 * Cumple la Constitución del proyecto:
 * - Por defecto la estrategia activa es NONE ($0), sin inventar fórmulas de mora.
 * - Solo cuando una oficina configure explícitamente una política aprobada por negocio
 *   (porcentaje diario/mensual o tarifa fija tras días de gracia), se aplica dicha estrategia.
 */
public interface DelinquencyStrategy {

    enum Mode {
        NONE,
        DAILY_PERCENT_OF_OVERDUE,
        FIXED_PER_OVERDUE_DAY
    }

    record DelinquencyInput(
            Money overduePrincipalOrInstallment,
            int overdueDays,
            int graceDays,
            BigDecimal configuredRateOrFee,
            Money maxCap
    ) {}

    Mode mode();

    Money calculateSurcharge(DelinquencyInput input);

    /** Estrategia por defecto: $0 sin recargos implícitos ni inventados. */
    static DelinquencyStrategy none() {
        return new NoOpDelinquencyStrategy();
    }

    /** Factoría explícita desde configuración de oficina. */
    static DelinquencyStrategy fromMode(Mode mode) {
        if (mode == null || mode == Mode.NONE) {
            return none();
        }
        return new ConfigurableDelinquencyStrategy(mode);
    }

    final class NoOpDelinquencyStrategy implements DelinquencyStrategy {
        @Override
        public Mode mode() {
            return Mode.NONE;
        }

        @Override
        public Money calculateSurcharge(DelinquencyInput input) {
            return Money.ZERO;
        }
    }

    final class ConfigurableDelinquencyStrategy implements DelinquencyStrategy {
        private final Mode mode;

        public ConfigurableDelinquencyStrategy(Mode mode) {
            this.mode = mode == null ? Mode.NONE : mode;
        }

        @Override
        public Mode mode() {
            return mode;
        }

        @Override
        public Money calculateSurcharge(DelinquencyInput input) {
            if (mode == Mode.NONE || input == null || input.overduePrincipalOrInstallment() == null) {
                return Money.ZERO;
            }
            int effectiveDays = input.overdueDays() - Math.max(0, input.graceDays());
            if (effectiveDays <= 0 || !input.overduePrincipalOrInstallment().isPositive()) {
                return Money.ZERO;
            }
            BigDecimal rate = input.configuredRateOrFee() == null ? BigDecimal.ZERO : input.configuredRateOrFee();
            if (rate.signum() <= 0) {
                return Money.ZERO;
            }

            BigDecimal raw;
            if (mode == Mode.DAILY_PERCENT_OF_OVERDUE) {
                raw = input.overduePrincipalOrInstallment().amount()
                        .multiply(rate)
                        .multiply(BigDecimal.valueOf(effectiveDays))
                        .setScale(2, RoundingMode.HALF_UP);
            } else {
                raw = rate.multiply(BigDecimal.valueOf(effectiveDays)).setScale(2, RoundingMode.HALF_UP);
            }

            if (input.maxCap() != null && input.maxCap().isPositive() && raw.compareTo(input.maxCap().amount()) > 0) {
                raw = input.maxCap().amount();
            }
            return new Money(raw);
        }
    }
}
