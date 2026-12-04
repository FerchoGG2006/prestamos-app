# Bug Fix: Ícono genérico "K" al usar "Agregar a Inicio" en iPhone (Safari iOS)

- **Slug**: `ios-homescreen-icon-missing`
- **Fixed**: 2026-11-30
- **Assessment**: ./assessment.md
- **Status**: applied

## Summary

Se creó la plantilla HTML estática `mobile/public/index.html` con todas las etiquetas `<link rel="apple-touch-icon">`, `<link rel="apple-touch-icon-precomposed">`, `<link rel="manifest">` y metadatos `apple-mobile-web-app-*` con *cache-busting* (`?v=20261130`), se regeneraron los 8 íconos PNG en formato RGB opaco (sin canal alfa) desde el maestro oficial `mobile/assets/icon.png`, se protegió `IosInstallPrompt.tsx` para no sobreescribir los enlaces estáticos y se actualizó el workflow de despliegue y el bundle exportado `mobile/dist`.

## Changes

| File | Change | Notes |
|------|--------|-------|
| `mobile/public/index.html` | added | Plantilla Expo Web estática con `<link rel="apple-touch-icon">` (`180x180`, `167x167`, `152x152`, default y `precomposed`), `<link rel="manifest">` y metadatos `apple-mobile-web-app-*` con `?v=20261130`. |
| `mobile/public/apple-touch-icon.png` | modified | Regenerado desde `mobile/assets/icon.png` como `180x180` PNG RGB opaco (`colorType=2`, sin alfa). |
| `mobile/public/apple-touch-icon-precomposed.png` | added | `180x180` PNG RGB opaco (`colorType=2`). |
| `mobile/public/apple-touch-icon-180x180.png` | added | `180x180` PNG RGB opaco (`colorType=2`). |
| `mobile/public/apple-touch-icon-180x180-precomposed.png` | added | `180x180` PNG RGB opaco (`colorType=2`). |
| `mobile/public/apple-touch-icon-167x167.png` | added | `167x167` PNG RGB opaco (`colorType=2`, iPad Pro). |
| `mobile/public/apple-touch-icon-152x152.png` | added | `152x152` PNG RGB opaco (`colorType=2`, iPad). |
| `mobile/public/icon-192.png` | added | `192x192` PNG RGB opaco (`colorType=2`, PWA). |
| `mobile/public/icon-512.png` | added | `512x512` PNG RGB opaco (`colorType=2`, PWA). |
| `mobile/public/manifest.json` | modified | Declarados `apple-touch-icon-180x180.png`, `icon-192.png` e `icon-512.png` con `?v=20261130`. |
| `mobile/src/presentation/components/IosInstallPrompt.tsx` | modified | Evita sobreescribir etiquetas `<link rel="apple-touch-icon">` y `<link rel="manifest">` ya servidas estáticamente en el `<head>`. |
| `.github/workflows/eas-expo.yml` | modified | Copia `public/*.png` y `public/manifest.json` al directorio de despliegue web en CI. |
| `mobile/scripts/test-ios-webclip.cjs` | added test | Prueba de regresión que valida HTML estático iOS/PWA, existencia, firma PNG, dimensiones y `colorType === 2` (RGB opaco) en los 8 íconos + `manifest.json`. |
| `mobile/scripts/test-finance.cjs` | modified | Registra `test-ios-webclip.cjs` dentro de la suite `npm run test:finance`. |
| `mobile/dist/*` | modified | Re-exportado con `npx expo export -p web`; `dist/index.html` resuelve `<title>Kredia</title>`, conserva los enlaces estáticos e inyecta el script del bundle. |

## Diff Highlights

```html
<!-- mobile/public/index.html -->
<meta name="apple-mobile-web-app-capable" content="yes" />
<meta name="apple-mobile-web-app-status-bar-style" content="default" />
<meta name="apple-mobile-web-app-title" content="Kredia" />
<link rel="manifest" href="/manifest.json?v=20261130" />
<link rel="apple-touch-icon" sizes="180x180" href="/apple-touch-icon-180x180.png?v=20261130" />
<link rel="apple-touch-icon" sizes="167x167" href="/apple-touch-icon-167x167.png?v=20261130" />
<link rel="apple-touch-icon" sizes="152x152" href="/apple-touch-icon-152x152.png?v=20261130" />
<link rel="apple-touch-icon" href="/apple-touch-icon.png?v=20261130" />
<link rel="apple-touch-icon-precomposed" sizes="180x180" href="/apple-touch-icon-180x180-precomposed.png?v=20261130" />
```

## Tests Added or Updated

- `mobile/scripts/test-ios-webclip.cjs` (ejecutado desde `mobile/scripts/test-finance.cjs`) — Verifica que `mobile/public/index.html` contenga los metadatos iOS estáticos, `<link rel="apple-touch-icon" sizes="180x180">`, `<link rel="apple-touch-icon-precomposed">`, `<link rel="manifest">` y `#root`; además valida firma PNG, dimensiones exactas y `colorType === 2` (RGB opaco sin canal alfa) en los 8 íconos y la estructura de `manifest.json`.

## Local Verification

- Commands run:
  - `cd mobile && npm run typecheck` → PASS (exit code 0)
  - `cd mobile && npm run test:finance` → PASS (exit code 0; incluye `✅ test-ios-webclip.cjs: ALL PASSED (static HTML + 8 opaque RGB PNG icons verified)`)
  - `cd mobile && npx expo export -p web` → PASS (exit code 0; generó `mobile/dist/index.html` de 2.5 KB con `<title>Kredia</title>`, enlaces estáticos `apple-touch-icon` y `<script src="/_expo/static/js/web/index-98670457b6dfd4751d1139be077253fb.js" defer></script>`)
- Manual checks:
  - Inspección directa de `mobile/dist/index.html` confirmando sustitución de `%WEB_TITLE%` → `Kredia` e inyección del bundle JS.
  - Listado de `mobile/dist/` confirmando la presencia de los 8 archivos PNG, `manifest.json` y `favicon.ico`.
  - Inspección visual de `mobile/public/apple-touch-icon-180x180.png` confirmando el isotipo oficial de Kredia sin artefactos.

## Deviations from Assessment

- El assessment sugería ubicar la prueba en `mobile/src/core/utils/__tests__/ios-webclip-icon.test.ts`. Se colocó en `mobile/scripts/test-ios-webclip.cjs` (registrada igualmente en `mobile/scripts/test-finance.cjs`) porque `mobile/tsconfig.json` no incluye `@types/node`, evitando errores `TS2591` al usar `node:fs` y `node:assert/strict` durante `npm run typecheck`.

## Follow-ups

- Ejecutar `/speckit-bug-test slug=ios-homescreen-icon-missing`: desplegar `mobile/dist` a producción (`npx eas-cli deploy --prod --non-interactive`) y verificar las cabeceras HTTP, HTML estático y bytes PNG en vivo desde `https://cartera-movil.expo.app`.
