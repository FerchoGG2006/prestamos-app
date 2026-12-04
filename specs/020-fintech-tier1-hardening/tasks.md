# Tasks: Endurecimiento Fintech Tier-1, Partida Doble, Analítica BI y Cumplimiento

**Input**: Design documents from `/specs/020-fintech-tier1-hardening/`
**Prerequisites**: [plan.md](file:///c:/Users/ASUS/prestamos-app-1/specs/020-fintech-tier1-hardening/plan.md), [spec.md](file:///c:/Users/ASUS/prestamos-app-1/specs/020-fintech-tier1-hardening/spec.md), [data-model.md](file:///c:/Users/ASUS/prestamos-app-1/specs/020-fintech-tier1-hardening/data-model.md)

---

## Phase 1: Foundational Database Migrations (Cloud & Local)

- [X] T001 Create Supabase migration with strict role-based RLS, brute-force `login_attempts`, `user_mfa`, session device metadata & rotation/revocation RPCs, immutable `daily_settlements` trigger, `financial_events` SHA-256 hash-chain, double-entry `ledger_journal_entries`/`ledger_journal_lines`, dedicated `payment_promises`/`non_payment_visits`, Habeas Data/amortization/geo columns, `operational_telemetry`, and `pull_office_delta` RPC in `supabase/migrations/20261130000000_fintech_tier1_hardening.sql`
- [X] T002 [P] Create Desktop Flyway migration adding `prev_hash`/`entry_hash` on `financial_event`, `ledger_journal_entry`/`ledger_journal_line` append-only tables, `login_attempt`, `user_mfa`, `non_payment_visit`, `operational_telemetry`, and Habeas Data/amortization/geo columns in `desktop/src/main/resources/db/migration/V7__fintech_tier1_hardening.sql`

---

## Phase 2: User Story 1 — Seguridad Bancaria, RBAC, 2FA y Criptografía (P1)

- [X] T003 [P] [US1] Implement RFC 6238 TOTP 2FA + recovery codes service in `desktop/src/main/java/com/cartera/infrastructure/security/TotpMfaService.java`
- [X] T004 [P] [US1] Implement persistent brute-force login lockout service in `desktop/src/main/java/com/cartera/infrastructure/security/LoginLockoutService.java` and wire into `desktop/src/main/java/com/cartera/infrastructure/security/AuthService.java`
- [X] T005 [P] [US1] Upgrade credential protection at rest with Windows DPAPI + owner-ACL AES-256-GCM fallback in `desktop/src/main/java/com/cartera/infrastructure/security/RememberedLoginStore.java`
- [X] T006 [P] [US1] Add Ed25519 manifest signature verifier in `desktop/src/main/java/com/cartera/infrastructure/version/OtaSignatureVerifier.java` and integrate into `DesktopUpdateChecker.java`, `DesktopOtaService.java`, and `desktop/build.gradle`
- [X] T007 [P] [US1] Add HMAC-SHA256 anti-replay authentication on LAN sync in `desktop/src/main/java/com/cartera/sync/infrastructure/LanSyncServerService.java`
- [X] T008 [P] [US1] Upgrade mobile password hashing to PBKDF2-HMAC-SHA256 with CSPRNG, remove silent plaintext fallback in `verifyPassword`, and upgrade backups to Encrypt-then-MAC `kredia_backup_enc_v2` (reading v1 retrocompatibly) in `mobile/src/core/utils/security.ts`
- [X] T009 [P] [US1] Create isolated secure vault for mobile session tokens and remembered credentials in `mobile/src/infrastructure/storage/secure-vault.ts` and integrate brute-force lockout + vault in `mobile/src/presentation/views/auth/LoginView.tsx` and `mobile/src/infrastructure/sync/cloud-sync.ts`

---

## Phase 3: User Story 2 — Partida Doble, Hash-Chain, Precisión Monetaria y Delta Sync (P1)

- [X] T010 [P] [US2] Create exact integer-cent `Money` arithmetic module in `mobile/src/core/domain/money.ts` and upgrade `mobile/src/core/domain/calculator.ts` to use exact arithmetic
- [X] T011 [US2] Implement PUC double-entry accounting service in `desktop/src/main/java/com/cartera/ledger/application/DoubleEntryAccountingService.java`
- [X] T012 [US2] Add SHA-256 hash-chain generation, automatic double-entry posting, and `verifyIntegrity` audit check in `desktop/src/main/java/com/cartera/ledger/application/ImmutableLedgerService.java` and `FinancialEventEntity.java`
- [X] T013 [P] [US2] Integrate dedicated `payment_promises`/`non_payment_visits` sync, `pullOfficeDelta`, and session management RPCs in `mobile/src/infrastructure/sync/supabase-client.ts`, `mobile/src/infrastructure/sync/cloud-sync.ts`, and `desktop/src/main/java/com/cartera/infrastructure/licensing/SupabaseRegistryClient.java`

---

## Phase 4: User Story 3 — Matemáticas Financieras Legales, Habeas Data y PUC (P2)

- [X] T014 [P] [US3] Add French amortization schedule, Effective Annual Rate (EA%) solver, and configurable SFC usury compliance check in `desktop/src/main/java/com/cartera/loans/domain/LoanCalculator.java` and `mobile/src/core/domain/calculator.ts`
- [X] T015 [P] [US3] Create abstract `DelinquencyStrategy` interface with `NONE` (`$0`) default implementation in `desktop/src/main/java/com/cartera/loans/domain/DelinquencyStrategy.java`
- [X] T016 [US3] Implement Habeas Data consent recording, ARCO JSON export, and safe anonymization (blocked on active loans) in `desktop/src/main/java/com/cartera/customers/application/HabeasDataArcoService.java` and update `CustomerEntity.java`, `LoanEntity.java`, `PaymentEntity.java`, and `mobile/src/core/domain/types.ts`
- [X] T017 [US3] Add PUC Libro Diario / Balance de Prueba CSV export in `desktop/src/main/java/com/cartera/reports/application/ExcelReportExporter.java`

---

## Phase 5: User Story 4 — Analítica BI, Scoring Interno y Antifraude Operativo (P2)

- [X] T018 [P] [US4] Implement PAR 1/7/30/90, monthly vintage cohorts, 7/15/30-day cashflow projection, and internal 0–1000 (A–D) credit scoring with recommended limit in `desktop/src/main/java/com/cartera/analytics/application/PortfolioAnalyticsService.java` and mirror internal score helper in `mobile/src/core/domain/calculator.ts`
- [X] T019 [P] [US4] Implement operational anomaly / fraud detector (repeated reversals, off-hours ops, outlier expenses, recurring arqueo discrepancies) in `desktop/src/main/java/com/cartera/analytics/application/FraudDetectionService.java`

---

## Phase 6: User Story 5 — Observabilidad Centralizada, UI Nativa JavaFX y CI/CD (P3)

- [X] T020 [P] [US5] Implement PII-scrubbed Desktop telemetry & health diagnostics service in `desktop/src/main/java/com/cartera/infrastructure/telemetry/DesktopTelemetryService.java` and upgrade `mobile/src/infrastructure/telemetry/perf-monitor.ts` for PII scrubbing + cloud batch flush
- [X] T021 [US5] Integrate native JavaFX "Analítica BI y Riesgo" tab (PAR, cosechas, proyección, integridad del ledger, alertas antifraude, exportación PUC CSV) in `desktop/src/main/java/com/cartera/ui/views/ReportsView.java` and wire Spring services in `desktop/src/main/java/com/cartera/ui/CarteraApplication.java`
- [X] T022 [P] [US5] Integrate Habeas Data / Derechos ARCO & Internal Credit Score tab in `desktop/src/main/java/com/cartera/ui/views/Customer360Dialog.java` and 2FA TOTP + Usury EA cap controls in `desktop/src/main/java/com/cartera/ui/views/ConfigurationView.java`
- [X] T023 [P] [US5] Create automated Desktop + Mobile CI workflow in `.github/workflows/desktop-ci.yml` and harden `.github/workflows/eas-expo.yml` with typecheck, full test gates, and safe production release separation

---

## Phase 7: Automated Tests, Full Verification & Convergence

- [X] T024 [P] Add comprehensive Desktop JUnit 5 test suite in `desktop/src/test/java/com/cartera/fintech/FintechTier1HardeningTest.java`
- [X] T025 [P] Add Mobile security, exact money arithmetic, French amortization/EA, internal scoring, and PII-free telemetry tests in `mobile/src/core/utils/__tests__/fintech-tier1-hardening.test.ts` and register in `mobile/scripts/test-finance.cjs`
- [X] T026 Run full Desktop (`.\gradlew.bat compileJava test`), Mobile (`npm run typecheck` + `npm run test:finance`), verify zero regressions, and write `specs/020-fintech-tier1-hardening/convergence.md`
