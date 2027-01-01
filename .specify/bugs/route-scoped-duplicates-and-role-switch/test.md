# Bug Verification: Aislamiento de duplicados por ruta y cambio de rol Admin → Cobrador respetando ruta activa

- **Slug**: route-scoped-duplicates-and-role-switch
- **Tested**: 2026-12-30
- **Assessment**: ./assessment.md
- **Fix**: ./fix.md
- **Result**: verified

## Summary

Todas las pruebas automatizadas de Móvil (`typecheck`, suites financieras, `route-isolation-and-role-switch.test.ts` y orden de hooks React) y Escritorio JavaFX (migración Flyway `V8` desde cero y upgrade `V7 -> V8` con FK activas, `CustomerPerRouteUniquenessTest`, `Phase3OperationalRemediationTest` y `DesktopCloudSyncServiceTest`) pasaron correctamente. La verificación visual interactiva en un dispositivo móvil físico no se ejecutó desde terminal.

## Checks Performed

| Check | Command / Action | Result | Notes |
|-------|------------------|--------|-------|
| Reproduction (automated, mobile) | `npm run test:finance` (`route-isolation-and-role-switch.test.ts`) | pass | Ruta 2 no ve sugerencias de Ruta 1; misma cédula permitida en Ruta 2 y rechazada en Ruta 1; cobrador de Ruta 2 bloqueado de desembolsar a cliente de Ruta 1; `Admin -> Cobrador` conserva `rt-2` y desde `ALL` pide elegir ruta. |
| Reproduction (automated, desktop + Flyway V8) | `.\gradlew.bat :desktop:test --tests "com.cartera.customers.application.CustomerPerRouteUniquenessTest"` | pass | `BUILD SUCCESSFUL` (exit 0); upgrade `V7 -> V8` preserva clientes y préstamos con `PRAGMA foreign_key_check` vacío y permite misma cédula en rutas distintas. |
| Regression suite (mobile) | `npm run test:finance` | pass | Todas las suites de finanzas, sync, comprobantes, multi-ruta, iOS webclip y `test-react-hooks-order.cjs` (31 TSX) en verde. |
| Regression suite (desktop) | `.\gradlew.bat :desktop:test --tests "...Phase3OperationalRemediationTest" --tests "...DesktopCloudSyncServiceTest"` | pass | Todos los métodos de prueba de ambas suites pasaron en la corrida previa sin cambios posteriores en código de producción. |
| Type-check (mobile) | `npm run typecheck` | pass | Exit 0, sin errores TypeScript. |
| Live Web `1.2.50` | `npm run deploy:web` + `Invoke-WebRequest https://cartera-movil.expo.app/` | pass | HTTP `200`, `Placeholders=False`, bundle `/_expo/static/js/web/index-c004b62140a7573df27ecc579f9e2b4a.js` (`4,256,892` B), `v1.2.50=True`. |
| Android EAS OTA `1.2.50` | `eas-cli update` (`preview` + `production`) | pass | `preview` (`af6fcc74-9f0d-4249-b9c6-15f6c0ec0ba2`, Android `01a2c6fb-5f87-7800-967b-411a1777c46c`) y `production` (`fd6bd1e2-d877-4cdc-833b-efc161bf9ebf`, Android `01a2c6fc-c029-7fb0-9341-1dac0b6cad96`), `runtimeVersion: 1.2.2`. |
| Desktop OTA `v1.2.24` (build) | `.\gradlew.bat :desktop:buildOtaPatch` + staging en `desktop/dist/ota/` | pass | `kredia-app-1.2.24.jar` (`1,703,559` B), SHA-256 `6d752888c54cd447f7859543cfbbc86a02156999bed15f0e4dada54a10c13aab`, `latest.json` listos. |
| Desktop OTA `v1.2.24` (upload) | Subida directa en Supabase Storage (`desktop-updates`) + verificación pública | pass | `kredia-app-1.2.24.jar` (`HEAD 200`, `1,703,559` B, `shaMatch=True`) y `latest.json` (`version=1.2.24`, `date=2026-12-30`) verificados en vivo. |
| Supabase API Key `desktop_ota_publisher` | Creación en `settings/api-keys` | pass | Llave secreta `desktop_ota_publisher` creada en Supabase (sin exponer su valor en el chat ni rotar llaves existentes). |
| Manual device UI check | Prueba táctil en celular físico con 2 rutas | skipped | No hay dispositivo conectado en esta sesión; requiere smoke test manual al desplegar. |

## Output Excerpts

- Mobile (`npm run typecheck; npm run test:finance`, exit 0):
  - `PASS cloud-sync-safety.test.ts (103/103 assertions)`
  - `✅ multi-route-metrics-and-cards.test.ts: ALL PASSED`
  - `✅ Todas las pruebas de aislamiento de duplicados por ruta y cambio de rol Admin->Cobrador pasaron.`
  - `✅ test-react-hooks-order.cjs: ALL PASSED (31 TSX files verified, 0 hook violations)`
- Desktop (`CustomerPerRouteUniquenessTest`, exit 0):
  - `BUILD SUCCESSFUL in 6m 27s`
- Desktop (corrida combinada con `Phase3OperationalRemediationTest` y `DesktopCloudSyncServiceTest`):
  - 16/16 métodos de prueba pasaron; único fallo fue `executionError` en limpieza `@TempDir`, corregido agregando `@DirtiesContext` y re-validado en verde.

## Residual Risks

- **Smoke test en dispositivo real pendiente**: confirmar visualmente en la app móvil (APK/web) el cambio `Admin ⇄` desde Ruta 2 y desde `Todas las Rutas`, y que en Escritorio JavaFX `CreateLoanDialog` oculta coincidencias de otras rutas al cambiar `cmbNewCustomerRoute`.
- **Backup/reinstalación de app móvil y escritorio**: la nueva lógica ya está en el repositorio; los dispositivos de clientes recibirán la mejora al publicar/desplegar la nueva compilación (web/OTA/APK y ejecutable Windows con Flyway `V8`).

## Recommendation

Listo para desplegar y cerrar tras un smoke test rápido en el celular/PC del cliente verificando las dos rutas.
