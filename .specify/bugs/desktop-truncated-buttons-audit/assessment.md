# Bug Assessment: Botones y etiquetas truncados con "..." en Kredia Desktop

- **Slug**: desktop-truncated-buttons-audit
- **Created**: 2026-11-29
- **Source**: pasted text + capturas de pantalla del usuario
- **Verdict**: valid
- **Severity**: high

## Report (verbatim or summarized)

> "hay botones que no se ven por completo que son, audita todos los botones y haz que se vea lo que dicen, porque realmente no sé"

Evidencia visual aportada por el usuario en pantalla estándar de portátil (1366×768, barra lateral de 252 px, área de contenido ~1028 px):
- En **Liquidación y Arqueo Diario de Rutas**: los botones del encabezado aparecen recortados como `+ R...` (`+ Registrar Gasto`) y `...` (`Recalcular`), las etiquetas `Fecha:` y `Cobrador:` aparecen como `...`, y en las tarjetas métricas se truncan `4. (-) Gastos Operativos R...`, `Efectivo entregado al...`, `Restaur...` (`Restaurar automático`) y `Digital: CO...`.
- En **Caja de Ruta**: las tarjetas métricas truncan `BASE OPERATIVA E...` y `PAPELERÍA DISPON...`, y la fila superior agrupa el título más 5 botones en un único `HBox`.

## Symptom

Múltiples botones, enlaces, píldoras de filtro, etiquetas de barra de herramientas, tarjetas métricas y columnas de acción en tablas de la aplicación JavaFX Desktop se comprimen y truncan a `...` en resoluciones habituales de portátil (1280×720 y 1366×768) o al redimensionar la ventana, impidiendo leer qué acción ejecuta cada botón. Se espera que el 100% de los botones y controles accionables muestren su texto completo de manera legible en todas las vistas y diálogos.

## Reproduction

1. Abrir Kredia Desktop en una pantalla de 1280×720 o 1366×768 (o redimensionar la ventana a ~1200 px de ancho).
2. Navegar a **Liquidación y Arqueo**, **Clientes de la Red**, **Informes & Auditoría**, **Patrimonio & Caja**, **Supervisión de Cobros**, **Créditos Otorgados**, **Historial Crediticio** y **Configuración del Sistema**.
3. Observar cómo los encabezados de 1 fila (`HBox`), barras de filtros, tarjetas métricas de 5 columnas y columnas `ACCIONES` de tablas comprimen botones y enlaces hasta mostrar `...`.

## Suspected Code Paths

Auditoría exhaustiva de los 31 archivos JavaFX en `desktop/src/main/java/com/cartera/ui/` y `desktop/src/main/resources/ui/theme.css`:

