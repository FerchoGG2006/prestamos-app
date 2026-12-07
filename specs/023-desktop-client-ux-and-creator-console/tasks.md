# Tasks: Simplificación UX Cliente Desktop y Consola Técnica Exclusiva del Creador

**Input**: Design documents from `/specs/023-desktop-client-ux-and-creator-console/`  
**Prerequisites**: `plan.md`, `spec.md`, `research.md`, `contracts/creator-console-ux-contract.md`, `quickstart.md`

## Phase 1: Foundational Shared Contract

- [X] T001 Create immutable `CreatorSupportServices` record in `desktop/src/main/java/com/cartera/ui/views/CreatorSupportServices.java` bundling backup, recovery, OTA, auth/2FA, settings, users, containment, KRI, forensic, ledger, telemetry services, and refresh callbacks.

---

## Phase 2: User Story 1 — Modo Cliente Limpio sin Controles Técnicos ni Sync Legacy (P1)

**Goal**: Eliminar botones obsoletos y tarjetas técnicas de todas las vistas visibles por clientes (Admin/Supervisor/Cobrador).

- [X] T002 [P] [US1] Remove legacy `"Sincronizar Móvil"` button (`btnSyncMobile` and `openSyncMobileDialog()`) from `desktop/src/main/java/com/cartera/ui/views/TodayCollectionsView.java`.
- [X] T003 [P] [US1] Simplify `desktop/src/main/java/com/cartera/ui/views/ConfigurationView.java`: remove Backup action card buttons (`Respaldo Instantáneo`, `Destino 3-2-1`, `Respaldo Cifrado / Simulacro / Recuperar`, `Exportar Copia`, `Abrir Carpeta`, `Panel Comercial`, `Buscar actualizaciones`), remove `Seguridad Avanzada (2FA TOTP) y Tope Legal EA (SFC)` card, remove `Contener` button from users table (adjust `colAction.setMinWidth(165)`), and add calm read-only automatic backup & vendor support info card.
- [X] T004 [P] [US1] Remove `"Exportar Evidencia Forense (.zip)"` and `"Verificar Paquete Forense"` controls from `desktop/src/main/java/com/cartera/ui/views/AuditView.java`, preserving search, event table, and `"Ver Detalle"`.
- [X] T005 [P] [US1] Clean `Analítica BI y Riesgo` in `desktop/src/main/java/com/cartera/ui/views/ReportsView.java`: remove `kriCard`, `btnExportForensicQuick`, `btnVerifyLedger`, `lblLedgerIntegrity`, and `lblTelemetrySummary`, keeping `PAR 1/7/30/90`, `Proyección de Flujo de Caja`, `Cosechas Mensuales Vintage`, and `Detector de Anomalías Operativas`.

---

## Phase 3: User Story 2 — Consola Técnica Exclusiva del Creador en Panel Maestro (P1)

**Goal**: Concentrar 100% de las herramientas de respaldo, cifrado, recuperación, OTA, 2FA/inactividad/EA%, contención de incidentes, KRI, Hash-Chain, telemetría y evidencia forense dentro de la nueva pestaña `Soporte Técnico, Respaldos y Seguridad` de `VendorLicensingDialog` (protegida por PIN Maestro y accesible vía botón `Panel Maestro` en PC distribuidor o atajo secreto `Ctrl+Shift+K` desde cualquier pantalla).

- [X] T006 [US2] Implement `desktop/src/main/java/com/cartera/ui/views/CreatorSupportPane.java` (native JavaFX 21 `ScrollPane` protected with `UiLabels`) hosting all 4 technical cards: Backups 3-2-1/Recovery/OTA, Advanced Security 2FA/Inactivity/EA%, User Incident Containment, and KRI/Hash-Chain/Telemetry/Forensic Evidence.
- [X] T007 [US2] Upgrade `desktop/src/main/java/com/cartera/ui/views/VendorLicensingDialog.java` to a 2-tab `TabPane` (`Oficinas y Licencias` + `Soporte Técnico, Respaldos y Seguridad` when `CreatorSupportServices` is supplied), preserving PIN Maestro gate and existing constructors.
- [X] T008 [US2] Wire `CreatorSupportServices` in `desktop/src/main/java/com/cartera/ui/CarteraApplication.java` and `desktop/src/main/java/com/cartera/ui/views/LoginView.java`, and install hidden `Ctrl+Shift+K` shortcut on the authenticated main scene in `CarteraApplication` (guarded against double-trigger while `loginView` is visible).

---

## Phase 4: User Story 3 — Liquidación y Arqueo Simplificado con Acordeones Plegados (P2)

**Goal**: Reducir densidad visual de `SettlementManagementView` plegando por defecto conteo de billetes y descuento a nómina, y compactando Gastos del Día e Historial en un `TabPane`.

- [X] T009 [US3] Refactor `desktop/src/main/java/com/cartera/ui/views/SettlementManagementView.java` to wrap `denominationPanel` and `payrollBox` in `TitledPane` accordions collapsed by default (`setExpanded(false)`), ensure payroll deduction is never auto-applied unless explicitly checked, and combine `Gastos Operativos del Día` and `Historial de Liquidaciones Cerradas` into a compact `TabPane` with dynamic counts.

---

## Phase 5: Verification, Tests & Convergence

- [X] T010 Update `desktop/src/test/java/com/cartera/ui/UiButtonReadabilityTest.java` to protect `views/CreatorSupportPane.java` and match updated `ConfigurationView` users action column width (`165`).
- [X] T011 Add `desktop/src/test/java/com/cartera/ui/DesktopClientUxSeparationTest.java` verifying all client-vs-creator UI boundaries (FR-001 to FR-009), hidden `Ctrl+Shift+K` wiring, and `SettlementManagementView` accordion defaults.
- [X] T012 Run full Desktop verification `.\gradlew.bat compileJava test --console=plain --no-daemon`, confirm 100% pass, and write `specs/023-desktop-client-ux-and-creator-console/convergence.md` (`/speckit-converge`).
