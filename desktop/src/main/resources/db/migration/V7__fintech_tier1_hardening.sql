-- =========================================================================
-- V7: ENDURECIMIENTO FINTECH TIER-1 (HASH-CHAIN, PARTIDA DOBLE PUC,
-- BLOQUEO FUERZA BRUTA, 2FA TOTP, HABEAS DATA ARCO, AMORTIZACIÓN LEGAL,
-- GEOLOCALIZACIÓN OPCIONAL Y TELEMETRÍA OPERATIVA)
-- =========================================================================

-- 1. Encadenamiento criptográfico SHA-256 en el libro mayor inmutable
ALTER TABLE financial_event ADD COLUMN prev_hash TEXT NOT NULL DEFAULT 'GENESIS';
ALTER TABLE financial_event ADD COLUMN entry_hash TEXT NOT NULL DEFAULT '';

-- 2. Libro Mayor de Partida Doble (Plan Único de Cuentas - PUC) — Append-Only
CREATE TABLE IF NOT EXISTS ledger_journal_entry (
    id TEXT PRIMARY KEY,
    office_id TEXT NOT NULL,
    financial_event_id TEXT NOT NULL UNIQUE,
    event_type TEXT NOT NULL,
    route_id TEXT,
    description TEXT NOT NULL,
    total_debit TEXT NOT NULL,
    total_credit TEXT NOT NULL,
    occurred_at TEXT NOT NULL,
    created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS ledger_journal_line (
    id TEXT PRIMARY KEY,
    entry_id TEXT NOT NULL REFERENCES ledger_journal_entry(id),
    office_id TEXT NOT NULL,
    account_code TEXT NOT NULL,
    account_name TEXT NOT NULL,
    debit TEXT NOT NULL DEFAULT '0.00',
    credit TEXT NOT NULL DEFAULT '0.00',
    memo TEXT NOT NULL DEFAULT ''
);

CREATE INDEX IF NOT EXISTS idx_ledger_journal_entry_office
    ON ledger_journal_entry (office_id, occurred_at);

CREATE INDEX IF NOT EXISTS idx_ledger_journal_line_office_account
    ON ledger_journal_line (office_id, account_code);

CREATE TRIGGER IF NOT EXISTS trg_ledger_journal_entry_no_update
BEFORE UPDATE ON ledger_journal_entry
BEGIN
    SELECT RAISE(ABORT, 'IMMUTABLE_LEDGER_VIOLATION: ledger_journal_entry is append-only.');
END;

CREATE TRIGGER IF NOT EXISTS trg_ledger_journal_entry_no_delete
BEFORE DELETE ON ledger_journal_entry
BEGIN
    SELECT RAISE(ABORT, 'IMMUTABLE_LEDGER_VIOLATION: ledger_journal_entry is append-only.');
END;

CREATE TRIGGER IF NOT EXISTS trg_ledger_journal_line_no_update
BEFORE UPDATE ON ledger_journal_line
BEGIN
    SELECT RAISE(ABORT, 'IMMUTABLE_LEDGER_VIOLATION: ledger_journal_line is append-only.');
END;

CREATE TRIGGER IF NOT EXISTS trg_ledger_journal_line_no_delete
BEFORE DELETE ON ledger_journal_line
BEGIN
    SELECT RAISE(ABORT, 'IMMUTABLE_LEDGER_VIOLATION: ledger_journal_line is append-only.');
END;

-- 3. Protección contra fuerza bruta en inicios de sesión locales
CREATE TABLE IF NOT EXISTS login_attempt (
    username_key TEXT PRIMARY KEY,
    failed_count INTEGER NOT NULL DEFAULT 0,
    first_failed_at TEXT,
    locked_until TEXT,
    updated_at TEXT NOT NULL
);

-- 4. Segundo factor de autenticación (2FA TOTP RFC 6238) opcional
CREATE TABLE IF NOT EXISTS user_mfa (
    user_id TEXT PRIMARY KEY,
    totp_secret TEXT NOT NULL,
    enabled INTEGER NOT NULL DEFAULT 0,
    recovery_codes_json TEXT NOT NULL DEFAULT '[]',
    last_used_step INTEGER,
    updated_at TEXT NOT NULL
);

-- 5. Visitas de no pago en tabla relacional dedicada
CREATE TABLE IF NOT EXISTS non_payment_visit (
    id TEXT PRIMARY KEY,
    customer_id TEXT NOT NULL,
    loan_id TEXT NOT NULL,
    collector_id TEXT,
    reason TEXT NOT NULL DEFAULT 'OTRO',
    reason_label TEXT NOT NULL DEFAULT 'No pagó',
    notes TEXT NOT NULL DEFAULT '',
    visit_date TEXT NOT NULL,
    created_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_non_payment_visit_customer_date
    ON non_payment_visit (customer_id, visit_date);

-- 6. Cumplimiento Habeas Data (Ley 1581 de 2012) y Derechos ARCO
ALTER TABLE customer ADD COLUMN habeas_data_accepted_at TEXT;
ALTER TABLE customer ADD COLUMN habeas_data_policy_version TEXT;
ALTER TABLE customer ADD COLUMN habeas_data_evidence TEXT;
ALTER TABLE customer ADD COLUMN is_anonymized INTEGER NOT NULL DEFAULT 0;
ALTER TABLE customer ADD COLUMN anonymized_at TEXT;

-- 7. Modalidad de amortización legal y Tasa Efectiva Anual (EA)
ALTER TABLE loan ADD COLUMN amortization_type TEXT NOT NULL DEFAULT 'FLAT';
ALTER TABLE loan ADD COLUMN effective_annual_rate TEXT;

-- 8. Geolocalización opcional en pagos de campo
ALTER TABLE payment ADD COLUMN geo_lat REAL;
ALTER TABLE payment ADD COLUMN geo_lng REAL;
ALTER TABLE payment ADD COLUMN geo_accuracy_m REAL;

-- 9. Telemetría operativa local (sin PII)
CREATE TABLE IF NOT EXISTS operational_telemetry (
    id TEXT PRIMARY KEY,
    office_id TEXT NOT NULL DEFAULT 'LOCAL',
    platform TEXT NOT NULL DEFAULT 'DESKTOP',
    app_version TEXT NOT NULL DEFAULT '',
    category TEXT NOT NULL,
    event_code TEXT NOT NULL,
    severity TEXT NOT NULL DEFAULT 'INFO',
    duration_ms INTEGER,
    metadata_json TEXT NOT NULL DEFAULT '{}',
    occurred_at TEXT NOT NULL,
    synced INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_operational_telemetry_occurred
    ON operational_telemetry (occurred_at DESC);
