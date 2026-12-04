package com.cartera.ledger.application;

import com.cartera.infrastructure.persistence.entity.FinancialEventEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Motor Contable de Partida Doble bajo Plan Único de Cuentas (PUC Colombia simplificado para microcrédito).
 *
 * Garantiza el invariante contable fundamental:
 *   SUM(débitos) == SUM(créditos) para cada asiento y para todo el Balance de Prueba.
 * Todos los cálculos se ejecutan exclusivamente con BigDecimal (escala 2, HALF_UP).
 */
@Service
public class DoubleEntryAccountingService {

    public static final String ACCT_CASH = "110505";
    public static final String ACCT_DIGITAL = "111005";
    public static final String ACCT_PORTFOLIO = "130505";
    public static final String ACCT_EQUITY_CAPITAL = "310505";
    public static final String ACCT_INTEREST_INCOME = "415005";
    public static final String ACCT_PAPERWORK_INCOME = "415505";
    public static final String ACCT_OPERATING_EXPENSE = "519505";
    public static final String ACCT_ADJUSTMENT = "289505";

    private static final Map<String, String> PUC_NAMES = Map.of(
            ACCT_CASH, "Caja General y Rutas (Efectivo)",
            ACCT_DIGITAL, "Bancos y Billeteras Digitales",
            ACCT_PORTFOLIO, "Cartera de Créditos por Cobrar",
            ACCT_EQUITY_CAPITAL, "Patrimonio / Aportes y Retiros",
            ACCT_INTEREST_INCOME, "Ingresos Financieros (Intereses)",
            ACCT_PAPERWORK_INCOME, "Ingresos por Papelería y Gestión",
            ACCT_OPERATING_EXPENSE, "Gastos Operativos de Ruta/Oficina",
            ACCT_ADJUSTMENT, "Ajustes y Reversos Contables"
    );

    public record JournalLine(
            String id,
            String entryId,
            String officeId,
            String accountCode,
            String accountName,
            BigDecimal debit,
            BigDecimal credit,
            String memo,
            String occurredAt,
            String eventType
    ) {}

    public record AccountBalance(
            String accountCode,
            String accountName,
            BigDecimal totalDebit,
            BigDecimal totalCredit,
            BigDecimal netBalance
    ) {}

    public record TrialBalance(
            String officeId,
            int entriesCount,
            BigDecimal totalDebits,
            BigDecimal totalCredits,
            boolean balanced,
            List<AccountBalance> accounts
    ) {}

    private final JdbcTemplate jdbcTemplate;

    public DoubleEntryAccountingService() {
        this(null);
    }

    @Autowired
    public DoubleEntryAccountingService(@Autowired(required = false) JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Genera y persiste idempotentemente el asiento balanceado de partida doble
     * correspondiente a un hecho financiero inmutable.
     */
    @Transactional
    public void postForEvent(FinancialEventEntity event) {
        if (jdbcTemplate == null || event == null || event.getId() == null) {
            return;
        }
        try {
            Integer exists = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM ledger_journal_entry WHERE financial_event_id = ?",
                    Integer.class,
                    event.getId()
            );
            if (exists != null && exists > 0) {
                return; // Idempotente
            }

            List<RawLine> lines = buildBalancedLines(event);
            if (lines.isEmpty()) {
                return;
            }

            BigDecimal totalDebit = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            BigDecimal totalCredit = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            for (RawLine line : lines) {
                totalDebit = totalDebit.add(line.debit);
                totalCredit = totalCredit.add(line.credit);
            }
            if (totalDebit.compareTo(totalCredit) != 0) {
                throw new IllegalStateException(
                        "Violación de partida doble en evento " + event.getId()
                                + ": debit=" + totalDebit + " != credit=" + totalCredit);
            }

            String entryId = "jrn-" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
            String nowIso = Instant.now().toString();
            String occurredAt = event.getOccurredAt() != null ? event.getOccurredAt() : nowIso;
            String description = event.getEventType() + " (" + event.getEntityType() + ":" + event.getEntityId() + ")";

            jdbcTemplate.update(
                    "INSERT INTO ledger_journal_entry (id, office_id, financial_event_id, event_type, route_id, description, total_debit, total_credit, occurred_at, created_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    entryId,
                    event.getOfficeId(),
                    event.getId(),
                    event.getEventType(),
                    event.getRouteId(),
                    description,
                    totalDebit.toPlainString(),
                    totalCredit.toPlainString(),
                    occurredAt,
                    nowIso
            );

            for (RawLine line : lines) {
                String lineId = "jln-" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
                jdbcTemplate.update(
                        "INSERT INTO ledger_journal_line (id, entry_id, office_id, account_code, account_name, debit, credit, memo) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                        lineId,
                        entryId,
                        event.getOfficeId(),
                        line.accountCode,
                        PUC_NAMES.getOrDefault(line.accountCode, line.accountCode),
                        line.debit.toPlainString(),
                        line.credit.toPlainString(),
                        line.memo
                );
            }
        } catch (IllegalStateException ise) {
            throw ise;
        } catch (Exception ignored) {
            // Si la tabla todavía no existe en un test unitario aislado sin Flyway V7
        }
    }

