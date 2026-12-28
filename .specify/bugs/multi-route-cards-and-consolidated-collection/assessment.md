# Bug Assessment: Valores duplicados o en cero en tarjetas "Rutas y cobradores" y `Cobrado hoy` en `$0` al consolidar rutas con jornadas distintas

- **Slug**: multi-route-cards-and-consolidated-collection
- **Created**: 2026-12-27
- **Source**: Reporte del usuario con 2 capturas de pantalla (`Inversiones FBV`, `web 1.2.47`) tras crear una segunda ruta (`pello`).
- **Verdict**: valid
- **Severity**: high

## Report (verbatim or summarized)

> "Creé otra ruta en mi oficina de inversiones y me pasó lo siguiente. Dime si esto está bien o qué, por favor, antes de tocar el código. Ahora, cuando yo veo más abajito que aparecen las dos rutas creadas, todas me aparecen o en el mismo valor o en cero. Entonces, quiero que corrijas eso, por favor, y dime por qué pasa antes de tocar el código y te doy la aprobación, ¿okay?"

## Symptom

1. En el panel Inicio de Administrador en Móvil (`Rutas y cobradores`), cuando la oficina tiene 2 o más rutas:
   - Al filtrar por una ruta específica arriba (ej. `pello` con `\$120.000` en calle), la fila de la otra ruta (`Galería`) no encuentra créditos dentro del arreglo filtrado y copia el valor de `pello` (`\$120.000`), haciendo que **ambas rutas muestren exactamente el mismo valor**.
   - Al filtrar por `Todas las Rutas` cuando una ruta aún tiene `\$0` prestados en calle, copia `metrics.activeCapitalInStreet` (el total consolidado de toda la oficina) sobre la ruta vacía, o muestra `\$0` cuando existen créditos legados sin `routeId`.
   - Además, el monto ignora el modo privacidad (ojito) y tocar una fila no cambia el filtro a esa ruta específica.
2. En `Todas las Rutas` (consolidado), cuando dos rutas operan en jornadas distintas (ej. `Galería` en lunes `2026-12-28` con `\$30.000` cobrados y `pello` en domingo `2026-12-27` con `\$0`), cambiar a `pello` y volver a `Todas las Rutas` deja `todayStr` en `2026-12-27` y muestra **`Cobrado hoy: \$0`** omitiendo los `\$30.000` de `Galería`. El mismo desfase al mezclar fechas de distintas rutas aplica al consolidado `ALL` de Desktop.
3. En `local-store.ts`, al cambiar de `pello` (`2026-12-27`) de vuelta a `Galería` (`activeOperatingDateByRoute['route-1'] = '2026-12-28'`), `reconcileActiveSessionWithSettlements` priorizaba `prevDate` (`2026-12-27`) sobre `validSyncedDate` (`2026-12-28`), pudiendo pisar la jornada de la ruta destino con la fecha de la ruta anterior.

## Reproduction

1. En una oficina con `route-1` (`Galería`, jornada `2026-12-28` con cartera `\$6.665.000`, base `\$241.000` y cobro de `\$30.000`), crear una segunda ruta (`pello`, jornada `2026-12-27`, base `\$300.000`, cartera `\$120.000`).
2. En Móvil (`Inicio`), seleccionar `pello` en el selector superior y bajar a `Rutas y cobradores`: tanto `Galería` como `pello` muestran `\$120.000` (el mismo valor).
3. Volver a `Todas las Rutas`: `Resumen de hoy -> Cobrado hoy` muestra `\$0` en vez de `\$30.000`.
4. Crear una tercera ruta sin préstamos (`\$0` en calle) y ver `Rutas y cobradores` en `Todas las Rutas`: la ruta vacía muestra `\$6.785.000` (total global) en lugar de `\$0`.

## Suspected Code Paths

- `mobile/src/presentation/views/collector/TodayCollectionsView.tsx:1301-1342` — filtra `loans` (ya recortado por `App.tsx` a la ruta seleccionada) en vez de leer las métricas independientes por ruta, y aplica el fallback `rtStreetCapital > 0 ? rtStreetCapital : metrics.activeCapitalInStreet`.
- `mobile/src/presentation/views/collector/TodayCollectionsView.tsx:904-906,1143-1149` — calcula `totalCollectedGlobal` filtrando `payments` con un único `todayStr`, ignorando jornadas independientes por ruta.
- `mobile/src/infrastructure/storage/local-store.ts:1146` — `candidateDate = prevDate || validSyncedDate || calendarToday` hereda `prevDate` de la ruta anterior al cambiar explícitamente a otra ruta (`cleanPref !== prevRoute`).
- `mobile/src/infrastructure/storage/local-store.ts:2993-3115` — `getDailyRouteMetrics` usa un único `todayStr` incluso en `ALL` con múltiples rutas y compara `l.routeId === routeIdFilter` sin fallback de ruta principal para registros legados sin `routeId`.
- `mobile/App.tsx:1072-1075,1183-1230` — pasa `localStore.getDailyRouteMetrics(todayStr, undefined)` en modo `ALL` y no expone `onSelectRouteById` hacia las tarjetas de `Rutas y cobradores`.
- `desktop/src/main/java/com/cartera/collections/application/TodayCollectionsService.java:364-525` y `desktop/src/main/java/com/cartera/ui/views/DashboardView.java:517-558` — el consolidado superior (`ALL`) usa un único `operatingDate` en lugar de consolidar cada ruta sobre su propia jornada activa cuando existen rutas en fechas distintas.

