# Bug Fix: Botones y etiquetas truncados con "..." en Kredia Desktop

- **Slug**: desktop-truncated-buttons-audit
- **Fixed**: 2026-11-29
- **Assessment**: ./assessment.md
- **Status**: applied

## Summary

Se eliminó el truncamiento de botones, enlaces, píldoras de filtro, tarjetas métricas y columnas de acciones en toda la aplicación JavaFX Desktop (24 archivos de vistas/diálogos + `theme.css` + `UiLabels.java`). Se introdujeron utilidades reutilizables (`UiLabels.keepFullText`, `UiLabels.actionFlow` y `UiLabels.ensureReadableButtons`), se reestructuraron los encabezados saturados a 2 filas con `FlowPane` envolvente, se reorganizó la cuadrícula de métricas de Liquidación en 2 filas de 3 tarjetas y se garantizaron anchos mínimos adecuados en todas las columnas `ACCIONES`.

## Changes

| File | Change | Notes |
|------|--------|-------|
| `desktop/src/main/java/com/cartera/ui/util/UiLabels.java` | modified | Añade `keepFullText`, `actionFlow` y recorrido recursivo `ensureReadableButtons` con `Region.USE_PREF_SIZE` |
| `desktop/src/main/resources/ui/theme.css` | modified | Ajusta padding de `.metric-card`, añade `-fx-wrap-text: true` en `.metric-title` y compacta ligeramente `.top-bar`/`.page-title` |
| `desktop/src/main/java/com/cartera/ui/CarteraApplication.java` | modified | Protege `Ruta Activa:`, `⬆ Actualizar`, `Alertas` y `↻ Actualizar` en `topBar()`, acorta título `Administrativo de Ruta` y ejecuta `UiLabels.ensureReadableButtons(viewNode)` al navegar |
| `desktop/src/main/java/com/cartera/ui/views/SettlementManagementView.java` | modified | Encabezado de 2 filas con `FlowPane` (`Fecha:`, `Cobrador:`, `+ Registrar Gasto`, `Recalcular`), métricas en 2×3 tarjetas con `wrapText`, `Restaurar automático` legible y acciones de cierre/comprobante en `FlowPane` |
| `desktop/src/main/java/com/cartera/ui/views/CashManagementView.java` | modified | Encabezado de 2 filas con `FlowPane` para los 5 botones, `wrapText` en tarjetas métricas y `ensureReadableButtons` en modales |
| `desktop/src/main/java/com/cartera/ui/views/CustomersView.java` | modified | Encabezado de 2 filas con `FlowPane`, barra `Fecha Fija` en `FlowPane`, protección de `actionBar` y `colRev.setMinWidth(115)` |
| `desktop/src/main/java/com/cartera/ui/views/LoansView.java` | modified | Encabezado de 2 filas + barra de filtros en `FlowPane`, `colAction.setMinWidth(235)` y `keepFullText` en `Ver Cuotas`, `Renovar`, `Anular` |
| `desktop/src/main/java/com/cartera/ui/views/ReportsView.java` | modified | Encabezado de 2 filas con `FlowPane` para pestañas, `Exportar Reporte Contable en Excel (.xlsx)` y `Actualizar` |
| `desktop/src/main/java/com/cartera/ui/views/TodayCollectionsView.java` | modified | Encabezado, 6 píldoras de filtro y barra de búsqueda/orden en `FlowPane`; `Mapa` protegido; `colAction.setMinWidth(305)` con todos los botones protegidos |
| `desktop/src/main/java/com/cartera/ui/views/TreasuryManagementView.java` | modified | Encabezado en 2 filas con `FlowPane` para título + `Base y Arqueo de Caja` / `Liquidación de Rutas` y subtítulo envolvente |
| `desktop/src/main/java/com/cartera/ui/views/DashboardView.java` | modified | Protege `Período:`, `Ocultar montos`, `Supervisar` (`minWidth=105`), alertas y `wrapText` en tarjetas |
| `desktop/src/main/java/com/cartera/ui/views/AuditView.java` | modified | Encabezado de 2 filas en modo independiente y `keepFullText` en `Ver Detalle` y `Actualizar` |
| `desktop/src/main/java/com/cartera/ui/views/CreditHistoryView.java` | modified | `searchRow` en `FlowPane` y `colActions.setMinWidth(105)` para `Ver Cuotas` |
| `desktop/src/main/java/com/cartera/ui/views/ConfigurationView.java` | modified | `colRouteActions` y `colAction` ampliadas a `minWidth=175 / prefWidth=185` para `Editar` + `Desactivar` completos |
| `desktop/src/main/java/com/cartera/ui/views/Customer360Dialog.java` | modified | `ensureReadableButtons`, `minWidth` en tablas de pagos (`155`), promesas (`145`) y archivos (`85`) |
| `desktop/src/main/java/com/cartera/ui/views/PaymentDialog.java` | modified | Botones de atajo de monto convertidos a `FlowPane` + `ensureReadableButtons` |
| `desktop/src/main/java/com/cartera/ui/views/ReceiptDialog.java` | modified | Acciones secundarias (`Descargar PDF`, `Imprimir`, `Copiar`, `Cerrar`) en `FlowPane` + `ensureReadableButtons` |
| `desktop/src/main/java/com/cartera/ui/views/ImportMobileSyncDialog.java` | modified | Barra de archivo en `FlowPane` + `ensureReadableButtons` |
| `desktop/src/main/java/com/cartera/ui/views/RecoveryDialog.java` | modified | Botones de exportación/recuperación en `FlowPane` + `ensureReadableButtons` |
| `desktop/src/main/java/com/cartera/ui/views/VendorLicensingDialog.java` | modified | Barra de 5 acciones de oficina convertida a `FlowPane` + `ensureReadableButtons` |
| `desktop/src/main/java/com/cartera/ui/views/NotificationsDialog.java` | modified | Píldoras de filtro en `FlowPane`, `Ficha 360°` protegido + `ensureReadableButtons` |
| `desktop/src/main/java/com/cartera/ui/views/CreateLoanDialog.java` | modified | `quickRow` en `FlowPane` + `ensureReadableButtons` |
| `desktop/src/main/java/com/cartera/ui/views/CustomerOperationsDialog.java` | modified | `fileActions` en `FlowPane` + `ensureReadableButtons` |
| `desktop/src/main/java/com/cartera/ui/views/RenewLoanDialog.java` | modified | `ensureReadableButtons(root)` |
| `desktop/src/main/java/com/cartera/ui/views/CustomerDialog.java` | modified | `ensureReadableButtons(root)` |
| `desktop/src/main/java/com/cartera/ui/views/RouteExpenseDialog.java` | modified | `ensureReadableButtons(root)` |
| `desktop/src/main/java/com/cartera/infrastructure/version/AppVersion.java` | modified | Incremento de versión OTA `1.2.9` → `1.2.10` (`2026-11-29`) |
| `desktop/src/test/java/com/cartera/ui/UiButtonReadabilityTest.java` | added test | Valida comportamiento en tiempo de ejecución de `UiLabels` en grafo JavaFX real y cobertura estructural en las 24 vistas y tablas |

