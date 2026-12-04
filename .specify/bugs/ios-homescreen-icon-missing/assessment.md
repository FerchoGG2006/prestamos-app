# Bug Assessment: Ícono genérico "K" al usar "Agregar a Inicio" en iPhone (Safari iOS)

- **Slug**: `ios-homescreen-icon-missing`
- **Created**: 2026-11-30
- **Source**: Reporte directo del usuario ("cuando pongo en 'Agregar a Inicio' en mi iPhone no aparece el logo de Kredia, sino que aparece una K normal, no me sirve eso")
- **Verdict**: valid
- **Severity**: high

## Report (verbatim)

> "cuando pongo en "Agregar a Inicio" en mi iPhone no aparece el logo de Kredia, sino que aparece una K normal, no me sirve eso"

## Symptom

Al abrir la app web de Kredia (`https://cartera-movil.expo.app` o servidor local iOS) en Safari de iPhone y tocar **Compartir -> Agregar a pantalla de inicio**, iOS muestra un ícono de respaldo genérico del sistema (una letra **"K"** plana generada desde `<title>Kredia</title>`) en lugar del logotipo oficial aprobado de Kredia (`mobile/assets/icon.png`).

## Reproduction

1. Inspeccionar el HTML inicial servido por `https://cartera-movil.expo.app`: el `<head>` solo contiene `<title>Kredia</title>` y `<link rel="icon" href="/favicon.ico"/>`, sin ninguna etiqueta `<link rel="apple-touch-icon">` ni `<link rel="manifest">`.
2. Solicitar `https://cartera-movil.expo.app/apple-touch-icon-180x180.png`: el servidor responde `HTTP 200 OK` con `Content-Type: text/html` (fallback SPA), no `image/png`.
3. Inspeccionar `mobile/public/apple-touch-icon.png`: es un PNG de `512x512` en modo `RGBA` (`colorType: 6`), no un PNG opaco `RGB` de `180x180` según especificación de Apple para WebClips iOS.
4. En Safari de iPhone, al tocar **Compartir -> Agregar a pantalla de inicio**, WebClip/SpringBoard no encuentra `<link rel="apple-touch-icon">` en el HTML estático y recibe HTML al sondear `/apple-touch-icon-180x180.png`, generando una "K" genérica.

## Suspected Code Paths

- `mobile/public/index.html` — **No existe**; por lo tanto `expo export -p web` (`webTemplate.js`) cae al template genérico de Expo que omite `<link rel="apple-touch-icon">`, `<link rel="manifest">` y `<meta name="apple-mobile-web-app-*">`.
- `mobile/src/presentation/components/IosInstallPrompt.tsx:22-54` — Intenta inyectar `<link rel="apple-touch-icon" href="/apple-touch-icon.png">` únicamente vía JavaScript en `useEffect`, lo cual Safari iOS ignora al leer el documento HTML estático para crear WebClips.
- `mobile/public/apple-touch-icon.png` — Único tamaño (`512x512 RGBA`); faltan `apple-touch-icon-180x180.png`, `apple-touch-icon-180x180-precomposed.png`, `apple-touch-icon-precomposed.png`, `167x167` y `152x152` en PNG opaco RGB (sin canal alfa).
- `mobile/public/manifest.json` — Solo referencia `/apple-touch-icon.png` con `sizes: "512x512"`.
- `.github/workflows/eas-expo.yml` — Solo copiaba `apple-touch-icon.png` y `manifest.json` explícitamente.

## Root Cause Hypothesis

**Confianza: alta.** Existen tres fallas acumulativas: (1) falta `mobile/public/index.html`, provocando que el HTML estático servido por Expo/EAS Hosting carezca totalmente de `<link rel="apple-touch-icon">` y metadatos `apple-mobile-web-app-*`; (2) al no hallar la etiqueta estática, Safari sondea `/apple-touch-icon-180x180-precomposed.png` y `/apple-touch-icon-180x180.png`, donde el enrutamiento SPA de EAS Hosting devuelve `HTTP 200 text/html` en vez de `image/png`, obligando a iOS a generar el monograma genérico "K" del `<title>`; y (3) el archivo existente `apple-touch-icon.png` es `512x512 RGBA` en lugar de `180x180 RGB` opaco sin canal alfa.