## Root Cause Hypothesis

**Confianza: alta (100% verificada en código fuente y en los cálculos de las capturas del usuario).**
La lista `Rutas y cobradores` reutilizaba los props filtrados de la ruta activa con un fallback hacia `metrics.activeCapitalInStreet`, y tanto Móvil como Desktop asumían una única fecha operativa global al consolidar `Todas las Rutas`.

## Proposed Remediation

**Preferred**:
1. **Móvil — `local-store.ts`**:
   - Añadir `getOperatingDateForRoute(routeId, calendarTodayStr)` (lectura pura de la jornada activa de cada ruta).
   - En `reconcileActiveSessionWithSettlements`, cuando se cambia explícitamente a otra ruta (`cleanPref && prevRoute && cleanPref !== prevRoute`), priorizar `validSyncedDate` de esa ruta (o su fecha con actividad/calendario) en lugar de heredar `prevDate` de la ruta previa.
   - En `getDailyRouteMetrics`, atribuir registros legados con `routeId` vacío a `routes[0].id` (en paridad con `App.tsx` y `RouteSelectorModal.tsx`).
   - Añadir `getConsolidatedActiveMetrics(fallbackTodayStr)` que, cuando haya `> 1` rutas activas, evalúe cada ruta en su propia jornada activa (`getOperatingDateForRoute`) y consolide exactamente `collectedToday`, `expectedDailyGoal`, `activeCapitalInStreet`, `cashAvailableInHand`, `collectedDigitalToday`, `paperworkAvailableBalance`, `totalAdministrativeCapital`, `overdueTotalAmount`, `overdueCustomersCount`, y conteos de clientes.
2. **Móvil — `App.tsx` y `TodayCollectionsView.tsx`**:
   - En `App.tsx`, cuando `effectiveRouteFilter === 'ALL'`, calcular `routeMetrics` con `localStore.getConsolidatedActiveMetrics(todayStr)` y pasar `selectedRouteId` + `onSelectRouteById` a `TodayCollectionsView`.
   - En `TodayCollectionsView.tsx` (`Rutas y cobradores`), calcular cada fila con `localStore.getDailyRouteMetrics(localStore.getOperatingDateForRoute(rt.id, todayStr), rt.id)` sin ningún fallback a `metrics.activeCapitalInStreet`, mostrando Patrimonio, Cartera en calle y Base reales de esa ruta (respetando `maskIfPrivate` y seleccionando `rt.id` al pulsar la fila).
   - En `Resumen de hoy` (`Cobrado hoy`), usar `metrics.collectedToday` cuando el periodo sea `TODAY`.
3. **Desktop — `TodayCollectionsService.java` y `DashboardView.java`**:
   - Añadir `getConsolidatedActiveMetrics()` en `TodayCollectionsService` (con `BigDecimal`) que sume cada ruta activa sobre su propia `resolveActiveOperatingDate(r.getId())` cuando existan rutas con distintas jornadas activas, y usarlo en `DashboardView.refresh()` cuando `selectedRoute` es `ALL`.
4. **Tests y despliegue**:
   - Agregar suite unitaria multi-ruta en Móvil (`multi-route-metrics-and-cards.test.ts` en `test-finance.cjs`) y prueba unitaria JUnit en Desktop (`UnifiedMobileDesktopParityTest.java`).
   - Publicar actualización: Móvil `1.2.48` (Web/iPhone con `npm run deploy:web` + Android EAS OTA `preview`/`production`) y Desktop OTA `v1.2.22`.

**Files likely to change**:
- `mobile/src/infrastructure/storage/local-store.ts`
- `mobile/App.tsx`
- `mobile/src/presentation/views/collector/TodayCollectionsView.tsx`
- `mobile/src/presentation/utils/appUpdates.ts`
- `mobile/src/infrastructure/storage/__tests__/multi-route-metrics-and-cards.test.ts`
- `mobile/scripts/test-finance.cjs`
- `desktop/src/main/java/com/cartera/collections/application/TodayCollectionsService.java`
- `desktop/src/main/java/com/cartera/ui/views/DashboardView.java`
- `desktop/src/main/java/com/cartera/infrastructure/version/AppVersion.java`
- `desktop/src/test/java/com/cartera/parity/UnifiedMobileDesktopParityTest.java`

**Tests to add or update**:
- Ruta 1 con cartera/base/cobro en `2026-12-28`, Ruta 2 (`pello`) en `2026-12-27`, Ruta 3 vacía (`\$0`): verificar que cada ruta conserva su fecha y métricas exactas al cambiar entre rutas, que la ruta vacía devuelve `\$0` (nunca copia el total), que `getConsolidatedActiveMetrics` suma `\$30.000` en `Cobrado hoy`, y que cambiar de `pello` de regreso a `route-1` NO pisa la fecha `2026-12-28` de `route-1`.
- Paridad en Desktop (`TodayCollectionsService.getConsolidatedActiveMetrics()`) con 2 rutas en distintas jornadas operativas.

## Risks & Considerations

- Cuidado en `TodayCollectionsView.tsx`: respetar estrictamente el orden de hooks de React (no añadir hooks dentro de `renderAdminGeneralDashboard`) y verificar con `test-react-hooks-order.cjs`.
- Cuidado al desplegar Web y Android OTA: ejecutar `npm run deploy:web` y los comandos `eas-cli update` estrictamente en secuencia (nunca en paralelo sobre `mobile/dist/`).
- No modificar datos de producción en Supabase (este bug es 100% de lectura/presentación y resolución en cliente).
