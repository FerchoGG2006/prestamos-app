# Quickstart & Verification Guide: Spec 023

## Automated Verification

```powershell
Set-Location desktop
.\gradlew.bat compileJava test --console=plain --no-daemon
```

Expected: 100% tests green, including:
- `UiButtonReadabilityTest` (validating button readability across all views including `CreatorSupportPane` and updated `ConfigurationView`)
- `DesktopClientUxSeparationTest` (validating removal of technical controls from client views, presence of all technical tools in `CreatorSupportPane` / `VendorLicensingDialog`, hidden `Ctrl+Shift+K` shortcut in `CarteraApplication`, and collapsed-by-default accordions in `SettlementManagementView`)
- `CyberResilienceTest`, `DatabaseBackupServiceTest`, `DesktopOtaUpdaterTest`, `UnifiedMobileDesktopParityTest` (all backend resilience & parity guarantees untouched)

## Manual Visual Walkthrough (JavaFX Desktop)

1. Open `Supervisión de Cobros`: verify `"Sincronizar Móvil"` is gone; only `Gasto de Ruta` and `Actualizar` remain.
2. Open `Configuración del Sistema`: verify clean business configuration + calm read-only auto-backup/support card; zero technical backup/2FA/EA/commercial/containment buttons.
3. Open `Informes & Auditoría`: verify `Analítica BI y Riesgo` shows PAR, cashflow projection, vintage, and fraud alerts without KRI/Hash-Chain/Telemetry; verify `Auditoría del Sistema` shows clean table + `Ver Detalle` without forensic ZIP buttons.
4. Open `Liquidación y Arqueo`: verify `Conteo de billetes y monedas (opcional)` is collapsed by default, entering a shortage reveals `Descuento a nómina por faltante` collapsed & unchecked by default, and `Gastos Operativos del Día` / `Historial de Cierres` switch cleanly via compact tabs.
5. Open `Panel Maestro` (via top-bar button on Creator PC or `Ctrl+Shift+K` on any PC) + enter PIN Maestro: verify Tab 1 (`Oficinas y Licencias`) and Tab 2 (`Soporte Técnico, Respaldos y Seguridad`) with all technical controls working.
