package com.cartera.settlement.application;

import com.cartera.infrastructure.persistence.entity.CashMovementEntity;
import com.cartera.infrastructure.persistence.entity.PaymentEntity;
import com.cartera.payments.domain.PaymentMethods;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Clasificación de cuentas de caja y deduplicación determinista de movimientos.
 * Garantiza relación 1:1 máxima por payment_id para entradas PAGO_CUOTA y salidas ANULACION_PAGO,
 * evitando que reversos duplicados en Supabase o reintentos descuadren Base en caja y Patrimonio.
 */
public final class CashLedger {
    private CashLedger() { }

    public static Map<String, PaymentEntity> index(List<PaymentEntity> payments) {
        if (payments == null || payments.isEmpty()) {
            return Map.of();
        }
        return payments.stream().collect(Collectors.toMap(PaymentEntity::getId, p -> p, (a, b) -> a));
    }

    public static boolean isPhysical(CashMovementEntity movement, Map<String, PaymentEntity> payments) {
        if ("DESCUENTO_NOMINA_DESCUADRE".equals(movement.getCategory())) return false;
        if ("PAGO_CUOTA".equals(movement.getCategory()) || "ANULACION_PAGO".equals(movement.getCategory())) {
            var payment = payments.get(movement.getReferenceId());
            if (payment == null) throw new IllegalStateException("Movimiento de pago sin comprobante: " + movement.getId());
            return PaymentMethods.isCash(payment.getMethod());
        }
        return true;
    }

    public static boolean isPaymentCollectionCategory(String category) {
        if (category == null) return false;
        String u = category.trim().toUpperCase(Locale.ROOT);
        return "PAGO_CUOTA".equals(u) || "COBRO_CUOTA".equals(u) || "COLLECTION".equals(u);
    }

    public static boolean isPaymentReversalCategory(String category) {
        if (category == null) return false;
        String u = category.trim().toUpperCase(Locale.ROOT);
        return "ANULACION_PAGO".equals(u) || "REVERSO_PAGO".equals(u) || "PAYMENT_REVERSAL".equals(u);
    }

    /**
     * Indica si un movimiento corresponde a un pago/reverso digital ocurrido exactamente en la jornada operativa `dateIso`.
     * En Móvil (`local-store.ts`), únicamente el recaudo digital de la jornada activa aparece en `Fondos digitales`,
     * mientras que recaudos digitales de jornadas previas se integran a `Base en oficina`.
     */
    public static boolean isDigitalOnOperatingDate(
            CashMovementEntity movement,
            Map<String, PaymentEntity> payments,
            String operatingDateIso
    ) {
        if (movement == null || operatingDateIso == null || operatingDateIso.isBlank()) {
            return false;
        }
        if ("DESCUENTO_NOMINA_DESCUADRE".equalsIgnoreCase(movement.getCategory())) {
            return false;
        }
        boolean physical;
        try {
            physical = isPhysical(movement, payments);
        } catch (Exception ignored) {
            return false;
        }
        if (physical) {
            return false;
        }
        String refDate = null;
        if (movement.getReferenceId() != null && payments != null) {
            PaymentEntity p = payments.get(movement.getReferenceId());
            if (p != null && p.getCreatedAt() != null && p.getCreatedAt().length() >= 10) {
                refDate = p.getCreatedAt().substring(0, 10);
            }
        }
        if (refDate == null && movement.getCreatedAt() != null && movement.getCreatedAt().length() >= 10) {
            refDate = movement.getCreatedAt().substring(0, 10);
        }
        return operatingDateIso.equals(refDate);
    }

    /**
     * Deduplica de forma determinista entradas `PAGO_CUOTA` y salidas `ANULACION_PAGO` por `reference_id`.
     * Conserva siempre la primera fila cronológica válida y descarta duplicados excedentes (ej. doble reverso
     * para un mismo pago anulado que provocaría un hueco contable igual al monto del pago).
     */
    public static List<CashMovementEntity> deduplicateMovements(
            List<CashMovementEntity> rawMovements,
            Map<String, PaymentEntity> payments
    ) {
        if (rawMovements == null || rawMovements.isEmpty()) {
            return List.of();
        }
        Map<String, PaymentEntity> safePayments = payments != null ? payments : Map.of();
        List<CashMovementEntity> ordered = new ArrayList<>(rawMovements);
        ordered.sort(Comparator
                .comparing((CashMovementEntity m) -> m.getCreatedAt() == null ? "" : m.getCreatedAt())
                .thenComparing(m -> m.getId() == null ? "" : m.getId()));

        Map<String, BigDecimal> seenCollectionByRef = new HashMap<>();
        Map<String, BigDecimal> seenReversalByRef = new HashMap<>();
        List<CashMovementEntity> clean = new ArrayList<>(ordered.size());

        for (CashMovementEntity m : ordered) {
            if (m == null) continue;
            String ref = m.getReferenceId() != null ? m.getReferenceId().trim() : "";
            BigDecimal amt = m.getAmount() != null ? m.getAmount() : BigDecimal.ZERO;

            if (!ref.isEmpty() && isPaymentCollectionCategory(m.getCategory())) {
                PaymentEntity payment = safePayments.get(ref);
                BigDecimal cap = (payment != null && payment.getAmount() != null) ? payment.getAmount() : amt;
                BigDecimal prev = seenCollectionByRef.getOrDefault(ref, BigDecimal.ZERO);
                if (amt.signum() > 0 && prev.add(amt).compareTo(cap) > 0) {
                    continue;
                }
                seenCollectionByRef.put(ref, prev.add(amt));
                clean.add(m);
                continue;
            }

            if (!ref.isEmpty() && isPaymentReversalCategory(m.getCategory())) {
                PaymentEntity payment = safePayments.get(ref);
                BigDecimal cap = (payment != null && payment.getAmount() != null) ? payment.getAmount() : amt;
                BigDecimal prev = seenReversalByRef.getOrDefault(ref, BigDecimal.ZERO);
                if (amt.signum() > 0 && prev.add(amt).compareTo(cap) > 0) {
                    continue;
                }
                seenReversalByRef.put(ref, prev.add(amt));
                clean.add(m);
                continue;
            }

            clean.add(m);
        }
        return clean;
    }
}
