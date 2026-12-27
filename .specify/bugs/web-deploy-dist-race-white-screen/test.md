# Bug Verification: Pantalla en blanco total en Web/iPhone PWA (`https://cartera-movil.expo.app`)

- **Slug**: web-deploy-dist-race-white-screen
- **Tested**: 2026-12-27
- **Assessment**: ./assessment.md
- **Fix**: ./fix.md
- **Result**: verified

## Summary

El síntoma original (HTML sin `<script>` y con placeholders `%WEB_TITLE%` / `%LANG_ISO_CODE%` provocando pantalla en blanco) dejó de reproducirse en producción (`https://cartera-movil.expo.app`). Tanto la página raíz como el bundle JS `web 1.2.47` (`4.05 MB`) y los activos PWA responden HTTP `200`, y todas las suites locales (`deploy-web-safe.cjs`, `test:finance`, `test-react-hooks-order.cjs` y `typecheck`) pasaron sin errores.

## Checks Performed

| Check | Command / Action | Result | Notes |
|-------|------------------|--------|-------|
| Reproduction (post-fix) | `Invoke-WebRequest https://cartera-movil.expo.app/?_cb=...` | pass | HTTP `200`, `2543` bytes, `Cache-Control: must-revalidate, private, max-age=0`, `Has %WEB_TITLE%: False`, `Has %LANG_ISO_CODE%: False`, incluye `<script src="/_expo/static/js/web/index-ff499b8648701708a7c12f1bb8ff7511.js" defer></script>`. |
| Live JS bundle | `Invoke-WebRequest https://cartera-movil.expo.app/_expo/static/js/web/index-ff499b8648701708a7c12f1bb8ff7511.js` | pass | HTTP `200`, `4,248,056` bytes (`4.05 MB`), contiene versión `1.2.47` y `Kredia`. |
| Live PWA assets | `Invoke-WebRequest` sobre `/manifest.json`, `/apple-touch-icon-180x180.png`, `/icon-192.png`, `/favicon.ico` | pass | Todos HTTP `200` con tamaños y `Content-Type` correctos. |
| New guard check | `cd mobile; node scripts/deploy-web-safe.cjs --verify-only` | pass | Exit `0` (`dist/index.html verified`). |
| Regression suite | `cd mobile; npm run test:finance` | pass | Exit `0` (todas las suites financieras, sync 103/103, Spec 025, Spec 026, WebClip y 31 archivos TSX de hooks aprobados). |
| Type-check | `cd mobile; npm run typecheck` | pass | Exit `0` (`tsc --noEmit` limpio). |

## Output Excerpts

```text
=== 1. LIVE PRODUCTION HTML CHECK ===
StatusCode: 200 | Length: 2543
Has %WEB_TITLE%: False | Has %LANG_ISO_CODE%: False
Matched script tag: True | src=/_expo/static/js/web/index-ff499b8648701708a7c12f1bb8ff7511.js
Cache-Control: must-revalidate, private, max-age=0
Last-Modified: Sun, 27 Dec 2026 15:27:45 GMT

=== 2. LIVE JS BUNDLE CHECK ===
Bundle StatusCode: 200 | Bytes: 4248056
Contains 1.2.47: True | Contains Kredia: True

=== 3. PWA STATIC ASSETS CHECK ===
Asset /manifest.json -> HTTP 200 (627 bytes, application/json)
Asset /apple-touch-icon-180x180.png -> HTTP 200 (5398 bytes, image/png)
Asset /icon-192.png -> HTTP 200 (6009 bytes, image/png)
Asset /favicon.ico -> HTTP 200 (14510 bytes, image/vnd.microsoft.icon)

=== 4. LOCAL GUARDS, REGRESSION & TYPECHECK ===
✅ deploy-web-safe.cjs: dist/index.html verified (/_expo/static/js/web/index-ff499b8648701708a7c12f1bb8ff7511.js, 4.05 MB)
PASS cloud-sync-safety.test.ts (103/103 assertions)
✅ test-ios-webclip.cjs: ALL PASSED (static HTML + 8 opaque RGB PNG icons verified)
✅ test-react-hooks-order.cjs: ALL PASSED (31 TSX files verified, 0 hook violations)
tsc --noEmit -> exit 0
```

## Residual Risks

- Si un dispositivo iPhone dejó la app abierta en memoria con la versión en blanco anterior, el usuario debe cerrarla completamente (deslizar hacia arriba desde el selector de apps) y volver a abrirla (o recargar Safari) para que iOS revalide `index.html` (`max-age=0`). No existe pérdida de datos locales ni remotos.
- Para futuros lanzamientos, se debe ejecutar `npm run deploy:web` siempre de forma secuencial respecto a `eas-cli update` (nunca en paralelo sobre `mobile/dist/`).

## Recommendation

Close the bug — verified end-to-end in live production (`https://cartera-movil.expo.app`) and protected against recurrence by `mobile/scripts/deploy-web-safe.cjs`.