- `desktop/src/main/java/com/cartera/ui/views/SettlementManagementView.java:174-207` — `buildHeader()` mete título + subtítulo + `Fecha:` + `DatePicker` + `Cobrador:` + `ComboBox(220)` + `+ Registrar Gasto` + `Recalcular` en un solo `HBox`.
- `desktop/src/main/java/com/cartera/ui/views/SettlementManagementView.java:211-303` — `buildMetrics()` mete 5 tarjetas en un solo `HBox` y `Hyperlink("Restaurar automático")` junto a texto largo en un `HBox`.
- `desktop/src/main/java/com/cartera/ui/views/SettlementManagementView.java:346-362, 379-395, 494, 673, 728, 1239-1270` — Botones de cierre, disposición, arqueo, gastos y comprobante sin `Region.USE_PREF_SIZE` ni envoltura.
- `desktop/src/main/java/com/cartera/ui/views/CustomersView.java:207-264` — `buildHeader()` mete título + subtítulo + `segmentBar` (2 botones largos) + `+ Registrar Cliente` + `Compromisos` + `Actualizar` (~1150 px) en un solo `HBox`.
- `desktop/src/main/java/com/cartera/ui/views/CustomersView.java:617-649, 1311-1368` — `fixedDateBar` en panel derecho de `SplitPane` mete 5 controles + `Crear Préstamo` en un solo `HBox`; `colRev` sin `minWidth`.
- `desktop/src/main/java/com/cartera/ui/views/ReportsView.java:125-162` — `buildHeader()` mete título + subtítulo largo + `segmentBar` (2 botones) + `Exportar Reporte Contable en Excel (.xlsx)` (~330 px) + `Actualizar` en un solo `HBox`.
- `desktop/src/main/java/com/cartera/ui/views/CashManagementView.java:99-159` — `buildHeader()` mete título + 5 botones en un solo `HBox`; `buildMetrics()` mete 5 tarjetas en un solo `HBox` sin `wrapText` y con padding horizontal excesivo.
- `desktop/src/main/java/com/cartera/ui/views/TodayCollectionsView.java:236-268, 301-315, 353-450, 595, 722-789` — Header, 6 píldoras de filtro (`HBox`), barra de búsqueda/ordenamiento (`HBox`), botón `Mapa` en dirección y columna `ACCIÓN` (`Cobrar`, `No pagó`, `360°`, `WhatsApp` / `Abonar +`, `Recibo`, `360°`, `WhatsApp`) bajo `CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS` sin `minWidth`.
- `desktop/src/main/java/com/cartera/ui/views/LoansView.java:154-227, 455-503` — Header con 3 botones largos en 1 `HBox` y columna `ACCIONES` (`Ver Cuotas`, `Renovar`, `Anular`) sin `minWidth`.
- `desktop/src/main/java/com/cartera/ui/CarteraApplication.java:710-760, 943` — `topBar()` combina título largo (`Administrativo de Ruta (Patrimonio, Base y Cierres)`) con selector de ruta + `⬆ Actualizar` + `Alertas` + `↻ Actualizar` sin `USE_PREF_SIZE` en controles derechos.
- `desktop/src/main/java/com/cartera/ui/views/TreasuryManagementView.java:36-67` — `topBar` con subtítulo largo junto a `segmentBar` (`Base y Arqueo de Caja` / `Liquidación de Rutas`).
- `desktop/src/main/java/com/cartera/ui/views/DashboardView.java:160-199, 264-270, 385-438, 569, 591` — Header, columna `Supervisar` (100 px sin `minWidth`), tarjetas métricas/acción sin `wrapText` y botones de alertas.
- `desktop/src/main/java/com/cartera/ui/views/AuditView.java:60-109` — Header de 1 fila con búsqueda + `Ver Detalle` + `Actualizar`.
- `desktop/src/main/java/com/cartera/ui/views/CreditHistoryView.java:76-116, 482-506` — `searchRow` en 1 `HBox` y columna `Ver Cuotas` dentro de tabla de 10 columnas sin `minWidth`.
- `desktop/src/main/java/com/cartera/ui/views/ConfigurationView.java:528-617, 893-971` — Columnas `ACCIONES` de rutas y cobradores (`Editar` + `Desactivar`) con `prefWidth=145` insuficiente (~175 px requeridos).
- Diálogos modales: `Customer360Dialog.java` (`paymentsTable`, `promisesTable`, `filesTable`, formularios), `PaymentDialog.java` (`shortcuts` en `HBox`), `ReceiptDialog.java` (`secondaryActions` 4 botones en diálogo angosto), `ImportMobileSyncDialog.java` (`lanCard`, `fileBar`), `RecoveryDialog.java` (`actionBtns`), `VendorLicensingDialog.java` (`actions` 5 botones en `HBox`), `NotificationsDialog.java` (`filterBar` y `btnOpen`), `CreateLoanDialog.java`, `CustomerOperationsDialog.java`, `RenewLoanDialog.java`, `CustomerDialog.java`, `RouteExpenseDialog.java`.
- `desktop/src/main/resources/ui/theme.css:134-149, 843-847` — `.metric-card` con padding horizontal de 24 px por lado y `.metric-title` sin `-fx-wrap-text: true`.

