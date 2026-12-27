# Bug Fix: Pantalla en blanco total en Web/iPhone PWA (`https://cartera-movil.expo.app`)

- **Slug**: web-deploy-dist-race-white-screen
- **Fixed**: 2026-12-27
- **Assessment**: ./assessment.md
- **Status**: applied

## Summary

Se ejecutó un export Web limpio y aislado (`mobile/dist` borrado y reconstruido sin `eas-cli update` concurrente) y se promovió a producción en `https://cartera-movil.expo.app` (`deployment ou1htpe027`), restaurando la etiqueta `<script src="/_expo/static/js/web/index-ff499b8648701708a7c12f1bb8ff7511.js" defer></script>` y eliminando los placeholders crudos `%WEB_TITLE%` / `%LANG_ISO_CODE%`. Adicionalmente se incorporó la compuerta obligatoria `mobile/scripts/deploy-web-safe.cjs` (`npm run deploy:web`) para abortar cualquier despliegue Web futuro si `dist/index.html` llega sin bundle o con placeholders sin sustituir.

## Changes

| File | Change | Notes |
|------|--------|-------|
| `mobile/scripts/deploy-web-safe.cjs` | added | Limpia `mobile/dist`, exporta Web, valida `dist/index.html` (sin `%WEB_TITLE%`/`%LANG_ISO_CODE%`, presencia de `<script src="/_expo/static/js/web/*.js">` y bundle en disco `>= 500 KB`) antes de correr `npx eas-cli deploy --prod`; soporta `--verify-only`. |
| `mobile/package.json` | modified | Agregado script `"deploy:web": "node scripts/deploy-web-safe.cjs"`. |
| Producción EAS Hosting (`https://cartera-movil.expo.app`) | deployed | Despliegue limpio `https://cartera-movil--ou1htpe027.expo.app` promovido a `https://cartera-movil.expo.app` con bundle `index-ff499b8648701708a7c12f1bb8ff7511.js` (`4.05 MB`, `web 1.2.47`). |

## Diff Highlights

```js
// mobile/scripts/deploy-web-safe.cjs
if (html.includes('%WEB_TITLE%') || html.includes('%LANG_ISO_CODE%')) {
  throw new Error('ABORT: mobile/dist/index.html contains unsubstituted Expo template placeholders (%WEB_TITLE% / %LANG_ISO_CODE%).');
}
const scriptMatch = html.match(/<script[^>]+src="(\/_expo\/static\/js\/web\/[^"]+\.js)"/);
if (!scriptMatch) {
  throw new Error('ABORT: mobile/dist/index.html is missing the /_expo/static/js/web/*.js <script> tag (white-screen risk).');
}
```

## Tests Added or Updated

- `mobile/scripts/deploy-web-safe.cjs --verify-only` — compuerta automatizada que verifica la integridad de `mobile/dist/index.html` y el peso mínimo (`>= 500 KB`) del bundle JS referenciado antes de cada publicación Web.

## Local Verification

- Commands run:
  - `Remove-Item -Recurse -Force dist; npx expo export --platform web` + verificación HTML + `npx eas-cli deploy --prod` → exit `0` (`VERIFIED_DIST_INDEX_HTML_OK: /_expo/static/js/web/index-ff499b8648701708a7c12f1bb8ff7511.js`, promoted to `https://cartera-movil.expo.app`).
  - `node scripts/deploy-web-safe.cjs --verify-only` → exit `0` (`dist/index.html verified (/_expo/static/js/web/index-ff499b8648701708a7c12f1bb8ff7511.js, 4.05 MB)`).
  - `node scripts/test-react-hooks-order.cjs` → exit `0` (`31 TSX files verified, 0 hook violations`).
- Manual / live checks:
  - `Invoke-WebRequest https://cartera-movil.expo.app/?_cb=...` → HTTP `200`, `2543` bytes, `Has %WEB_TITLE%: False`, `Has %LANG_ISO_CODE%: False`, `<script src="/_expo/static/js/web/index-ff499b8648701708a7c12f1bb8ff7511.js" defer></script>`.
  - `Invoke-WebRequest https://cartera-movil.expo.app/_expo/static/js/web/index-ff499b8648701708a7c12f1bb8ff7511.js` → HTTP `200`, `4,248,056` bytes, contiene `1.2.47` y `Kredia`.
  - Activos PWA (`/manifest.json`, `/apple-touch-icon-180x180.png`, `/icon-192.png`, `/favicon.ico`) → todos HTTP `200`.

## Deviations from Assessment

Ninguna. Se ejecutó exactamente la remediación preferida del assessment.

## Follow-ups

- Utilizar siempre `npm run deploy:web` desde `mobile/` de forma secuencial (nunca en paralelo con `npm run ota:android:preview` / `ota:android:production`), y validar `https://cartera-movil.expo.app/` tras cada publicación.