## Tests Added or Updated

- `desktop/src/test/java/com/cartera/ui/UiButtonReadabilityTest.java::ensureReadableButtonsProtectsNestedButtonsWithoutBreakingExplicitWidthsOrWrappingChecks` — Verifica con JavaFX real que `Button`, `ToggleButton`, `Hyperlink` y `MenuButton` anidados dentro de `ScrollPane`/`SplitPane`/`TabPane`/`TitledPane` reciben `Region.USE_PREF_SIZE`, mientras botones con ancho mínimo explícito, `CheckBox` y `RadioButton` conservan su comportamiento.
- `desktop/src/test/java/com/cartera/ui/UiButtonReadabilityTest.java::majorDesktopViewsAndTablesProtectButtonsAgainstTruncation` — Bloquea regresiones verificando que las 24 vistas/diálogos y las columnas de acción de tablas clave mantienen protección contra truncamiento.

## Local Verification

- Commands run: `.\gradlew.bat --no-daemon compileJava test --tests "com.cartera.ui.UiButtonReadabilityTest" --tests "com.cartera.settlement.application.SettlementOpeningBaseTest" --tests "com.cartera.payments.application.DesktopFinancialJourneyTest" --tests "com.cartera.parity.DesktopFullMobileParityTest" --tests "com.cartera.sync.application.DesktopCloudSyncServiceTest" buildOtaPatch` → `BUILD SUCCESSFUL` (26/26 pruebas aprobadas, 0 fallos, 0 omitidas; `kredia-app-1.2.10.jar` generado con SHA-256 `33418276881a4e007ac1d5adda1de6082d5adfbd2629040f825e6129dcc0cbe5`).

## Deviations from Assessment

Ninguna. Todos los archivos y controles identificados en la auditoría fueron cubiertos exactamente según la remediación propuesta.

## Follow-ups

- Publicar `kredia-app-1.2.10.jar` y `latest.json` en Supabase Storage (`desktop-updates`) para que Kredia Desktop actualice automáticamente en 1 clic.