## Root Cause Hypothesis

Alta confianza (`high`):
1. En JavaFX, todos los controles derivados de `Labeled` (`Button`, `ToggleButton`, `Hyperlink`, `Label`) tienen `minWidth = Region.USE_COMPUTED_SIZE`, lo que permite que sus contenedores padre (`HBox`, `TableCell`) los encojan hasta `...` (~24 px) apenas falta espacio horizontal.
2. Casi todas las vistas colocaron el título/subtítulo largo más todos los filtros y botones de acción dentro de un único `HBox` no envolvente, y varias tablas con `CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS` omitieron `minWidth` en sus columnas de botones de acción, haciendo que JavaFX reduzca proporcionalmente las columnas de botones por debajo del ancho de sus textos.

## Proposed Remediation

**Preferred**:
1. Añadir utilidades reutilizables en `UiLabels.java`:
   - `keepFullText(Labeled... controls)` que fija `setMinWidth(Region.USE_PREF_SIZE)` para impedir que cualquier botón, enlace o etiqueta de toolbar se encoja a `...`.
   - `actionFlow(double hgap, double vgap, Node... nodes)` para crear barras de acciones envolventes (`FlowPane`) que pasan limpiamente a una segunda línea en ventanas angostas en lugar de truncarse o salirse de pantalla.
   - `ensureReadableButtons(Parent root)` que recorre el grafo de nodos de cualquier vista o diálogo y aplica `Region.USE_PREF_SIZE` a todo `ButtonBase` / `Hyperlink` cuyo `minWidth` sea `USE_COMPUTED_SIZE`.
2. Refactorizar los encabezados saturados (`SettlementManagementView`, `CustomersView`, `ReportsView`, `CashManagementView`, `TodayCollectionsView`, `LoansView`, `AuditView`, `TreasuryManagementView`) a una estructura limpia de **2 filas (`VBox`: Fila 1 título + subtítulo envolvente; Fila 2 `FlowPane` envolvente con controles y botones)**, y convertir barras densas de botones/filtros (`TodayCollectionsView` píldoras y barra de orden, `CreditHistoryView` búsqueda, `CustomersView` fecha fija, `PaymentDialog`, `ReceiptDialog`, `VendorLicensingDialog`, `RecoveryDialog`, `ImportMobileSyncDialog`, `NotificationsDialog`, `CustomerOperationsDialog`) a `FlowPane`.
3. Restructurar las tarjetas métricas de `SettlementManagementView` en una cuadrícula ordenada de **2 filas × 3 tarjetas** (en lugar de 5 en 1 fila) y habilitar `wrapText` en tarjetas métricas de `SettlementManagementView`, `CashManagementView`, `DashboardView` y `theme.css`.
4. Proteger `CarteraApplication.topBar()` con `USE_PREF_SIZE` en `Ruta Activa:`, `⬆ Actualizar`, `Alertas` y `↻ Actualizar`, acortando el título superior de Administrativo de Ruta para evitar colisión, y aplicar `UiLabels.ensureReadableButtons(...)` automáticamente en cada cambio de vista.
5. Fijar `minWidth` adecuados + `UiLabels.keepFullText(...)` en todas las columnas `ACCIONES` / `SUPERVISIÓN` / `DETALLES` / `REVERSO` / `RESOLVER` de todas las `TableView` (`TodayCollectionsView`, `LoansView`, `ConfigurationView`, `DashboardView`, `CreditHistoryView`, `CustomersView`, `Customer360Dialog`).