## Proposed Remediation

**Preferred**:
1. Crear `mobile/public/index.html` basado en la plantilla oficial de Expo (`%LANG_ISO_CODE%`, `%WEB_TITLE%`, `#root`) incluyendo de forma **estática en el `<head>`** todas las etiquetas `apple-touch-icon` con *cache-busting* (`?v=20261130`), `apple-touch-icon-precomposed`, `manifest.json` y metadatos `apple-mobile-web-app-capable` / `apple-mobile-web-app-title`.
2. Generar desde el maestro oficial `mobile/assets/icon.png` (`1024x1024 RGB`) todos los archivos PNG **100% opacos RGB (sin canal alfa)** en `mobile/public/`:
   - `apple-touch-icon.png` (`180x180`)
   - `apple-touch-icon-precomposed.png` (`180x180`)
   - `apple-touch-icon-180x180.png` (`180x180`)
   - `apple-touch-icon-180x180-precomposed.png` (`180x180`)
   - `apple-touch-icon-167x167.png` (`167x167`)
   - `apple-touch-icon-152x152.png` (`152x152`)
   - `icon-192.png` (`192x192`)
   - `icon-512.png` (`512x512`)
3. Actualizar `mobile/public/manifest.json` para declarar `icon-192.png`, `icon-512.png` y `apple-touch-icon-180x180.png`.
4. Ajustar `mobile/src/presentation/components/IosInstallPrompt.tsx` para respetar las etiquetas `<link rel="apple-touch-icon">` estáticas ya presentes en el HTML (no sobreescribir su `href` versionado).
5. Actualizar `.github/workflows/eas-expo.yml` para asegurar que todos los íconos `public/*.png` y `manifest.json` acompañen el despliegue web.
6. Re-exportar `npx expo export -p web`, desplegar a `https://cartera-movil.expo.app` (`npx eas-cli deploy --prod`) y verificar por HTTP que el HTML estático incluye las etiquetas `apple-touch-icon` y que todas las URLs devuelven `200 image/png` con `colorType: 2` (RGB opaco).

**Files likely to change**:
- `mobile/public/index.html` (nuevo)
- `mobile/public/apple-touch-icon*.png`, `mobile/public/icon-192.png`, `mobile/public/icon-512.png`
- `mobile/public/manifest.json`
- `mobile/src/presentation/components/IosInstallPrompt.tsx`
- `.github/workflows/eas-expo.yml`
- `mobile/src/core/utils/__tests__/ios-webclip-icon.test.ts` (nuevo test automatizado de regresión)

**Tests to add or update**:
- Test automatizado en `mobile/src/core/utils/__tests__/ios-webclip-icon.test.ts` (registrado en `mobile/scripts/test-finance.cjs`) que verifica que `mobile/public/index.html` contiene las etiquetas estáticas `apple-touch-icon` (`180x180`), `manifest.json` y `apple-mobile-web-app-capable`, y que cada PNG referenciado existe, tiene dimensiones exactas y es PNG RGB opaco (`colorType === 2`, sin transparencia).

## Risks & Considerations

- iOS Safari cachea agresivamente los íconos de pantalla de inicio; usar query string versionado (`?v=20261130`) en `index.html` fuerza a Safari a descargar el nuevo ícono en lugar de reutilizar el fallback en caché. Si el usuario ya había guardado un acceso directo viejo, deberá eliminarlo y volver a agregarlo tras recargar la página.
- Verificar que `npx expo export -p web` inyecte correctamente el `<script src="/_expo/static/js/web/index-....js" defer></script>` dentro de `mobile/dist/index.html` al usar `mobile/public/index.html` como plantilla.
