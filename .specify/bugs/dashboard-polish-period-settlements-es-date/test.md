# Bug Verification: Selector de período interactivo, tarjeta `Liquidaciones` real en Móvil y fechas en español en Desktop

- **Slug**: dashboard-polish-period-settlements-es-date
- **Tested**: 2026-12-28
- **Assessment**: ./assessment.md
- **Fix**: ./fix.md
- **Result**: verified

## Summary

El selector de período (`Hoy / Ayer / 7 días / Este mes / Histórico`) y el conteo real + acceso directo de `Liquidaciones` en el Inicio de Móvil (`1.2.49`), junto con el formateador de fechas en español `SpanishDateFormat` en Desktop (`v1.2.23`), aprobaron todas las pruebas automatizadas y fueron publicados y verificados en vivo en las 3 plataformas (Web/iPhone, Android OTA y Desktop OTA).

## Checks Performed

| Check | Command / Action | Result | Notes |
|-------|------------------|--------|-------|
| Mobile tests + hooks + typecheck | `cd mobile; npm run test:finance && npm run typecheck` | pass | Exit `0` (`multi-route-metrics-and-cards.test.ts` ampliado con período y liquidaciones pendientes + 31 TSX hooks + `tsc --noEmit`). |
| Desktop full tests + OTA build | `cd desktop; .\gradlew.bat test buildOtaPatch` | pass | Exit `0` (`BUILD SUCCESSFUL`, incluye `SpanishDateFormatTest` bajo `Locale.ENGLISH`). |
| Live Web `1.2.49` | `Invoke-WebRequest https://cartera-movil.expo.app/` + JS bundle | pass | HTTP `200`, sin placeholders, bundle `index-30dc75741a2a90bc12e977b736a06bd2.js` (`4,254,285` bytes) con `1.2.49`. |
| Android EAS OTA `1.2.49` | `eas-cli update` (`preview` + `production`) | pass | `preview` (`801a10cd-b1f4-4078-9150-1e43b01a9063`) y `production` (`9ec26ed4-e933-48cb-8ef7-993766bfb3dd`) publicados (`runtimeVersion: 1.2.2`). |
| Live Desktop OTA `v1.2.23` | `Invoke-WebRequest latest.json` + `HEAD kredia-app-1.2.23.jar` | pass | `latest.json` HTTP `200` (`1.2.23`, SHA-256 `e3ccc12e7c7b162443afe7d2d09cf6a485d0549b11fdc672cdacff0f631e6b05`) y JAR HTTP `200` (`1,700,436` bytes). |

## Output Excerpts

```text
✅ multi-route-metrics-and-cards.test.ts: ALL PASSED (per-route isolation + cross-date consolidated totals + period/settlements summary)
✅ test-react-hooks-order.cjs: ALL PASSED (31 TSX files verified, 0 hook violations)
MOBILE_SUITE_EXIT=0

BUILD SUCCESSFUL in 1m 49s
DESKTOP_SUITE_OTA_EXIT=0

WEB_LIVE_OK: HTTP 200 | Script=/_expo/static/js/web/index-30dc75741a2a90bc12e977b736a06bd2.js (4254285B) | v1.2.49=True
DESKTOP OTA LIVE: HTTP 200 | version=1.2.23 | JAR HTTP 200 (1700436B)
ANDROID_OTA_1249_EXIT=0 (preview 801a10cd / production 9ec26ed4)
```

## Residual Risks

- Ninguno conocido; en Desktop Windows la fecha ya no depende del módulo `jdk.localedata` de `jlink`.

## Recommendation

Close the bug — verified end-to-end across Web (`1.2.49`), Android OTA (`1.2.49`) and Desktop OTA (`v1.2.23`).
