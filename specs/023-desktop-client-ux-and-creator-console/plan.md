# Implementation Plan: Simplificación UX Cliente Desktop y Consola Técnica Exclusiva del Creador

**Branch**: `023-desktop-client-ux-and-creator-console` | **Date**: 2026-12-04 | **Spec**: [spec.md](file:///c:/Users/ASUS/prestamos-app-1/specs/023-desktop-client-ux-and-creator-console/spec.md)

## Summary

Separar la experiencia de Kredia Desktop (JavaFX 21) en dos niveles estrictos sin eliminar ninguna capacidad de seguridad ni resiliencia ya construida:
1. **Modo Cliente Operativo**: Limpiar `TodayCollectionsView` (sin `Sincronizar Móvil`), `ConfigurationView` (sin controles técnicos de backups/3-2-1/cifrado/recuperación/panel comercial/actualizaciones/2FA/EA%/contención, dejando solo negocio + aviso sereno de respaldo automático), `AuditView` (sin botones forenses), `ReportsView` (sin tarjeta KRI, Hash-Chain ni telemetría técnica) y simplificar `SettlementManagementView` (acordeones plegados por defecto para conteo de billetes y descuento a nómina + pestañas compactas para Gastos del Día e Historial).
2. **Consola Técnica Exclusiva del Creador**: Reubicar el 100% de las herramientas técnicas en una nueva pestaña `Soporte Técnico, Respaldos y Seguridad` (`CreatorSupportPane`) dentro de `VendorLicensingDialog` (`Panel Maestro`), estrictamente detrás de PIN Maestro y accesible únicamente en el equipo distribuidor (`isDistributorDeviceConfigured()`) o mediante el atajo oculto `Ctrl+Shift+K` desde cualquier pantalla (login o sesión iniciada).

## Technical Context

**Language/Version**: Java 21 (Desktop native app)  
**Primary Dependencies**: JavaFX 21, Spring Boot 3.4, SQLite (Flyway), existing resilience services (`DatabaseBackupService`, `OfficeRecoveryService`, `IncidentContainmentService`, `SecurityKriService`, `ForensicEvidenceService`, `ImmutableLedgerService`, `DesktopTelemetryService`, `DesktopOtaService`, `DesktopUpdateChecker`)  
**Storage**: SQLite (`%USERPROFILE%\.sistema-cartera\cartera.db`) — **zero schema changes required**  
**Testing**: JUnit 5 + Spring Boot Test + JavaFX toolkit tests via `.\gradlew.bat compileJava test --console=plain --no-daemon`  
**Target Platform**: Windows Desktop native executable (`Kredia` JavaFX 21)  
**Project Type**: Native Desktop Application (`desktop/` module)  
**Constraints**:
- 100% JavaFX 21 native UI (`AGENTS.md` / Constitution Principle I)
- 100% `BigDecimal` monetary arithmetic (`Constitution Principle II`)
- Background auto-backups, inactivity monitor, silent OTA check, cloud sync, and immutable audit trail MUST remain active (`Constitution Principle III & IV`)
- `UiLabels` readability guarantees MUST hold on every modified and newly added UI view (`UiButtonReadabilityTest`)

## Constitution Check

*GATE: Must pass before implementation and re-verified post-design.*

| Principle | Status | Verification |
|---|---|---|
| I. Aplicación Nativa JavaFX 21 | PASS | Todas las vistas nuevas (`CreatorSupportPane`) y modificadas son 100% JavaFX 21 nativo (`TabPane`, `TitledPane`, `ScrollPane`, `VBox`, `FlowPane`). |
| II. Exactitud Financiera (`BigDecimal`) | PASS | `SettlementManagementView` conserva 100% lógica `BigDecimal`; no se alteran pagos, asignaciones ni fórmulas de mora. |
| III. Transaccionalidad, Inmutabilidad y Auditoría | PASS | Cierres inmutables intactos; `CreatorSupportPane` invoca los mismos servicios auditables (`IncidentContainmentService`, `ForensicEvidenceService`, `DatabaseBackupService`, `OfficeRecoveryService`). |
| IV. Seguridad Criptográfica y Control de Acceso | PASS | Acceso a `CreatorSupportPane` exige `VendorLicensingDialog.promptVendorAccess()` (PIN Maestro verificado con `PasswordHasher.verify`). |
| V. Verificación con Gradle y Pruebas Automatizadas | PASS | Se actualizará `UiButtonReadabilityTest` y se agregará `DesktopClientUxSeparationTest` + corrida completa de `.\gradlew.bat compileJava test`. |

## Project Structure

### Documentation (this feature)

```text
specs/023-desktop-client-ux-and-creator-console/
├── spec.md
├── plan.md
├── research.md
├── quickstart.md
├── contracts/
│   └── creator-console-ux-contract.md
├── tasks.md
└── convergence.md
```

### Source Code (affected files)

```text
desktop/src/main/java/com/cartera/ui/
├── CarteraApplication.java                # Wire CreatorSupportServices, Ctrl+Shift+K in main scene, keep Panel Maestro distributor-only
└── views/
    ├── CreatorSupportServices.java        # NEW: Immutable service bundle record for Creator technical tab
    ├── CreatorSupportPane.java            # NEW: Tab 2 UI hosting Backups 3-2-1/Recovery/OTA, 2FA/Inactivity/EA%, Containment, KRI/Hash-Chain/Forensic
    ├── VendorLicensingDialog.java         # Convert to 2-tab TabPane (Oficinas y Licencias + Soporte Técnico, Respaldos y Seguridad)
    ├── LoginView.java                     # Pass CreatorSupportServices into VendorLicensingDialog when opened via Ctrl+Shift+K / 5-click logo
    ├── TodayCollectionsView.java          # Remove legacy "Sincronizar Móvil" button
    ├── ConfigurationView.java             # Remove Backup buttons, 2FA/EA card, Contener button; add calm read-only auto-backup note card
    ├── AuditView.java                     # Remove Forensic Export/Verify buttons from client view
    ├── ReportsView.java                   # Remove KRI card, Forensic quick button, Hash-Chain verify & Telemetry from client BI tab
    └── SettlementManagementView.java      # Collapse denomination calculator & payroll deduction into TitledPanes (default collapsed); group Expenses & History into compact TabPane

desktop/src/test/java/com/cartera/ui/
├── UiButtonReadabilityTest.java           # Include CreatorSupportPane & update ConfigurationView users colAction minWidth check
└── DesktopClientUxSeparationTest.java     # NEW: Automated regression tests verifying client-vs-creator separation & Settlement accordion defaults
```

## Complexity Tracking

No constitution violations; strictly UI modularization and role/persona separation reusing existing verified domain & infrastructure services.
