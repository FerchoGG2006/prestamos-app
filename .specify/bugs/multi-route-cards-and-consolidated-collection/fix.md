# Bug Fix: Valores duplicados o en cero en tarjetas "Rutas y cobradores" y `Cobrado hoy` en `$0` al consolidar rutas con jornadas distintas

- **Slug**: multi-route-cards-and-consolidated-collection
- **Fixed**: 2026-12-27
- **Assessment**: ./assessment.md
- **Status**: applied

## Summary

Se corrigió el cálculo independiente de cada tarjeta en `Rutas y cobradores` de Móvil (eliminando el filtrado sobre `loans` ya recortado y el fallback que copiaba `metrics.activeCapitalInStreet`), se blindó el cambio de ruta para que una ruta nunca herede ni sobrescriba la jornada operativa de otra, y se implementó la consolidación multi-ruta por jornada propia (`getConsolidatedActiveMetrics`) en paridad 1:1 entre Móvil (`1.2.48`) y Desktop (`v1.2.22`).

## Changes

| File | Change | Notes |
|------|--------|-------|
| `mobile/src/infrastructure/storage/local-store.ts` | modified | Añadidos `matchesRouteFilter` (respaldo a `routes[0]` solo para registros legados sin `routeId`), `getOperatingDateForRoute(routeId, calendarTodayStr)` (lectura pura por ruta) y `getConsolidatedActiveMetrics(fallbackTodayStr)` (suma multi-ruta respetando la jornada activa de cada ruta); corregido `reconcileActiveSessionWithSettlements` para no heredar `prevDate` de otra ruta al cambiar de filtro. |
| `mobile/App.tsx` | modified | Usa `localStore.getConsolidatedActiveMetrics(todayStr)` cuando `effectiveRouteFilter === 'ALL'` y pasa `selectedRouteId` + `onSelectRouteById` a `TodayCollectionsView`. |
| `mobile/src/presentation/views/collector/TodayCollectionsView.tsx` | modified | `Rutas y cobradores` calcula cada fila independientemente con `localStore.getDailyRouteMetrics(rtOperatingDate, rt.id)`, elimina el fallback que duplicaba cifras, muestra Patrimonio + `Calle · Base` reales (incluso `\$0`), respeta el modo privacidad (`maskIfPrivate`) y selecciona directamente `rt.id` al tocar la fila; `Cobrado hoy` usa `metrics.collectedToday`. |
| `mobile/src/presentation/utils/appUpdates.ts` | modified | Incremento de `OTA_PATCH_VERSION` a `1.2.48`. |
| `mobile/src/infrastructure/storage/__tests__/multi-route-metrics-and-cards.test.ts` | added | Suite unitaria de aislamiento multi-ruta (Galería en `2026-12-28`, pello en `2026-12-27`, ruta vacía `\$0`) y consolidado entre jornadas distintas. |
| `mobile/scripts/test-finance.cjs` | modified | Registra `multi-route-metrics-and-cards.test.ts` en la suite obligatoria. |
| `desktop/src/main/java/com/cartera/collections/application/TodayCollectionsService.java` | modified | Añadidos `getConsolidatedActiveMetrics()` y `getConsolidatedActiveCollectionItems()` en `BigDecimal` para consolidar múltiples rutas evaluando cada una sobre su propia jornada activa. |
| `desktop/src/main/java/com/cartera/ui/views/DashboardView.java` | modified | Usa `getConsolidatedActiveMetrics()` / `getConsolidatedActiveCollectionItems()` cuando `selectedRoute` es `ALL` y distingue `"Próxima jornada hábil"` cuando `operatingDate > calendarToday`. |
| `desktop/src/main/java/com/cartera/infrastructure/version/AppVersion.java` | modified | Incremento de `CURRENT` a `1.2.22`. |
| `desktop/src/test/java/com/cartera/parity/UnifiedMobileDesktopParityTest.java` | added test | Añadida prueba JUnit `multiRouteConsolidatedActiveMetricsAggregatesRoutesOnDistinctOperatingDates`. |

## Diff Highlights

```tsx
// mobile/src/presentation/views/collector/TodayCollectionsView.tsx
const rtOperatingDate = localStore.getOperatingDateForRoute(rt.id, todayStr);
const rtMetrics = localStore.getDailyRouteMetrics(rtOperatingDate, rt.id);
const rtPatrimonio = rtMetrics.totalAdministrativeCapital || 0;
const rtStreetCapital = rtMetrics.activeCapitalInStreet || 0;
const rtOfficeBase =
  (rtMetrics.cashAvailableInHand || 0) +
  (rtMetrics.collectedDigitalToday || 0) +
  (rtMetrics.paperworkAvailableBalance || 0);
```

## Tests Added or Updated

- `mobile/src/infrastructure/storage/__tests__/multi-route-metrics-and-cards.test.ts` — valida fechas independientes por ruta, cambio `pello -> Galería` sin pisar fecha, ruta vacía estrictamente en `\$0` y suma consolidada `\$30.000` en `Todas las Rutas`.
- `desktop/src/test/java/com/cartera/parity/UnifiedMobileDesktopParityTest.java::multiRouteConsolidatedActiveMetricsAggregatesRoutesOnDistinctOperatingDates` — valida consolidado multi-ruta en `BigDecimal` con 2 rutas en fechas distintas y 1 ruta vacía en `\$0`.

## Local Verification

- Commands run:
  - `cd mobile; npm run test:finance` → exit `0` (incluye `multi-route-metrics-and-cards.test.ts`, `test-ios-webclip.cjs` y `test-react-hooks-order.cjs`).
  - `cd mobile; npm run typecheck` → exit `0`.
  - `cd desktop; .\gradlew.bat test` → exit `0` (`BUILD SUCCESSFUL`).
  - `cd mobile; npm run deploy:web` → exit `0` (`https://cartera-movil--38t2m3gwdd.expo.app` promovido a `https://cartera-movil.expo.app`, bundle `index-5b37452c37025ec3658de38f05a43e2a.js`).
  - `npx eas-cli update` Android (`preview`: `561a40c8-ddf7-42fc-a777-8c01e777f582`, `production`: `eef5167a-04f8-4ae1-b814-42dea2f4c824`) → exit `0`.
  - `cd desktop; .\gradlew.bat buildOtaPatch` + subida a Supabase Storage `desktop-updates` (`kredia-app-1.2.22.jar`, `1,699,362` bytes, SHA-256 `946cf205ec3ca84fc7bdd36f866f48fa436d416399f3b1c54bc799055244515e` + `latest.json`).

## Deviations from Assessment

Se incluyó además el ajuste menor en `DashboardView.java` para etiquetar como `"Próxima jornada hábil"` (en lugar de `"Jornada abierta (pendiente de liquidación)"`) cuando la fecha operativa es posterior a hoy por exclusión de domingos.

## Follow-ups

- Ninguno pendiente; todas las plataformas quedaron alineadas en `web/OTA 1.2.48` y `Desktop v1.2.22`.
