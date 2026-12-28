# Bug Verification: Valores duplicados o en cero en tarjetas "Rutas y cobradores" y `Cobrado hoy` en `$0` al consolidar rutas con jornadas distintas

- **Slug**: multi-route-cards-and-consolidated-collection
- **Tested**: 2026-12-27
- **Assessment**: ./assessment.md
- **Fix**: ./fix.md
- **Result**: verified

## Summary

Todas las causas raíz (duplicación de montos en `Rutas y cobradores`, herencia de fecha al cambiar de ruta y pérdida de `Cobrado hoy` en `Todas las Rutas` entre jornadas distintas) quedaron eliminadas y cubiertas por pruebas unitarias en Móvil y Desktop. Todas las plataformas (`Web 1.2.48`, `Android OTA 1.2.48` en `preview`/`production` y `Desktop OTA v1.2.22`) fueron publicadas y verificadas en vivo.

## Checks Performed

| Check | Command / Action | Result | Notes |
|-------|------------------|--------|-------|
| Mobile multi-route + regression suite | `cd mobile; npm run test:finance` | pass | Exit `0` (`multi-route-metrics-and-cards.test.ts`, 103/103 sync, Spec 025, Spec 026, WebClip, 31 TSX files hooks check). |
| Mobile TypeScript type-check | `cd mobile; npm run typecheck` | pass | Exit `0` (`tsc --noEmit`). |
| Desktop full Gradle test suite | `cd desktop; .\gradlew.bat test` | pass | Exit `0` (`BUILD SUCCESSFUL`, incluye `multiRouteConsolidatedActiveMetricsAggregatesRoutesOnDistinctOperatingDates`). |
| Live Web `1.2.48` verification | `Invoke-WebRequest https://cartera-movil.expo.app/` + JS bundle | pass | HTTP `200`, sin `%WEB_TITLE%`, `<script src="/_expo/static/js/web/index-5b37452c37025ec3658de38f05a43e2a.js">`, bundle `4,252,026` bytes con `1.2.48` intacto tras publicar Android OTA. |
| Android EAS OTA `1.2.48` | `eas-cli update` (`preview` + `production`) | pass | `preview` (`561a40c8-ddf7-42fc-a777-8c01e777f582`) y `production` (`eef5167a-04f8-4ae1-b814-42dea2f4c824`) publicados (`runtimeVersion: 1.2.2`). |
| Live Desktop OTA `v1.2.22` | `Invoke-WebRequest` sobre `latest.json` + `HEAD kredia-app-1.2.22.jar` | pass | `latest.json` HTTP `200` (`1.2.22`, SHA-256 verificado) y `kredia-app-1.2.22.jar` HTTP `200` (`1,699,362` bytes). |

## Output Excerpts

```text
✅ multi-route-metrics-and-cards.test.ts: ALL PASSED (per-route isolation + cross-date consolidated totals)
✅ test-ios-webclip.cjs: ALL PASSED (static HTML + 8 opaque RGB PNG icons verified)
✅ test-react-hooks-order.cjs: ALL PASSED (31 TSX files verified, 0 hook violations)
MOBILE_TESTS_EXIT=0

BUILD SUCCESSFUL in 1m 54s
DESKTOP_ALL_TESTS_EXIT=0

Live HTML Status: 200 | Length: 2543 | Has %WEB_TITLE%: False | Has %LANG_ISO_CODE%: False
Script src: /_expo/static/js/web/index-5b37452c37025ec3658de38f05a43e2a.js
Bundle Status: 200 | Bytes: 4252026 | Contains 1.2.48: True

Desktop OTA latest.json -> HTTP 200 (latest_version: "1.2.22", core_jar_size_bytes: 1699362)
```

## Residual Risks

- Si el usuario ya había entrado a `pello` antes de actualizar y regresó a `Galería`, la app en la versión `1.2.48` volverá a leer la fecha operativa de cada ruta de forma independiente y consolidará `Cobrado hoy` automáticamente al sincronizar/recargar.

## Recommendation

Close the bug — verified end-to-end across Mobile (`1.2.48`) and Desktop (`v1.2.22`) with automated tests and live production endpoint checks.
