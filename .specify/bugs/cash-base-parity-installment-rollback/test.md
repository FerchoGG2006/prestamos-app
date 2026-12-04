# Bug Verification: Paridad exacta Base en Caja / Cartera / Patrimonio (v1.2.13 + Web)

- **Slug**: `cash-base-parity-installment-rollback`
- **Tested**: 2026-12-01
- **Assessment**: ./assessment.md
- **Fix**: ./fix.md
- **Result**: verified

## Summary

La causa raíz del descuadre de `\$22,000` (retroceso de cuotas del crédito `#00116` Roiner Diaz por la bandera permanente `loansWithRemoteReversal`) fue eliminada en ambos clientes (Desktop `v1.2.13` y Mobile/Web desplegado en producción) y reconciliada en vivo en Supabase. La auditoría posterior sobre los 37 créditos de `Inversiones FBV` confirma `0` anomalías y paridad matemática exacta al peso entre Escritorio y Teléfono.

## Checks Performed

| Check | Command / Action | Result | Notes |
|-------|------------------|--------|-------|
| Reproduction (post-fix live audit on Supabase `off-fbv-001`) | Reconciliación de `#00116` (`cuota-4`, `cuota-5`, `cuota-6`) + recalculo de los 37 créditos con fórmulas de Desktop y Mobile | pass | `CARTERA EN CALLE = 6,923,000`, `BASE EN CAJA = 107,000` (Desktop == Mobile), `PATRIMONIO RUTA = 7,030,000` (Desktop == Mobile), `0` anomalías. |
| New / updated tests (Desktop) | `cd desktop && .\gradlew.bat test` (`DesktopCloudSyncServiceTest`) | pass | `syncReconcilesRolledBackInstallmentsAgainstCompletedPaymentsDespiteHistoricalReversal` aprobado. |
| New / updated tests (Mobile) | `cd mobile && npm run test:finance` (`cloud-sync-safety.test.ts` Caso 14) | pass | `PASS cloud-sync-safety.test.ts (73/73 assertions)` + 100% suites financieras aprobadas. |
| Lint / type-check | `cd mobile && npm run typecheck` | pass | `tsc --noEmit` exit code 0. |
| Deploy Desktop (`v1.2.13`) & Web (`cartera-movil.expo.app`) | `gradlew buildOtaPatch` + staging `~/.sistema-cartera/updates/` + `npx expo export -p web && npx eas-cli deploy --prod` | pass | Desktop OTA `v1.2.13` SHA-256 verificado; Web promovida a `https://cartera-movil.expo.app` (`https://cartera-movil--kjrwn9vvyd.expo.app`). |

## Output Excerpts

```text
> Task :test
> Task :buildOtaPatch
OTA patch listo en: C:\Users\ASUS\prestamos-app-1\desktop\dist\ota
  JAR   : kredia-app-1.2.13.jar (1496 KB)
  SHA256: 244c1b6a8c50e392c8cc26e02fac1911b634c44f46e1df0d38265ab80ebd1218
BUILD SUCCESSFUL in 2m 5s

PASS cloud-sync-safety.test.ts (73/73 assertions)
Promoted deployment to production
Production URL  https://cartera-movil.expo.app

VERIFIED LIVE PARITY IN SUPABASE:
  CARTERA EN CALLE = 6,923,000
  BASE EN CAJA     = 107,000 (Desktop=107,000, Mobile=107,000)
  PATRIMONIO RUTA  = 7,030,000 (Desktop=7,030,000, Mobile=7,030,000)
```

## Residual Risks

- El usuario debe recargar la app en el teléfono y cerrar/reabrir Kredia Desktop (`v1.2.13`) para visualizar la paridad ya corregida en la nube.
- Si alguno de los pagos de Roiner Diaz del 25 Nov (`\$10,000`) o 28 Nov (`\$12,000`) hubiese sido registrado por error operativo (y su efectivo físico real en mano fuera `\$85,000`), al anularlo desde cualquiera de las dos plataformas ambos lados bajarán simultáneamente y en paridad perfecta a `\$85,000` / `\$6,945,000` / `\$7,030,000`.

## Recommendation

Cerrar el bug — causa raíz verificada y eliminada en Desktop, Mobile/Web y datos en vivo de Supabase con paridad exacta al peso.
