---

description: "Actionable, dependency-ordered tasks for 021-cyber-resilience-and-repo-readiness"
---

# Tasks: Resiliencia Cibernética, Evidencia Forense, Continuidad 3-2-1 y Preparación del Repositorio GitHub

**Input**: Design documents from `/specs/021-cyber-resilience-and-repo-readiness/`
**Prerequisites**: `plan.md`, `spec.md`, `research.md`, `data-model.md`, `contracts/cyber-resilience-contracts.md`, `quickstart.md`

## Phase 1: Setup & Foundational Infrastructure

**Purpose**: Preparar las piezas compartidas de configuración, métricas de bloqueo y utilidades criptográficas base requeridas por las historias de usuario.

- [X] T001 [P] Add active lockout counting helper `countActiveLockouts()` in `desktop/src/main/java/com/cartera/infrastructure/security/LoginLockoutService.java`
- [X] T002 [P] Implement `InactivityPolicy` with `DEFAULT_TIMEOUT_MINUTES = 15`, range `0..480`, setting key `security.inactivity_timeout_minutes` and `isTimedOut(Instant, Instant, int)` in `desktop/src/main/java/com/cartera/infrastructure/security/InactivityPolicy.java`

---

## Phase 2: User Story 1 - Respaldos 3-2-1 Cifrados y Simulacro de Restauración (Priority: P1) 🎯 MVP

**Goal**: Proteger respaldos exportados con cifrado autenticado `AES-256-GCM` + `PBKDF2-HMAC-SHA256`, replicar copias automáticas a un destino secundario 3-2-1 sin bloquear cierres financieros y habilitar simulacros verificables de restauración sin alterar la BD activa.

**Independent Test**: Exportar un paquete `.kredia-backup`, verificar rechazo determinista ante clave errónea o alteración de 1 byte, probar réplica 3-2-1 en carpeta disponible y desconectada, y ejecutar `runRecoveryDrill()` validando conteos y auditoría sin modificar la oficina activa.

- [X] T003 [P] [US1] Implement `BackupEncryptionUtil` (`KRDB1` header, PBKDF2 210,000 iterations, 16-byte salt, 12-byte GCM IV, AES-256-GCM with header AAD, passphrase length >= 8, atomic write and temp cleanup) in `desktop/src/main/java/com/cartera/infrastructure/backup/BackupEncryptionUtil.java`
- [X] T004 [US1] Extend `DatabaseBackupService` with `backup.secondary_dir` configuration (rejecting active DB dir or primary `backups/` dir), best-effort 3-2-1 replication with 30-file retention, persisted `backup.secondary_last_ok_at` / `backup.secondary_last_error` / `backup.last_drill_at`, and `getContinuityStatus()` in `desktop/src/main/java/com/cartera/infrastructure/backup/DatabaseBackupService.java`
- [X] T005 [US1] Extend `OfficeRecoveryService` with `exportEncryptedOffice(Path, char[])`, encrypted-aware `recover(Path, Path, String, char[])` (preserving 3-arg legacy overload), and read-only `runRecoveryDrill(Path, char[])` recording `SIMULACRO_RECUPERACION` and drill metadata in `desktop/src/main/java/com/cartera/infrastructure/backup/OfficeRecoveryService.java`
- [X] T006 [US1] Update `RecoveryDialog` with encrypted export (`.kredia-backup` passphrase prompt), recovery drill verification button, and encrypted backup support in restore flow in `desktop/src/main/java/com/cartera/ui/views/RecoveryDialog.java`
- [X] T007 [US1] Update `ConfigurationView` backup card with secondary 3-2-1 folder selector, continuity status badge (days since external backup / warning when unavailable), and quick drill shortcut in `desktop/src/main/java/com/cartera/ui/views/ConfigurationView.java`

---

## Phase 3: User Story 2 - Exportación de Paquete de Evidencia Forense Verificable (Priority: P1)

**Goal**: Generar y verificar paquetes de evidencia forense `.zip` con cadena de custodia `SHA-256` que consoliden auditoría, dictamen del libro mayor, alertas antifraude y KRI de seguridad.

**Independent Test**: Generar un paquete forense para un rango de fechas, verificar `verifyEvidenceBundle()` = válido al 100%, alterar un byte de un archivo interno y comprobar que la verificación detecta la discrepancia.

