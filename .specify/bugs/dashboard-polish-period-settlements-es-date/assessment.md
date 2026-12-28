# Bug Assessment: Selector de período no interactivo, tarjeta `Liquidaciones` estática en Móvil y fecha en inglés en Desktop

- **Slug**: dashboard-polish-period-settlements-es-date
- **Created**: 2026-12-28
- **Source**: Revisión de preparación para entrega a oficina cliente y confirmación del usuario ("1 si, 2 si, 3 no").
- **Verdict**: valid
- **Severity**: medium

## Report (verbatim or summarized)

> 1. Activar el botón `Hoy ▾` (selector de período) y el contador real de `Liquidaciones` en la vista Inicio de Administrador en Móvil.
> 2. Formatear las fechas de encabezado en Desktop siempre en español (`Lunes, 28 de diciembre de 2026`) independientemente de `jdk.localedata`.

## Symptom

1. En Móvil (`TodayCollectionsView.tsx` — panel Inicio de Administrador):
   - La píldora `Hoy ▾` en `Resumen de hoy` está renderizada como un `<View>` no clickeable con texto fijo `"Hoy"`, y el `<Modal visible={showSummaryFilterModal}>` está montado únicamente dentro de la rama `viewMode === 'ROUTE'`, por lo que en `DASHBOARD` nunca puede abrirse ni recalcular el recaudo por período (`Hoy`, `Ayer`, `7 días`, `Este mes`, `Histórico`).
   - La tarjeta morada `Liquidaciones` muestra estáticamente `"0 pendientes"` / `"Sin novedades"` en lugar de reflejar cuántas rutas activas tienen movimientos sin liquidar en su jornada abierta, y no abre el modal de liquidación al tocarla.
2. En Desktop (`DashboardView.java` y `TodayCollectionsView.java`):
   - `DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM 'de' yyyy", Locale.forLanguageTag("es-CO"))` recae en inglés (`Mon, 28 de Dec de 2026`) dentro del runtime Windows empaquetado por `jpackage`/`jlink` sin el módulo `jdk.localedata`.

## Reproduction

1. Abrir Kredia Web/Móvil como Administrador en la pestaña `Inicio` y tocar `Hoy ▾`: no ocurre nada.
2. Registrar un cobro del día sin cerrar liquidación: la tarjeta `Liquidaciones` sigue mostrando `"0 pendientes / Sin novedades"`.
3. Abrir Kredia Desktop instalado en Windows: el subtítulo de `Centro de Control y Supervisión` muestra `Mon, 28 de Dec de 2026` en lugar de `Lunes, 28 de diciembre de 2026`.

## Suspected Code Paths

- `mobile/src/presentation/views/collector/TodayCollectionsView.tsx:1117-1221,2491-2545` — `datePickerPill` no es `TouchableOpacity`, modal montado fuera de `renderAdminGeneralDashboard`, tarjeta `Liquidaciones` hardcodeada.
- `mobile/src/infrastructure/storage/local-store.ts` — requiere helpers deterministas `getCollectedAmountForPeriod` y `getPendingSettlementsSummary` para mantener paridad con Desktop y pruebas unitarias.
- `desktop/src/main/java/com/cartera/ui/views/DashboardView.java:47,202,585` y `desktop/src/main/java/com/cartera/ui/views/TodayCollectionsView.java:773` — dependen de `jdk.localedata` para `EEEE` / `MMMM`.

## Root Cause Hypothesis

**Confianza: alta (100% verificada en el código fuente y en captura real de Desktop del usuario).**
El modal de períodos quedó desconectado de la vista `DASHBOARD`, la tarjeta `Liquidaciones` quedó como marcador estático, y los formateadores de fecha en Desktop dependen de tablas CLDR omitidas por `jlink`.

## Proposed Remediation

**Preferred**:
1. **Móvil (`local-store.ts` + `TodayCollectionsView.tsx` → `1.2.49`)**:
   - Añadir `getCollectedSummaryForPeriod(period, referenceDate, routeIdFilter)` (en paridad exacta con `TodayCollectionsService.getCollectedAmountForPeriod` de Desktop) y `getPendingSettlementsSummary(fallbackTodayStr, routeIdFilter)`.
   - Convertir `datePickerPill` en `TouchableOpacity` que muestra `{summaryFilterLabel}` y abre `showSummaryFilterModal` (montando el modal dentro de `renderAdminGeneralDashboard` mediante `renderSummaryFilterModal()`).
   - Actualizar el recaudo y subtítulo de la tarjeta verde según el período elegido.
   - Conectar la tarjeta morada `Liquidaciones` a `getPendingSettlementsSummary(...)` mostrando `N pendiente(s)` real, subtítulo accionable (`Tocar para liquidar` / `Jornada anterior abierta` / `Sin novedades`) y apertura directa de `onOpenSettlement` al tocarla.
2. **Desktop (`SpanishDateFormat.java` + `DashboardView.java` + `TodayCollectionsView.java` → `v1.2.23`)**:
   - Crear `com.cartera.ui.util.SpanishDateFormat` con nombres explícitos en español (`Lunes..Domingo`, `enero..diciembre`), inmune a la ausencia de `jdk.localedata`.
   - Reemplazar los dos formateadores con `EEEE` / `MMMM` en `DashboardView.java` y `TodayCollectionsView.java`.
3. **Pruebas y publicación OTA**:
   - Agregar pruebas unitarias en Móvil (`multi-route-metrics-and-cards.test.ts`) y Desktop (`SpanishDateFormatTest.java`).
   - Publicar Web (`npm run deploy:web`), Android EAS OTA (`preview` y `production`) `1.2.49` y Desktop OTA `v1.2.23` (secuencialmente).

**Files likely to change**:
- `mobile/src/infrastructure/storage/local-store.ts`
- `mobile/src/presentation/views/collector/TodayCollectionsView.tsx`
- `mobile/src/presentation/utils/appUpdates.ts`
- `mobile/src/infrastructure/storage/__tests__/multi-route-metrics-and-cards.test.ts`
- `desktop/src/main/java/com/cartera/ui/util/SpanishDateFormat.java`
- `desktop/src/main/java/com/cartera/ui/views/DashboardView.java`
- `desktop/src/main/java/com/cartera/ui/views/TodayCollectionsView.java`
- `desktop/src/main/java/com/cartera/infrastructure/version/AppVersion.java`
- `desktop/src/test/java/com/cartera/ui/SpanishDateFormatTest.java`

**Tests to add or update**:
- Móvil: verificar `getCollectedSummaryForPeriod` en `TODAY`, `YESTERDAY`, `WEEK`, `MONTH` y `ALL` (con filtro por ruta y consolidado) y `getPendingSettlementsSummary` antes/después de liquidar.
- Desktop: verificar `SpanishDateFormat.formatFullDate` y `formatDayAndShortDate` con `Locale.ENGLISH` por defecto en la JVM para probar inmunidad a `jdk.localedata`.

## Risks & Considerations

- No usar hooks dentro de `renderAdminGeneralDashboard` ni `renderSummaryFilterModal` (`test-react-hooks-order.cjs` lo valida automáticamente).
- Ejecutar `npm run deploy:web` y `eas-cli update` estrictamente en secuencia (nunca en paralelo sobre `mobile/dist/`).
