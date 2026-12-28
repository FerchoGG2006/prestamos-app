# Bug Fix: Selector de período interactivo, tarjeta `Liquidaciones` real en Móvil y fechas en español en Desktop

- **Slug**: dashboard-polish-period-settlements-es-date
- **Fixed**: 2026-12-28
- **Assessment**: ./assessment.md
- **Status**: applied

## Summary

Se activó el selector de período (`Hoy / Ayer / 7 días / Este mes / Histórico`) y el cálculo real de liquidaciones pendientes (con acción directa para liquidar) en el Inicio de Administrador de Móvil (`1.2.49`), y se implementó `SpanishDateFormat` en Desktop (`v1.2.23`) para formatear siempre las fechas en español sin depender de `jdk.localedata`.

## Changes

| File | Change | Notes |
|------|--------|-------|
| `mobile/src/infrastructure/storage/local-store.ts` | modified | Añadidos `getCollectedSummaryForPeriod(period, referenceDateStr, routeIdFilter)` (paridad 1:1 con Desktop) y `getPendingSettlementsSummary(fallbackTodayStr, routeIdFilter)`. |
| `mobile/src/presentation/views/collector/TodayCollectionsView.tsx` | modified | Montado `renderSummaryFilterModal()` dentro de `renderAdminGeneralDashboard()`, convertido `datePickerPill` en `TouchableOpacity` dinámico (`{summaryFilterLabel}`), conectado `Cobrado` al período elegido y convertida la tarjeta `Liquidaciones` en `TouchableOpacity` con conteo real de rutas con movimientos sin liquidar y acceso directo a `Liquidar caja`. |
| `mobile/src/presentation/utils/appUpdates.ts` | modified | Incremento de `OTA_PATCH_VERSION` a `1.2.49` (`2026-12-28`). |
| `mobile/src/infrastructure/storage/__tests__/multi-route-metrics-and-cards.test.ts` | modified | Añadidas aserciones de `getCollectedSummaryForPeriod` (`TODAY`, `WEEK`, `MONTH`, `ALL`) y `getPendingSettlementsSummary`. |
| `desktop/src/main/java/com/cartera/ui/util/SpanishDateFormat.java` | added | Formateador puro de días y meses en español (`Lunes, 28 de diciembre de 2026` / `Lunes 28/12/2026`) inmune a imágenes `jlink` sin `jdk.localedata`. |
| `desktop/src/main/java/com/cartera/ui/views/DashboardView.java` | modified | Reemplazado `DateTimeFormatter` por `SpanishDateFormat.formatFullDate(...)`. |
| `desktop/src/main/java/com/cartera/ui/views/TodayCollectionsView.java` | modified | Reemplazado `DateTimeFormatter` por `SpanishDateFormat.formatDayAndShortDate(...)`. |
| `desktop/src/main/java/com/cartera/infrastructure/version/AppVersion.java` | modified | Incremento de `CURRENT` a `1.2.23`. |
| `desktop/src/test/java/com/cartera/ui/SpanishDateFormatTest.java` | added | Prueba JUnit forzando `Locale.ENGLISH` por defecto en la JVM para confirmar salida 100% en español. |

## Tests Added or Updated

- `mobile/src/infrastructure/storage/__tests__/multi-route-metrics-and-cards.test.ts` — valida recaudo por período y conteo real de liquidaciones pendientes por ruta y consolidado.
- `desktop/src/test/java/com/cartera/ui/SpanishDateFormatTest.java` — valida formateo en español bajo `Locale.ENGLISH`.

## Local Verification

- `cd mobile; npm run test:finance && npm run typecheck` → exit `0` (incluye 31 archivos TSX de hooks sin violaciones).
- `cd desktop; .\gradlew.bat test buildOtaPatch` → exit `0` (`BUILD SUCCESSFUL`, `kredia-app-1.2.23.jar`, `1,700,436` bytes, SHA-256 `e3ccc12e7c7b162443afe7d2d09cf6a485d0549b11fdc672cdacff0f631e6b05`).
- `https://cartera-movil.expo.app` (`web 1.2.49`) → HTTP `200`, bundle `index-30dc75741a2a90bc12e977b736a06bd2.js` (`4,254,285` bytes).
- Supabase Storage `desktop-updates` (`v1.2.23`) → `latest.json` HTTP `200` + `kredia-app-1.2.23.jar` HTTP `200` (`1,700,436` bytes).

## Deviations from Assessment

Ninguna.

## Follow-ups

- Verificar finalización de Android EAS OTA `1.2.49` (`preview` y `production`) y registrar en `test.md`.
