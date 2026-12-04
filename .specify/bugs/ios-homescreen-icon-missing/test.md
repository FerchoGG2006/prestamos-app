# Bug Verification: Ícono genérico "K" al usar "Agregar a Inicio" en iPhone (Safari iOS)

- **Slug**: `ios-homescreen-icon-missing`
- **Tested**: 2026-11-30
- **Assessment**: ./assessment.md
- **Fix**: ./fix.md
- **Result**: partial

## Summary

Las tres causas raíz técnicas reproducidas en el assessment quedaron completamente resueltas y verificadas en producción (`https://cartera-movil.expo.app`, despliegue `https://cartera-movil--b1d6juroxl.expo.app`) sin regresiones en `typecheck` ni en la suite `test:finance`. Se marca como `partial` únicamente porque el paso 4 de la reproducción (validación visual en un iPhone físico tras eliminar el acceso directo anterior en caché de Safari) requiere confirmación directa del usuario en su dispositivo.

## Checks Performed

| Check | Command / Action | Result | Notes |
|-------|------------------|--------|-------|
| Reproduction step 1 (live static HTML `<head>`) | `fetch("https://cartera-movil.expo.app/")` | pass | `HTTP 200 text/html` (2541 B) contiene `<title>Kredia</title>`, `apple-mobile-web-app-capable=yes`, `apple-mobile-web-app-title=Kredia`, `<link rel="manifest" href="/manifest.json?v=20261130">` y todas las etiquetas estáticas `<link rel="apple-touch-icon">` y `apple-touch-icon-precomposed` (`180x180`, `167x167`, `152x152`, default). |
| Reproduction step 2 (live `/apple-touch-icon-180x180.png` & variants) | `fetch(...)` en las 8 rutas PNG (+ `?v=20261130`) en `https://cartera-movil.expo.app` | pass | Todas devuelven `HTTP 200 image/png` (antes devolvía `200 text/html` por fallback SPA) con firma PNG válida (`89504e470d0a1a0a`). |
| Reproduction step 3 (opaque RGB `colorType=2`, dimensions) | Validación binaria IHDR en vivo y local (`mobile/scripts/test-ios-webclip.cjs`) | pass | Todos los íconos (`180x180`, `167x167`, `152x152`, `192x192`, `512x512`) son PNG RGB opaco (`colorType=2`, sin canal alfa). |
| Reproduction step 4 (physical iPhone Safari WebClip visual check) | Confirmación visual en iPhone físico (Compartir → Agregar a inicio) | not-run | Sin acceso a hardware iPhone físico desde este entorno Windows; requiere comprobación en el teléfono del usuario. |
| New / updated tests | `cd mobile && node scripts/test-ios-webclip.cjs` (vía `npm run test:finance`) | pass | `✅ test-ios-webclip.cjs: ALL PASSED (static HTML + 8 opaque RGB PNG icons verified)` |
| Regression suite | `cd mobile && npm run test:finance` | pass | 100% de suites financieras, renovación (127 escenarios / 1632 aserciones), sync, comprobantes, Tier-1 y WebClip aprobadas. |
| Lint / type-check | `cd mobile && npm run typecheck` | pass | `tsc --noEmit` exit code 0. |
| Production deploy & bundle integrity | `cd mobile && npx expo export -p web && npx eas-cli deploy --prod --non-interactive` | pass | Promovido a `https://cartera-movil.expo.app`; `<script src="/_expo/static/js/web/index-98670457b6dfd4751d1139be077253fb.js" defer></script>` presente y `GET /manifest.json?v=20261130` devuelve `200 application/json` con 3 tamaños (`180x180`, `192x192`, `512x512`). |

## Output Excerpts

```text
✅ fintech-tier1-hardening.test.ts: ALL PASSED
✅ test-ios-webclip.cjs: ALL PASSED (static HTML + 8 opaque RGB PNG icons verified)

Promoted deployment to production
Production URL  https://cartera-movil.expo.app

GET / -> 200 text/html len=2541
OK /apple-touch-icon.png -> 200 image/png 180x180 colorType=2 bytes=5398
OK /apple-touch-icon-precomposed.png -> 200 image/png 180x180 colorType=2 bytes=5398
OK /apple-touch-icon-180x180.png -> 200 image/png 180x180 colorType=2 bytes=5398
OK /apple-touch-icon-180x180.png?v=20261130 -> 200 image/png 180x180 colorType=2 bytes=5398
OK /apple-touch-icon-180x180-precomposed.png -> 200 image/png 180x180 colorType=2 bytes=5398
OK /apple-touch-icon-167x167.png -> 200 image/png 167x167 colorType=2 bytes=4905
OK /apple-touch-icon-152x152.png -> 200 image/png 152x152 colorType=2 bytes=4378
OK /icon-192.png -> 200 image/png 192x192 colorType=2 bytes=6009
OK /icon-512.png -> 200 image/png 512x512 colorType=2 bytes=26403
GET /manifest.json -> 200 application/json icons=3
LIVE VERIFICATION PASSED 100%
```

## Residual Risks

- iOS Safari/SpringBoard almacena en caché los íconos WebClip previamente creados: si el usuario conserva el ícono viejo en su pantalla de inicio, debe eliminarlo, recargar `https://cartera-movil.expo.app` en Safari y volver a tocar **Compartir → Agregar a inicio**.
- El ícono desplegado usa el isotipo oficial aprobado de Kredia (`mobile/assets/icon.png`: la "K" curva estilizada sobre fondo blanco). Si el usuario prefiere otro arte en el mosaico cuadrado (por ejemplo, fondo oscuro o el logotipo completo horizontal "Kredia" dentro del ícono), requerirá regenerar los PNG desde un nuevo arte maestro.

## Recommendation

Confirmar visualmente en el iPhone físico (eliminando el acceso directo previo, recargando `https://cartera-movil.expo.app` en Safari y volviendo a usar **Agregar a inicio**). Si el logotipo de Kredia aparece correctamente, el bug puede cerrarse definitivamente.