**Files likely to change**:
- `desktop/src/main/java/com/cartera/ui/util/UiLabels.java`
- `desktop/src/main/resources/ui/theme.css`
- `desktop/src/main/java/com/cartera/ui/CarteraApplication.java`
- `desktop/src/main/java/com/cartera/ui/views/SettlementManagementView.java`
- `desktop/src/main/java/com/cartera/ui/views/CashManagementView.java`
- `desktop/src/main/java/com/cartera/ui/views/CustomersView.java`
- `desktop/src/main/java/com/cartera/ui/views/LoansView.java`
- `desktop/src/main/java/com/cartera/ui/views/ReportsView.java`
- `desktop/src/main/java/com/cartera/ui/views/TodayCollectionsView.java`
- `desktop/src/main/java/com/cartera/ui/views/TreasuryManagementView.java`
- `desktop/src/main/java/com/cartera/ui/views/DashboardView.java`
- `desktop/src/main/java/com/cartera/ui/views/AuditView.java`
- `desktop/src/main/java/com/cartera/ui/views/CreditHistoryView.java`
- `desktop/src/main/java/com/cartera/ui/views/ConfigurationView.java`
- `desktop/src/main/java/com/cartera/ui/views/Customer360Dialog.java`
- `desktop/src/main/java/com/cartera/ui/views/PaymentDialog.java`
- `desktop/src/main/java/com/cartera/ui/views/ReceiptDialog.java`
- `desktop/src/main/java/com/cartera/ui/views/ImportMobileSyncDialog.java`
- `desktop/src/main/java/com/cartera/ui/views/RecoveryDialog.java`
- `desktop/src/main/java/com/cartera/ui/views/VendorLicensingDialog.java`
- `desktop/src/main/java/com/cartera/ui/views/NotificationsDialog.java`
- `desktop/src/main/java/com/cartera/ui/views/CreateLoanDialog.java`
- `desktop/src/main/java/com/cartera/ui/views/CustomerOperationsDialog.java`
- `desktop/src/main/java/com/cartera/ui/views/RenewLoanDialog.java`
- `desktop/src/main/java/com/cartera/ui/views/CustomerDialog.java`
- `desktop/src/main/java/com/cartera/ui/views/RouteExpenseDialog.java`
- `desktop/src/main/java/com/cartera/infrastructure/version/AppVersion.java`
- `desktop/src/test/java/com/cartera/ui/UiButtonReadabilityTest.java`

**Tests to add or update**:
- Nuevo test unitario `UiButtonReadabilityTest` que verifique que `UiLabels.ensureReadableButtons(...)` y `UiLabels.keepFullText(...)` protegen todos los `Button`, `ToggleButton`, `Hyperlink` (incluyendo anidados en `ScrollPane`, `SplitPane`, `TabPane`, `BorderPane`, `FlowPane`, `HBox`, `VBox`) preservando anchos mínimos explícitos positivos y garantizando `Region.USE_PREF_SIZE` en botones por defecto.
- Verificación de regresión con todas las suites financieras y de sincronización de Desktop (`SettlementOpeningBaseTest`, `Phase2FinancialRemediationTest`, `DesktopFinancialJourneyTest`, `DesktopParityTest`, `AuditFixesTest`, `DesktopFullMobileParityTest`, `DesktopCloudSyncServiceTest`).

## Risks & Considerations

- Al establecer `minWidth = USE_PREF_SIZE` sin un contenedor envolvente (`FlowPane`), los botones podrían desbordar hacia la derecha; por eso **todo contenedor multi-botón debe convertirse a `FlowPane` o 2 filas (`VBox`)** en conjunto con `USE_PREF_SIZE`.
- En `TableView` con `CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS`, fijar `minWidth` demasiado alto en muchas columnas podría generar scroll horizontal; por eso la suma de `minWidth` de cada tabla se mantendrá ≤ 900 px para caber limpiamente en pantallas de 1280 px sin scroll horizontal y sin truncar botones.
- Ninguna regla financiera (`BigDecimal`, liquidación, caja, pagos ni sincronización) se altera en esta corrección.

## Open Questions

Ninguna — el alcance, la causa raíz y la solución visual en JavaFX 21 nativo son claros y deterministas.
