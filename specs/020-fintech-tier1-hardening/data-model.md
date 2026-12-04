# Data Model: Endurecimiento Fintech Tier-1 (`020-fintech-tier1-hardening`)

## 1. Seguridad, Sesiones y MFA

### `private.office_sessions` (Supabase — columnas aditivas)
- `device_id TEXT`
- `device_label TEXT`
- `last_seen_at TIMESTAMPTZ DEFAULT NOW()`
- `rotated_from_hash TEXT`

### `private.login_attempts` (Supabase) & `login_attempt` (SQLite)
- `username_key TEXT PRIMARY KEY` (normalizado en minúsculas)
- `failed_count INTEGER NOT NULL DEFAULT 0`
- `first_failed_at TEXT/TIMESTAMPTZ`
- `locked_until TEXT/TIMESTAMPTZ`
- `updated_at TEXT/TIMESTAMPTZ NOT NULL`
- Regla: `>= 5` fallos en ventana de 15 minutos activa bloqueo de 15 minutos; login exitoso reinicia contador.

### `private.user_mfa` (Supabase) & `user_mfa` (SQLite)
- `user_id TEXT PRIMARY KEY`
- `office_id TEXT` (en Supabase)
- `totp_secret TEXT NOT NULL` (Base32 160-bit)
- `enabled INTEGER/BOOLEAN NOT NULL DEFAULT 0/FALSE`
- `recovery_codes_json TEXT/JSONB NOT NULL DEFAULT '[]'` (hashes SHA-256 de códigos de respaldo de un solo uso)
- `last_used_step BIGINT` (previene replay del mismo código en la misma ventana de 30s)
- `updated_at TEXT/TIMESTAMPTZ NOT NULL`

## 2. Libro Mayor Encadenado y Partida Doble (PUC)

### `financial_event` (SQLite) & `public.financial_events` (Supabase — aditivo)
- `prev_hash TEXT NOT NULL DEFAULT 'GENESIS'`
- `entry_hash TEXT NOT NULL DEFAULT ''`
- Fórmula canónica: `SHA256(prev_hash | office_id | idempotency_key | event_type | entity_id | amount | cash_delta | digital_delta | portfolio_delta | occurred_at)`

### `ledger_journal_entry` (SQLite) & `public.ledger_journal_entries` (Supabase)
- `id TEXT PRIMARY KEY`
- `office_id TEXT NOT NULL`
- `financial_event_id TEXT NOT NULL UNIQUE`
- `event_type TEXT NOT NULL`
- `route_id TEXT`
- `description TEXT NOT NULL`
- `total_debit TEXT/NUMERIC(14,2) NOT NULL`
- `total_credit TEXT/NUMERIC(14,2) NOT NULL`
- `occurred_at TEXT/TIMESTAMPTZ NOT NULL`
- `created_at TEXT/TIMESTAMPTZ NOT NULL`
- Invariante: `total_debit = total_credit` y `total_debit >= 0`; append-only (prohibido UPDATE/DELETE).

### `ledger_journal_line` (SQLite) & `public.ledger_journal_lines` (Supabase)
- `id TEXT PRIMARY KEY`
- `entry_id TEXT NOT NULL REFERENCES ledger_journal_entry(id)`
- `office_id TEXT NOT NULL`
- `account_code TEXT NOT NULL` (PUC: `110505`, `111005`, `130505`, `134510`, `310505`, `415005`, `415505`, `519505`)
- `account_name TEXT NOT NULL`
- `debit TEXT/NUMERIC(14,2) NOT NULL DEFAULT 0`
- `credit TEXT/NUMERIC(14,2) NOT NULL DEFAULT 0`
- `memo TEXT`

## 3. Seguimiento Dedicado, Cumplimiento Habeas Data y Geolocalización

### `public.payment_promises` & `public.non_payment_visits` (Supabase) + `non_payment_visit` (SQLite)
- Tablas multi-tenant dedicadas sin límite de 500 filas, con RLS por `office_id` y triggers de `sync_version`.

### `customer` / `public.customers` (columnas aditivas)
- `habeas_data_accepted_at TEXT/TIMESTAMPTZ`
- `habeas_data_policy_version TEXT`
- `habeas_data_evidence TEXT`
- `is_anonymized INTEGER/BOOLEAN NOT NULL DEFAULT 0/FALSE`
- `anonymized_at TEXT/TIMESTAMPTZ`

### `loan` / `public.loans` (columnas aditivas)
- `amortization_type TEXT NOT NULL DEFAULT 'FLAT'` (`FLAT` | `FRENCH`)
- `effective_annual_rate TEXT/NUMERIC(8,4)`

### `payment` / `public.payments` (columnas aditivas)
- `geo_lat REAL/DOUBLE PRECISION`
- `geo_lng REAL/DOUBLE PRECISION`
- `geo_accuracy_m REAL/DOUBLE PRECISION`

## 4. Observabilidad Operacional

### `operational_telemetry` (SQLite) & `public.operational_telemetry` (Supabase)
- `id TEXT PRIMARY KEY`
- `office_id TEXT`
- `platform TEXT NOT NULL` (`DESKTOP` | `MOBILE` | `WEB`)
- `app_version TEXT NOT NULL`
- `category TEXT NOT NULL` (`ERROR` | `SYNC` | `PERF` | `SECURITY` | `LEDGER`)
- `event_code TEXT NOT NULL`
- `severity TEXT NOT NULL` (`INFO` | `WARN` | `ERROR` | `CRITICAL`)
- `duration_ms INTEGER`
- `metadata_json TEXT/JSONB NOT NULL DEFAULT '{}'` (estrictamente sin PII)
- `occurred_at TEXT/TIMESTAMPTZ NOT NULL`
- `synced INTEGER DEFAULT 0` (solo SQLite)
