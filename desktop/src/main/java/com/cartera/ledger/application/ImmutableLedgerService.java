package com.cartera.ledger.application;

import com.cartera.infrastructure.persistence.entity.FinancialEventEntity;
import com.cartera.infrastructure.persistence.repository.FinancialEventRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Servicio del Libro Mayor Financiero Inmutable (patrón Datomic / Nubank append-only + Hash-Chain SHA-256
 * + Partida Doble PUC).
 * - Solo permite insertar hechos nuevos (con idempotencia por office_id + idempotency_key).
 * - Encadena criptográficamente cada evento al anterior (prev_hash -> entry_hash SHA-256).
 * - Genera automáticamente asientos balanceados de partida doble (Débito = Crédito).
 * - Opera exclusivamente con BigDecimal.
 */
@Service
public class ImmutableLedgerService {

    public static final String GENESIS_HASH = "GENESIS";

    public record LedgerBalanceSnapshot(
            String officeId,
            String routeId,
            int eventsCount,
            BigDecimal portfolioBalance,
            BigDecimal cashBalance,
            BigDecimal digitalBalance,
            BigDecimal administrativeTotal
    ) {}

    public record LedgerIntegrityReport(
            String officeId,
            boolean verified,
            int eventsChecked,
            Integer brokenSequenceNo,
            boolean hashChainIntact,
            boolean doubleEntryBalanced,
            BigDecimal totalDebits,
            BigDecimal totalCredits,
            String summary
    ) {}

    public record AppendEventCommand(
            String officeId,
            String idempotencyKey,
            String eventType,
            String entityType,
            String entityId,
            String routeId,
            String customerId,
            String actorUserId,
            BigDecimal amount,
            BigDecimal cashDelta,
            BigDecimal digitalDelta,
            BigDecimal portfolioDelta,
            String payloadJson,
            String occurredAtIso
    ) {}

    private final FinancialEventRepository repository;
    private final DoubleEntryAccountingService doubleEntryService;

    public ImmutableLedgerService(FinancialEventRepository repository) {
        this(repository, null);
    }

    @Autowired
    public ImmutableLedgerService(
            FinancialEventRepository repository,
            @Autowired(required = false) DoubleEntryAccountingService doubleEntryService
    ) {
        this.repository = repository;
        this.doubleEntryService = doubleEntryService;
    }

    /**
     * Inserta un hecho financiero inmutable de forma idempotente, calculando su hash encadenado SHA-256
     * y contabilizando automáticamente el asiento balanceado de partida doble.
     */
    @Transactional
    public FinancialEventEntity appendIdempotent(AppendEventCommand cmd) {
        if (cmd.officeId() == null || cmd.officeId().isBlank()) {
            throw new IllegalArgumentException("officeId es obligatorio para registrar un hecho financiero.");
        }
        if (cmd.idempotencyKey() == null || cmd.idempotencyKey().isBlank()) {
            throw new IllegalArgumentException("idempotencyKey es obligatorio.");
        }

        String officeId = cmd.officeId().trim();
        String idempotencyKey = cmd.idempotencyKey().trim();

        Optional<FinancialEventEntity> existing =
                repository.findByOfficeIdAndIdempotencyKey(officeId, idempotencyKey);
        if (existing.isPresent()) {
            return existing.get();
        }

        String now = Instant.now().toString();
        String occurredAt = (cmd.occurredAtIso() == null || cmd.occurredAtIso().isBlank()) ? now : cmd.occurredAtIso();
        String amountStr = scale(cmd.amount());
        String cashStr = scale(cmd.cashDelta());
        String digitalStr = scale(cmd.digitalDelta());
        String portfolioStr = scale(cmd.portfolioDelta());

        List<FinancialEventEntity> prior = repository.findByOfficeIdOrderBySequenceNoAsc(officeId);
        String prevHash = GENESIS_HASH;
        if (!prior.isEmpty()) {
            String lastEntryHash = prior.get(prior.size() - 1).getEntryHash();
            if (lastEntryHash != null && lastEntryHash.length() == 64) {
                prevHash = lastEntryHash;
            }
        }

        String entryHash = computeEntryHash(
                prevHash, officeId, idempotencyKey, cmd.eventType(), cmd.entityId(),
                amountStr, cashStr, digitalStr, portfolioStr, occurredAt
        );

        FinancialEventEntity entity = new FinancialEventEntity(
                "evt-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                officeId,
                idempotencyKey,
                cmd.eventType(),
                cmd.entityType(),
                cmd.entityId(),
                cmd.routeId(),
                cmd.customerId(),
                cmd.actorUserId(),
                amountStr,
                cashStr,
                digitalStr,
                portfolioStr,
                cmd.payloadJson() == null || cmd.payloadJson().isBlank() ? "{}" : cmd.payloadJson(),
                occurredAt,
                now,
                prevHash,
                entryHash
        );
        FinancialEventEntity saved = repository.save(entity);
        if (doubleEntryService != null) {
            doubleEntryService.postForEvent(saved);
        }
        return saved;
    }

