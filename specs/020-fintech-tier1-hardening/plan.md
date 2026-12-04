# Implementation Plan: Endurecimiento Fintech Tier-1, Partida Doble, Analítica BI y Cumplimiento

**Branch**: `020-fintech-tier1-hardening` | **Date**: 2026-11-30 | **Spec**: [spec.md](file:///c:/Users/ASUS/prestamos-app-1/specs/020-fintech-tier1-hardening/spec.md)

## Summary

Elevar Kredia (Desktop JavaFX + Mobile Expo/TS + Supabase PostgreSQL) al estándar interno de seguridad bancaria, integridad contable, matemáticas financieras legales, cumplimiento Habeas Data, analítica ejecutiva BI, antifraude operativo, observabilidad y CI/CD, manteniendo 100% retrocompatibilidad con oficinas activas y excluyendo explícitamente rieles bancarios externos ("Fintech conectada") y portal de acceso para deudores.

## Technical Context

- **Desktop**: Java 21 LTS, JavaFX 21.0.6 (nativo sin WebView/HTML), Spring Boot 3.4.13 (sin web starter), SQLite + Hibernate + Flyway (`V7__fintech_tier1_hardening.sql`), Gradle 8.10+, JUnit 5.
- **Mobile**: TypeScript 6, React Native 0.86 / Expo 57 (`mobile/src/`), tests financieros y de seguridad en Node (`npm run typecheck`, `npm run test:finance`).
- **Cloud / DB**: PostgreSQL en Supabase con migración idempotente `supabase/migrations/20261130000000_fintech_tier1_hardening.sql`.
- **CI/CD**: GitHub Actions (`.github/workflows/desktop-ci.yml`, `.github/workflows/eas-expo.yml`).
- **Restricciones**: Cero dependencias de pago externas; 100% operativo offline en Desktop; `BigDecimal` obligatorio en Java y aritmética exacta en centavos enteros en TS.

## Constitution Check

| Principio | Cumplimiento |
|---|---|
| I. UI Nativa JavaFX 21 (sin WebView/HTML/React en Desktop) | **PASS** — Todas las nuevas vistas/pestañas de Desktop (BI, Integridad del Ledger, Antifraude, 2FA, Habeas Data ARCO, Salud) son controles nativos JavaFX. |
| II. Exactitud Financiera (`BigDecimal`, separación `Payment`/`PaymentAllocation`, no inventar mora) | **PASS** — `BigDecimal` en todo Java; aritmética entera exacta en Móvil; mora encapsulada en `DelinquencyStrategy` con modo `NONE` (`$0`) por defecto. |
| III. Transaccionalidad, Inmutabilidad, Auditoría, Flyway | **PASS** — Migración `V7`, triggers append-only en `financial_event`, `ledger_journal_entry`, `ledger_journal_line` y `daily_settlements`, hash-chain SHA-256 y cuadre Débito=Crédito. |
| IV. Seguridad Criptográfica y LAN Protegida | **PASS** — RBAC real en RLS, lockout fuerza bruta, 2FA TOTP, PBKDF2 unificado en móvil, cifrado autenticado Encrypt-then-MAC en backups, DPAPI en Windows, HMAC anti-replay en LAN y Ed25519 en OTA. |
| V. Verificación con Gradle y Pruebas Automatizadas | **PASS** — Pruebas unitarias e integración nuevas + suite completa Desktop (`gradlew test`) y Mobile (`typecheck` + `test:finance`) + CI automatizado. |

## Project Structure (Archivos Nuevos y Modificados)

### Cloud (`supabase/migrations/`)
- `supabase/migrations/20261130000000_fintech_tier1_hardening.sql` — RBAC en RLS, `login_attempts`, `user_mfa`, sesiones con dispositivo/rotación/revocación, inmutabilidad en `daily_settlements`, hash-chain en `financial_events`, tablas de partida doble (`ledger_journal_entries`, `ledger_journal_lines`), tablas dedicadas (`payment_promises`, `non_payment_visits`), `operational_telemetry`, columnas Habeas Data/amortización/geo y RPC `pull_office_delta`.

### Desktop (`desktop/src/main/...`)
- `resources/db/migration/V7__fintech_tier1_hardening.sql` — Esquema aditivo local en SQLite.
- `java/com/cartera/infrastructure/security/`:
  - `TotpMfaService.java` (RFC 6238 TOTP + códigos de recuperación)
  - `LoginLockoutService.java` (protección contra fuerza bruta)
  - `AuthService.java` (integración lockout + 2FA opcional)
  - `RememberedLoginStore.java` (Windows DPAPI + AES-256-GCM fallback con permisos ACL)
- `java/com/cartera/infrastructure/version/`:
  - `OtaSignatureVerifier.java` (verificación Ed25519 Java 21)
  - `DesktopUpdateChecker.java` & `DesktopOtaService.java` (soporte de firma Ed25519 en manifiesto OTA)
- `java/com/cartera/sync/infrastructure/LanSyncServerService.java` — Validación HMAC-SHA256 anti-replay con timestamp.
- `java/com/cartera/ledger/application/`:
  - `ImmutableLedgerService.java` (hash-chain SHA-256 + verificación de integridad + emisión automática de partida doble)
  - `DoubleEntryAccountingService.java` (Plan Único de Cuentas PUC + invariante Débito = Crédito + Balance de Prueba)
- `java/com/cartera/loans/domain/`:
  - `LoanCalculator.java` (amortización francesa sobre saldos + cálculo EA% + alerta tope usura SFC)
  - `DelinquencyStrategy.java` (patrón estrategia abstracto con implementación por defecto `NONE` = `$0`)
- `java/com/cartera/customers/application/HabeasDataArcoService.java` — Consentimiento Ley 1581, exportación ARCO JSON y anonimización segura.
- `java/com/cartera/analytics/application/`:
  - `PortfolioAnalyticsService.java` (PAR 1/7/30/90, cosechas mensuales, proyección de caja 7/15/30d, scoring crediticio interno 0–1000 bandas A–D)
  - `FraudDetectionService.java` (detector de anomalías operativas)
- `java/com/cartera/infrastructure/telemetry/DesktopTelemetryService.java` — Telemetría estructurada sin PII y diagnóstico de salud.
- `java/com/cartera/reports/application/ExcelReportExporter.java` — Hoja 6 Libro Diario PUC + exportación CSV PUC compatible con Siigo/Alegra.
- `java/com/cartera/ui/views/`:
  - `ReportsView.java` (nueva pestaña nativa "Analítica BI & Riesgo", botón de verificación de integridad del ledger y exportación PUC CSV)
  - `AuditView.java` (panel de integridad del ledger + alertas antifraude + salud de telemetría)
  - `Customer360Dialog.java` (sección Habeas Data / Derechos ARCO + Scoring crediticio interno)
  - `ConfigurationView.java` (tope de usura EA, modalidad de amortización por defecto y gestión de 2FA TOTP para Admin)

### Mobile (`mobile/src/...`)
- `core/domain/money.ts` — Aritmética monetaria exacta en centavos enteros (`HALF_UP`).
- `core/domain/calculator.ts` — Uso de aritmética exacta + amortización francesa + EA% / alerta usura + scoring interno.
- `core/domain/types.ts` — Campos Habeas Data, amortización/EA y geolocalización opcional en pagos.
- `core/utils/security.ts` — `hashPassword` unificado a PBKDF2-HMAC-SHA256 con CSPRNG, eliminación de texto plano silencioso en `verifyPassword`, cifrado autenticado `kredia_backup_enc_v2` (PBKDF2 + CTR + HMAC-SHA256 Encrypt-then-MAC) con lectura retrocompatible de `v1`.
- `infrastructure/storage/secure-vault.ts` — Almacén aislado para tokens de sesión y credenciales recordadas.
- `infrastructure/storage/local-store.ts` — Lockout por fuerza bruta, uso de `secureVault`, consentimiento Habeas Data.
- `infrastructure/sync/supabase-client.ts` & `cloud-sync.ts` — Tablas dedicadas `payment_promises`/`non_payment_visits`, `pullOfficeDelta`, envío de telemetría sin PII.
- `infrastructure/telemetry/perf-monitor.ts` — Sanitización anti-PII, cola de errores/spans y despacho en lote.

### CI/CD (`.github/workflows/`)
- `.github/workflows/desktop-ci.yml` — Pipeline CI completo para Desktop (`gradlew test`), migraciones SQL y Mobile (`typecheck` + `test:finance`).
- `.github/workflows/eas-expo.yml` — Endurecido con `typecheck` + tests completos y separación de despliegues `preview` vs `production`.

## Complexity Tracking

- Todos los módulos nuevos se implementan como servicios Spring/TypeScript desacoplados y testeables unitariamente, sin introducir librerías de terceros innecesarias ni romper constructores existentes (se conservan sobrecargas retrocompatibles).