- [X] T008 [P] [US2] Implement `SecurityKriService` evaluating local/external 3-2-1 backup freshness, recovery drill status, ledger integrity, admin 2FA coverage, active brute-force lockouts, high-severity fraud alerts, inactivity timeout, `RiskLevel` (`BAJO`/`MEDIO`/`ALTO`/`CRITICO`), and PII-free Spanish recommendations in `desktop/src/main/java/com/cartera/analytics/application/SecurityKriService.java`
- [X] T009 [US2] Implement `ForensicEvidenceService` generating `.zip` evidence bundle (`metadata.json`, `audit-log.csv`, `ledger-integrity.json`, `fraud-alerts.json`, `security-kri.json`, `manifest-sha256.json`), enforcing `FinancialAccess.manager()` and mandatory reason, auditing `EXPORTAR_EVIDENCIA_FORENSE`, and exposing `verifyEvidenceBundle(Path)` in `desktop/src/main/java/com/cartera/infrastructure/security/ForensicEvidenceService.java`
- [X] T010 [US2] Update `AuditView` to expose "Exportar Evidencia Forense (.zip)" and "Verificar Paquete Forense" actions with date range and mandatory reason dialog in `desktop/src/main/java/com/cartera/ui/views/AuditView.java`

---

## Phase 4: User Story 3 - Contención Rápida de Incidentes y Bloqueo por Inactividad (Priority: P2)

**Goal**: Permitir contener una cuenta/dispositivo comprometido en una sola acción administrativa (local + LAN + nube) y cerrar sesión automáticamente en escritorio tras un período configurable de inactividad.

**Independent Test**: Contener un usuario cobrador verificando desactivación, rotación opcional de contraseña, revocación LAN y auditoría `CONTENCION_INCIDENTE`; verificar bloqueo contra desactivación propia o del último `ADMIN`; verificar evaluación determinista del cierre por inactividad.

- [X] T011 [P] [US3] Implement `IncidentContainmentService` enforcing `FinancialAccess.manager()`, mandatory reason, anti-self-lockout and last-admin guard, optional password rotation (`>= 6` chars via `PasswordHasher` + lockout reset), LAN pairing revocation, offline-safe cloud session revocation via `SupabaseRegistryClient`, and `CONTENCION_INCIDENTE` audit/telemetry in `desktop/src/main/java/com/cartera/infrastructure/security/IncidentContainmentService.java`
- [X] T012 [US3] Update `ConfigurationView` to add "Contener" action button in users table with Quick Containment modal and configurable inactivity timeout input (`0..480` min) inside `buildFintechSecurityAndLegalCard()` in `desktop/src/main/java/com/cartera/ui/views/ConfigurationView.java`
- [X] T013 [US3] Wire `SecurityKriService`, `ForensicEvidenceService`, `IncidentContainmentService`, and Scene-level mouse/keyboard inactivity auto-logout monitor (auditing `AUTO_LOGOUT_INACTIVIDAD`) in `desktop/src/main/java/com/cartera/ui/CarteraApplication.java`

---

## Phase 5: User Story 4 - Tablero de KRI de Seguridad y Vigilancia de Vulnerabilidades en CI (Priority: P2)

**Goal**: Mostrar la postura de ciberseguridad (KRI) en el panel operativo de escritorio y añadir escaneo automatizado de vulnerabilidades y Dependabot al pipeline de GitHub.

**Independent Test**: Validar cálculo de los 4 niveles de riesgo KRI sin PII, confirmar visualización en `ReportsView` y validar sintaxis y jobs de seguridad en `.github/workflows/desktop-ci.yml` y `.github/dependabot.yml`.

- [X] T014 [US4] Update `ReportsView` (`buildBiRiskPanel`) to display the Cybersecurity KRI Posture card (risk badge, backup 3-2-1, 2FA coverage, lockouts, fraud count, prioritized recommendations, and forensic export shortcut) and inject `ForensicEvidenceService` into `AuditView` in `desktop/src/main/java/com/cartera/ui/views/ReportsView.java`
- [X] T015 [P] [US4] Add automated dependency/secrets vulnerability scanning job (`security-audit` with Trivy + `npm audit`) in `.github/workflows/desktop-ci.yml`
- [X] T016 [P] [US4] Create automated security dependency updates configuration for Gradle (`/desktop`), npm (`/mobile`), and GitHub Actions in `.github/dependabot.yml`

---