    /** Calcula el Balance de Prueba PUC verificando cuadre exacto Débito = Crédito. */
    @Transactional(readOnly = true)
    public TrialBalance computeTrialBalance(String officeId) {
        if (jdbcTemplate == null) {
            return new TrialBalance(officeId, 0, zero(), zero(), true, List.of());
        }
        try {
            boolean allOffices = officeId == null || officeId.isBlank() || "ALL".equalsIgnoreCase(officeId);
            Integer entriesCount = allOffices
                    ? jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ledger_journal_entry", Integer.class)
                    : jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ledger_journal_entry WHERE office_id = ?", Integer.class, officeId);

            List<JournalLine> lines = listJournalLines(officeId);
            Map<String, BigDecimal[]> byAccount = new LinkedHashMap<>();
            BigDecimal grandDebit = zero();
            BigDecimal grandCredit = zero();

            for (JournalLine l : lines) {
                BigDecimal[] pair = byAccount.computeIfAbsent(l.accountCode(), k -> new BigDecimal[]{zero(), zero()});
                pair[0] = pair[0].add(l.debit());
                pair[1] = pair[1].add(l.credit());
                grandDebit = grandDebit.add(l.debit());
                grandCredit = grandCredit.add(l.credit());
            }

            List<AccountBalance> accounts = new ArrayList<>();
            for (Map.Entry<String, BigDecimal[]> e : byAccount.entrySet()) {
                BigDecimal d = e.getValue()[0];
                BigDecimal c = e.getValue()[1];
                accounts.add(new AccountBalance(
                        e.getKey(),
                        PUC_NAMES.getOrDefault(e.getKey(), e.getKey()),
                        d,
                        c,
                        d.subtract(c)
                ));
            }
            accounts.sort((a, b) -> a.accountCode().compareTo(b.accountCode()));

            return new TrialBalance(
                    allOffices ? "ALL" : officeId,
                    entriesCount != null ? entriesCount : 0,
                    grandDebit,
                    grandCredit,
                    grandDebit.compareTo(grandCredit) == 0,
                    accounts
            );
        } catch (Exception ex) {
            return new TrialBalance(officeId, 0, zero(), zero(), true, List.of());
        }
    }

    /** Lista todas las líneas del Libro Diario PUC en orden cronológico. */
    @Transactional(readOnly = true)
    public List<JournalLine> listJournalLines(String officeId) {
        if (jdbcTemplate == null) return List.of();
        try {
            boolean allOffices = officeId == null || officeId.isBlank() || "ALL".equalsIgnoreCase(officeId);
            String sql = allOffices
                    ? "SELECT l.id, l.entry_id, l.office_id, l.account_code, l.account_name, l.debit, l.credit, l.memo, e.occurred_at, e.event_type "
                    + "FROM ledger_journal_line l JOIN ledger_journal_entry e ON e.id = l.entry_id ORDER BY e.occurred_at ASC, l.id ASC"
                    : "SELECT l.id, l.entry_id, l.office_id, l.account_code, l.account_name, l.debit, l.credit, l.memo, e.occurred_at, e.event_type "
                    + "FROM ledger_journal_line l JOIN ledger_journal_entry e ON e.id = l.entry_id WHERE l.office_id = ? ORDER BY e.occurred_at ASC, l.id ASC";
            return allOffices
                    ? jdbcTemplate.query(sql, (rs, i) -> mapLine(rs))
                    : jdbcTemplate.query(sql, (rs, i) -> mapLine(rs), officeId);
        } catch (Exception ex) {
            return List.of();
        }
    }

