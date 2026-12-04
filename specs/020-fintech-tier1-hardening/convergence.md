# Convergence Audit: 020-fintech-tier1-hardening

- **Date**: 2026-11-30
- **Status**: **Converged**
- **Exclusiones respetadas**: Sin rieles bancarios externos ("Fintech conectada") y sin portal/acceso para clientes deudores.

## Verification Matrix

| Requirement | Implementation | Verification Evidence | Status |
|---|---|---|---|
| FR-001 (RBAC en servidor + liquidaciones inmutables) | `supabase/migrations/20261130000000_fintech_tier1_hardening.sql` (`private.is_office_admin()`, políticas por rol en `offices`, `users`, `routes`, `trg_daily_settlements_immutable`, `upsert_route_opening_base`) | Validación de higiene SQL sin `USING (true)` + migración idempotente lista | Pass |
| FR-002 (Protección contra fuerza bruta) | `LoginLockoutService.java`, `AuthService.java`, `mobileLoginLockout` en `security.ts`, `LoginView.tsx`, `private.login_attempts` en Supabase | `FintechTier1HardeningTest::bruteForceLockoutBlocksAfterFiveFailedAttempts`, `fintech-tier1-hardening.test.ts` | Pass |
| FR-003 (Sesiones con dispositivo, rotación y revocación) | `private.office_sessions`, `refresh_kredia_session(p_rotate)`, `list_kredia_sessions`, `revoke_kredia_session`, `revoke_user_sessions`, `SupabaseRegistryClient.java`, `supabase-client.ts` | Compilación limpia Desktop + `tsc --noEmit` Móvil + RPCs idempotentes | Pass |
| FR-004 (2FA TOTP RFC 6238 opcional) | `TotpMfaService.java`, `AuthService.java`, `ConfigurationView.java`, `V7__fintech_tier1_hardening.sql` | `FintechTier1HardeningTest::totp2faEnrollmentVerificationAntiReplayAndRecoveryCodes` | Pass |
| FR-005 (Criptografía unificada PBKDF2 + Encrypt-then-MAC v2 en Móvil) | `mobile/src/core/utils/security.ts` | `fintech-tier1-hardening.test.ts` (PBKDF2 32hex$64hex, rechazo texto plano, detección alteración 1 byte) | Pass |
| FR-006 (DPAPI/ACL Desktop, SecureVault Móvil, HMAC LAN, Ed25519 OTA) | `RememberedLoginStore.java`, `secure-vault.ts`, `LanSyncServerService.java`, `OtaSignatureVerifier.java`, `DesktopOtaService.java`, `desktop/build.gradle` | `FintechTier1HardeningTest` (DPAPI/cifrado sin texto plano, Ed25519 rechazo alteración, HMAC LAN) + `fintech-tier1-hardening.test.ts` | Pass |
| FR-007 (Aritmética monetaria exacta en Móvil) | `mobile/src/core/domain/money.ts`, `calculator.ts` | `fintech-tier1-hardening.test.ts` + 127 escenarios `renewal-matrix.test.ts` (1632 aserciones) | Pass |
| FR-008 (Hash-Chain SHA-256 + Partida Doble PUC + Detección alteraciones) | `ImmutableLedgerService.java`, `DoubleEntryAccountingService.java`, `FinancialEventEntity.java`, `V7`, migración Supabase 020 | `FintechTier1HardeningTest::doubleEntryLedgerHashChainVerifiesAndDetectsTampering` | Pass |
| FR-009 (Tablas dedicadas seguimiento + Delta Sync incremental) | `payment_promises`, `non_payment_visits`, `pull_office_delta`, `supabase-client.ts`, `SupabaseRegistryClient.java` | Migración SQL + clientes sincronización compilados y verificados | Pass |
| FR-010 (Amortización Francesa + EA% + Alerta Usura SFC) | `LoanCalculator.java`, `calculator.ts`, `ConfigurationView.java` | `FintechTier1HardeningTest::frenchAmortizationEffectiveAnnualRateUsuryAndNoOpDelinquency`, `fintech-tier1-hardening.test.ts` | Pass |
| FR-011 (Estrategia de Mora desactivada por defecto `NONE` = `$0`) | `DelinquencyStrategy.java` | `FintechTier1HardeningTest::frenchAmortizationEffectiveAnnualRateUsuryAndNoOpDelinquency` | Pass |
| FR-012 (Habeas Data Ley 1581 + Derechos ARCO) | `HabeasDataArcoService.java`, `CustomerEntity.java`, `Customer360Dialog.java`, `types.ts` | `FintechTier1HardeningTest::habeasDataConsentArcoExportAndAnonymizationRules` | Pass |
| FR-013 (Exportación Contable Libro Diario / Balance PUC) | `ExcelReportExporter.java`, `ReportsView.java` | `FintechTier1HardeningTest::doubleEntryLedgerHashChainVerifiesAndDetectsTampering` | Pass |
| FR-014 (Analítica BI PAR 1/7/30/90, Cosechas, Flujo 7/15/30d, Scoring 0–1000) | `PortfolioAnalyticsService.java`, `calculator.ts`, `ReportsView.java`, `Customer360Dialog.java` | `FintechTier1HardeningTest::biAnalyticsParVintagesCashflowScoringAndFraudDetection`, `fintech-tier1-hardening.test.ts` | Pass |
| FR-015 (Antifraude Operativo + Geolocalización opcional en pagos) | `FraudDetectionService.java`, `PaymentEntity.java`, `types.ts`, `ReportsView.java` | `FintechTier1HardeningTest::biAnalyticsParVintagesCashflowScoringAndFraudDetection` | Pass |
| FR-016 (Telemetría sin PII + CI/CD completo) | `DesktopTelemetryService.java`, `perf-monitor.ts`, `.github/workflows/desktop-ci.yml`, `.github/workflows/eas-expo.yml` | `FintechTier1HardeningTest::telemetryScrubsAllPiiBeforePersistence`, `fintech-tier1-hardening.test.ts` | Pass |
| Regresión Global (Desktop + Móvil) | Suite completa Gradle + `tsc --noEmit` + `npm run test:finance` | `FINAL_VERIFICATION mobile_tsc=0 mobile_finance=0 desktop=0` (`BUILD SUCCESSFUL`) | Pass |
