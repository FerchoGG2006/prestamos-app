# Bug Assessment: Pantalla en blanco total en Web/iPhone PWA (`https://cartera-movil.expo.app`)

- **Slug**: web-deploy-dist-race-white-screen
- **Created**: 2026-12-27
- **Source**: Captura directa del usuario en iPhone (10:24 AM): pantalla completamente blanca sin interfaz al abrir `https://cartera-movil.expo.app`.
- **Verdict**: valid
- **Severity**: critical

## Report (verbatim or summarized)

> "la app me sale así, arréglalo para todos" (pantalla completamente en blanco en iPhone PWA tras actualizar a `web 1.2.47`).

## Symptom

Al abrir `https://cartera-movil.expo.app` (Web / iPhone PWA), el navegador recibe HTTP `200` pero muestra una pantalla 100% blanca sin cargar ningún código de React ni la interfaz de Kredia.

## Reproduction

1. Descargar `https://cartera-movil.expo.app/` en `2026-12-27 10:25 AM`:
   - El HTML devuelto contenía `<html lang="%LANG_ISO_CODE%">`, `<title>%WEB_TITLE%</title>` y `<div id="root"></div></body></html>` **sin etiqueta `<script src="/_expo/static/js/web/index-*.js">`**.
2. Causa del HTML corrupto:
   - En el despliegue de `1.2.47` (`10:05 AM`), se ejecutaron **en paralelo** `npx expo export --platform web` + `npx eas-cli deploy --prod` y `npx eas-cli update --platform android` compartiendo el mismo directorio `mobile/dist/`.
   - El proceso paralelo de `eas-cli update --platform android` sobrescribió `mobile/dist/index.html` con la plantilla cruda de `mobile/public/index.html` (sin sustituir `%WEB_TITLE%` ni inyectar `<script>`) justo antes de que `eas-cli deploy --prod` subiera `mobile/dist/` a producción.

## Suspected Code Paths

- Proceso de despliegue concurrente sobre `mobile/dist/` (`expo export --platform web` + `eas-cli update` simultáneos).
- Ausencia de una compuerta previa a `eas-cli deploy --prod` que valide la presencia del `<script src="/_expo/static/js/web/*.js">` y la ausencia de placeholders `%WEB_TITLE%` / `%LANG_ISO_CODE%` en `mobile/dist/index.html`.

## Root Cause Hypothesis

**Confianza: alta (100% verificada inspeccionando el HTML en vivo de `https://cartera-movil.expo.app/`).**
La condición de carrera sobre `mobile/dist/` provocó que `eas-cli deploy --prod` publicara un `index.html` sin etiqueta `<script>`, dejando en blanco a todos los usuarios Web/iPhone PWA.

## Proposed Remediation

**Preferred**:
1. Ejecutar de inmediato un export Web limpio y aislado (`Remove-Item dist` → `npx expo export --platform web`), verificar que `dist/index.html` contenga el `<script src="/_expo/static/js/web/*.js">` y cero placeholders, y republicar en `https://cartera-movil.expo.app`.
2. Verificar post-despliegue con petición HTTP en vivo que tanto `https://cartera-movil.expo.app/` como el bundle `/_expo/static/js/web/*.js` referenciado respondan HTTP `200` y contengan `OTA_PATCH_VERSION` `1.2.47`.
3. Añadir `mobile/scripts/deploy-web-safe.cjs` (`npm run deploy:web`) como compuerta obligatoria para impedir volver a publicar un `dist/index.html` corrupto o incompleto.

**Files likely to change**:
- `mobile/scripts/deploy-web-safe.cjs`
- `mobile/package.json`

## Risks & Considerations

- Los teléfonos que alcanzaron a abrir la versión en blanco tienen `index.html` sin JS en caché de Safari/WebClip: al cerrar y volver a abrir la app (o deslizar hacia abajo / recargar la página), iOS descarga el nuevo `index.html` reparado inmediatamente sin perder ningún dato local (`localStorage` intacto).