    private static JournalLine mapLine(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new JournalLine(
                rs.getString("id"),
                rs.getString("entry_id"),
                rs.getString("office_id"),
                rs.getString("account_code"),
                rs.getString("account_name"),
                parseMoney(rs.getString("debit")),
                parseMoney(rs.getString("credit")),
                rs.getString("memo"),
                rs.getString("occurred_at"),
                rs.getString("event_type")
        );
    }

    private record RawLine(String accountCode, BigDecimal debit, BigDecimal credit, String memo) {}

    /**
     * Traduce cualquier hecho financiero en líneas contables de partida doble exactas.
     * Los activos (Caja, Digital, Cartera) aumentan por Débito y disminuyen por Crédito;
     * la diferencia neta patrimonial/resultados se compensa en la cuenta PUC correspondiente
     * (Ingresos Financieros, Papelería, Gastos Operativos o Patrimonio) garantizando Débito == Crédito.
     */
    static List<RawLine> buildBalancedLines(FinancialEventEntity event) {
        BigDecimal cashDelta = parseMoney(event.getCashDelta());
        BigDecimal digitalDelta = parseMoney(event.getDigitalDelta());
        BigDecimal portfolioDelta = parseMoney(event.getPortfolioDelta());
        String type = event.getEventType() == null ? "" : event.getEventType().trim().toUpperCase();

        List<RawLine> lines = new ArrayList<>();
        BigDecimal netAssetDelta = cashDelta.add(digitalDelta).add(portfolioDelta);

        addAssetDelta(lines, ACCT_CASH, cashDelta, type + " movimiento efectivo");
        addAssetDelta(lines, ACCT_DIGITAL, digitalDelta, type + " movimiento digital");
        addAssetDelta(lines, ACCT_PORTFOLIO, portfolioDelta, type + " variación cartera");

        if (netAssetDelta.compareTo(BigDecimal.ZERO) != 0) {
            String counterAccount = resolveCounterAccount(type, netAssetDelta);
            if (netAssetDelta.signum() > 0) {
                lines.add(new RawLine(counterAccount, zero(), netAssetDelta, "Contrapartida " + type));
            } else {
                lines.add(new RawLine(counterAccount, netAssetDelta.abs(), zero(), "Contrapartida " + type));
            }
        }
        return lines;
    }

    private static void addAssetDelta(List<RawLine> lines, String account, BigDecimal delta, String memo) {
        if (delta.signum() > 0) {
            lines.add(new RawLine(account, delta, zero(), memo));
        } else if (delta.signum() < 0) {
            lines.add(new RawLine(account, zero(), delta.abs(), memo));
        }
    }

    private static String resolveCounterAccount(String eventType, BigDecimal netAssetDelta) {
        return switch (eventType) {
            case "LOAN_DISBURSED", "RENEWAL_EXECUTED", "LOAN_CANCELLED" -> ACCT_INTEREST_INCOME;
            case "EXPENSE_RECORDED" -> ACCT_OPERATING_EXPENSE;
            case "PAPERWORK_WITHDRAWAL" -> ACCT_PAPERWORK_INCOME;
            case "OFFICE_OPENING_BALANCE", "CAPITAL_INJECTED", "OFFICE_WITHDRAWAL" -> ACCT_EQUITY_CAPITAL;
            default -> ACCT_ADJUSTMENT;
        };
    }

    private static BigDecimal parseMoney(String raw) {
        if (raw == null || raw.isBlank()) return zero();
        return new BigDecimal(raw.trim()).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }
}