    /**
     * Verifica la integridad criptográfica (Hash-Chain SHA-256) y el cuadre de Partida Doble
     * de todo el Libro Mayor de una oficina. Detecta alteraciones externas en SQLite.
     */
    @Transactional(readOnly = true)
    public LedgerIntegrityReport verifyIntegrity(String officeId) {
        List<FinancialEventEntity> events = (officeId == null || officeId.isBlank() || "ALL".equalsIgnoreCase(officeId))
                ? repository.findAll()
                : repository.findByOfficeIdOrderBySequenceNoAsc(officeId);

        String expectedPrev = GENESIS_HASH;
        Integer brokenSeq = null;
        int checked = 0;

        for (FinancialEventEntity e : events) {
            checked++;
            String storedHash = e.getEntryHash() == null ? "" : e.getEntryHash().trim();
            if (storedHash.isEmpty()) {
                // Evento legado previo a V7 sin hash; no rompe cadena retroactiva
                continue;
            }
            String storedPrev = (e.getPrevHash() == null || e.getPrevHash().isBlank()) ? GENESIS_HASH : e.getPrevHash().trim();
            if (!expectedPrev.equals(storedPrev)) {
                brokenSeq = e.getSequenceNo();
                break;
            }
            String recomputed = computeEntryHash(
                    storedPrev,
                    e.getOfficeId(),
                    e.getIdempotencyKey(),
                    e.getEventType(),
                    e.getEntityId(),
                    e.getAmount(),
                    e.getCashDelta(),
                    e.getDigitalDelta(),
                    e.getPortfolioDelta(),
                    e.getOccurredAt()
            );
            if (!recomputed.equalsIgnoreCase(storedHash)) {
                brokenSeq = e.getSequenceNo();
                break;
            }
            expectedPrev = storedHash;
        }

        boolean chainOk = brokenSeq == null;
        DoubleEntryAccountingService.TrialBalance tb = doubleEntryService != null
                ? doubleEntryService.computeTrialBalance(officeId)
                : new DoubleEntryAccountingService.TrialBalance(officeId, 0, BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2), true, List.of());

        boolean verified = chainOk && tb.balanced();
        String summary;
        if (verified) {
            summary = "VERIFICADO — " + checked + " eventos encadenados intactos | Partida doble cuadrada (Débitos = Créditos = $" + tb.totalDebits().toPlainString() + ")";
        } else if (!chainOk) {
            summary = "ALTERADO — Cadena criptográfica rota en secuencia #" + brokenSeq;
        } else {
            summary = "ALTERADO — Descuadre en partida doble: Débitos $" + tb.totalDebits() + " vs Créditos $" + tb.totalCredits();
        }

        return new LedgerIntegrityReport(
                officeId == null ? "ALL" : officeId,
                verified,
                checked,
                brokenSeq,
                chainOk,
                tb.balanced(),
                tb.totalDebits(),
                tb.totalCredits(),
                summary
        );
    }

    /**
     * Proyección determinista de saldos desde los hechos inmutables de una oficina (o ruta).
     */
    @Transactional(readOnly = true)
    public LedgerBalanceSnapshot computeBalance(String officeId, String routeIdFilter) {
        List<FinancialEventEntity> events = (routeIdFilter == null || routeIdFilter.isBlank() || "ALL".equalsIgnoreCase(routeIdFilter))
                ? repository.findByOfficeIdOrderBySequenceNoAsc(officeId)
                : repository.findByOfficeIdAndRouteIdOrderBySequenceNoAsc(officeId, routeIdFilter);

        BigDecimal portfolio = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal cash = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal digital = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        for (FinancialEventEntity e : events) {
            portfolio = portfolio.add(new BigDecimal(e.getPortfolioDelta()));
            cash = cash.add(new BigDecimal(e.getCashDelta()));
            digital = digital.add(new BigDecimal(e.getDigitalDelta()));
        }

        BigDecimal administrative = portfolio.add(cash).add(digital);
        return new LedgerBalanceSnapshot(
                officeId,
                routeIdFilter == null ? "ALL" : routeIdFilter,
                events.size(),
                portfolio,
                cash,
                digital,
                administrative
        );
    }

    public static String computeEntryHash(
            String prevHash,
            String officeId,
            String idempotencyKey,
            String eventType,
            String entityId,
            String amount,
            String cashDelta,
            String digitalDelta,
            String portfolioDelta,
            String occurredAt
    ) {
        String canonical = String.join("|",
                safe(prevHash),
                safe(officeId),
                safe(idempotencyKey),
                safe(eventType),
                safe(entityId),
                safe(amount),
                safe(cashDelta),
                safe(digitalDelta),
                safe(portfolioDelta),
                safe(occurredAt)
        );
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("Error calculando hash-chain SHA-256", ex);
        }
    }

    private static String safe(String v) {
        return v == null ? "" : v.trim();
    }

    private static String scale(BigDecimal val) {
        return (val == null ? BigDecimal.ZERO : val).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
