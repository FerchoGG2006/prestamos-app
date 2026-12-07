# UI Separation & Creator Console Contract (Spec 023)

## 1. Client-Visible Views Boundary Matrix

| View | Must Remain Visible to Client (Admin/Supervisor) | Must NEVER Appear in Client View |
|---|---|---|
| `TodayCollectionsView` | `Gasto de Ruta`, `Actualizar`, KPI strip, filter pills, route table, payment/promise/WhatsApp actions | `"Sincronizar Móvil"` button (`btnSyncMobile`) |
| `ConfigurationView` | `1. Sede y Datos`, `2. Políticas de Crédito`, `3. Permisos Operativos de Ruta`, calm read-only auto-backup/support card, `Capital Operativo`, `4. Rutas`, `5. Cobradores y Credenciales` (`Editar`, `Activar`/`Desactivar`) | `Respaldo Instantáneo`, `Destino 3-2-1`, `Respaldo Cifrado / Simulacro / Recuperar`, `Exportar Copia`, `Abrir Carpeta`, `Panel Comercial`, `Buscar actualizaciones`, `Seguridad Avanzada (2FA TOTP) y Tope Legal EA (SFC)`, button `Contener` |
| `AuditView` | Search box, `Ver Detalle`, audit table, double-click detail modal | `Exportar Evidencia Forense (.zip)`, `Verificar Paquete Forense` |
| `ReportsView` | `Métricas y Rentabilidad` (Excel `.xlsx`, PUC `.csv`), `Analítica BI y Riesgo` (`PAR 1/7/30/90`, `Proyección de Flujo de Caja`, `Cosechas Mensuales Vintage`, `Detector de Anomalías Operativas`), `Auditoría del Sistema` | `Postura de Ciberseguridad y Continuidad (KRI)`, `Exportar Evidencia Forense`, `Verificar Integridad Hash-Chain y Partida Doble`, `Telemetría operativa` |
| `SettlementManagementView` | Header (`Fecha`, `Cobrador`, `+ Registrar Gasto`, `Recalcular`), daily cashflow metrics, `Cuadre y Cierre de Jornada` (delivered, difference, observations, cash disposition, WhatsApp/Close), collapsed `TitledPane` for denomination counter, collapsed `TitledPane` for payroll deduction (on shortage only), compact `TabPane` for `Gastos Operativos del Día` and `Historial de Liquidaciones Cerradas` | Always-expanded denomination grid or auto-checked hidden payroll deduction |

## 2. Creator Console (`VendorLicensingDialog` / `Panel Maestro`)

- **Gate 1 (Button Visibility)**: Top-bar button `"Panel Maestro"` visible iff `officeLicensingService.isDistributorDeviceConfigured() == true`.
- **Gate 2 (Remote Support Shortcut)**: Hidden `Ctrl+Shift+K` works both on `LoginView` and inside the authenticated main window (`CarteraApplication`).
- **Gate 3 (Authentication)**: `VendorLicensingDialog.promptVendorAccess()` enforces PIN Maestro before showing the modal stage.
- **Tab 1**: `Oficinas y Licencias` (existing commercial registry & office switcher).
- **Tab 2**: `Soporte Técnico, Respaldos y Seguridad` (`CreatorSupportPane`) hosting all 4 technical cards:
  1. `Respaldos, Continuidad 3-2-1 y Actualizaciones OTA`
  2. `Seguridad Avanzada (2FA TOTP), Inactividad y Tope Legal EA (SFC)`
  3. `Contención Rápida de Incidentes`
  4. `Postura de Ciberseguridad (KRI), Integridad Hash-Chain, Telemetría y Evidencia Forense`