## Phase 6: User Story 5 - Documentación Operativa y Preparación Profesional del Repositorio GitHub (Priority: P3)

**Goal**: Entregar la documentación operativa de ciberseguridad para Colombia y dejar el repositorio listo para publicación profesional en GitHub sin enlaces rotos ni artefactos temporales sucios.

**Independent Test**: Comprobar existencia, calidad operativa y 0 rutas `file:///` absolutas en `README.md`, `SECURITY.md`, `CONTRIBUTING.md`, `docs/*` y `.github/*`.

- [X] T017 [P] [US5] Create incident response playbook for Colombian credit offices (lost phone, ransomware, unauthorized access, Ley 1581/SIC & Ley 1273/CAI Virtual routes, post-incident lessons) in `docs/PLAYBOOK_RESPUESTA_INCIDENTES.md`
- [X] T018 [P] [US5] Create critical digital assets inventory, 3x3 risk matrix, control mapping and KRI thresholds aligned with AF8 UT1-UT5 in `docs/MATRIZ_ACTIVOS_Y_RIESGOS.md`
- [X] T019 [P] [US5] Create practical 3-2-1 backup, encrypted container and monthly recovery drill guide in `docs/GUIA_CONTINUIDAD_Y_RESPALDOS_321.md`
- [X] T020 [P] [US5] Create vulnerability disclosure and cryptographic posture policy in `SECURITY.md`
- [X] T021 [P] [US5] Create contributor guide documenting Spec Kit SDD workflow, JavaFX/BigDecimal rules, and local test commands in `CONTRIBUTING.md`
- [X] T022 [P] [US5] Create GitHub governance templates (`PULL_REQUEST_TEMPLATE.md`, `ISSUE_TEMPLATE/bug_report.yml`, `ISSUE_TEMPLATE/feature_request.yml`, `ISSUE_TEMPLATE/config.yml`) in `.github/`
- [X] T023 [P] [US5] Overhaul `README.md` with accurate architecture, badges, security/fintech capabilities, build/test commands, and verified relative links to `docs/` and `SECURITY.md` in `README.md`
- [X] T024 [P] [US5] Harden `.gitignore` to exclude temporary Supabase metadata (`supabase/.temp/`), encrypted backup artifacts (`*.kredia-backup`, `*.partial`), and local diagnostic dumps in `.gitignore`

---

## Phase 7: Verification, Tests & Spec Kit Convergence

**Purpose**: Verificar todos los requisitos con pruebas automatizadas, cero regresiones en escritorio y móvil, y auditoría de convergencia.

- [X] T025 Write comprehensive JUnit 5 test suite covering encrypted backups & tampering detection, 3-2-1 replication (available & disconnected), recovery drills, forensic evidence export & tamper detection, quick containment & last-admin guard, inactivity policy, and all 4 KRI risk levels without PII in `desktop/src/test/java/com/cartera/fintech/CyberResilienceTest.java`
- [X] T026 Run full Desktop Gradle build & test suite (`.\gradlew.bat compileJava test --console=plain --no-daemon`) and Mobile typecheck + finance tests (`npm run typecheck`, `npm run test:finance`)
- [X] T027 Audit documentation links and GitHub YAML hygiene, then execute `/speckit-converge` audit and record `specs/021-cyber-resilience-and-repo-readiness/convergence.md`

---

## Dependencies & Execution Order

- **Phase 1 (T001–T002)** → Prerequisite for US3 & US4.
- **Phase 2 (US1: T003–T007)** → Core P1 MVP: `T003` enables `T005`; `T004` and `T005` enable `T006` and `T007`.
- **Phase 3 (US2: T008–T010)** → `T008` (`SecurityKriService`, uses `T001`, `T002`, `T004`) enables `T009` (`ForensicEvidenceService`), which enables `T010` (`AuditView`).
- **Phase 4 (US3: T011–T013)** → `T011` (`IncidentContainmentService`) + `T002` enable `T012` (`ConfigurationView`) and `T013` (`CarteraApplication`).
- **Phase 5 (US4: T014–T016)** → `T014` integrates `T008` and `T009` into `ReportsView`; `T015` and `T016` run in parallel.
- **Phase 6 (US5: T017–T024)** → All documentation and GitHub repository files can be authored in parallel.
- **Phase 7 (T025–T027)** → Final verification across Desktop, Mobile, docs, and Spec Kit convergence.
