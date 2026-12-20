# Bug Verification: Eliminación de cliente borra historial de créditos pagados y abre hueco negativo en Base en oficina

- **Slug**: customer-delete-wipes-paid-history-base
- **Tested**: 2026-12-20
- **Assessment**: ./assessment.md
- **Fix**: ./fix.md
- **Result**: verified

## Summary

El escenario exacto reportado en `Inversiones FBV` (Isabella Bermúdez) quedó reproducido en pruebas automatizadas y resuelto de raíz: anular un crédito erróneo (`cancelLoan`) o intentar eliminar un cliente con historial pagado (`deleteCustomer` + RPC `delete_customer_completely`) ya jamás borra créditos históricos pagados ni abre huecos en `Base en oficina`. Además, la migración SQL y la restitución contable auditada de `+$380.000` en `off-fbv-001` quedaron aplicadas y verificadas en Supabase con paridad exacta al peso entre Mobile y Desktop (`Base = -$235.000`, `Cartera = $7.287.000`, `Patrimonio operativo = $7.052.000`), sin tocar `Inversiones el plancha`.

## Checks Performed

| Check | Command / Action | Result | Notes |
|-------|------------------|--------|-------|
| Reproduction (post-fix) | `mobile/src/infrastructure/storage/__tests__/customer-delete-history-protection.test.ts` | pass | Escenario Isabella (`#00108` migrado `+$360k` + `#00128` pagado `+$20k`, Base inicial `+$143k` → préstamo `$400k` → `-$257k` → anulación/archivo → vuelve exactamente a `+$143k`) |
| New / updated Mobile tests | `Set-Location mobile; npm run test:finance` | pass | 12/12 suites aprobadas (incl. `1632` aserciones matriz renovaciones, `86/86` `cloud-sync-safety`, `36/36` `route-sheet-pdf`, nueva suite de protección de historial y `test-ios-webclip`) |
| Mobile TypeScript typecheck | `Set-Location mobile; npm run typecheck` | pass | Exit code 0, 0 errores |
| Desktop sync + parity + lifecycle tests | `Set-Location desktop; .\gradlew.bat test --tests DesktopCloudSyncServiceTest` + `DesktopFullMobileParityTest` + `UnifiedMobileDesktopParityTest` + `Phase3OperationalRemediationTest` + `Phase2FinancialRemediationTest` | pass | `BUILD SUCCESSFUL` en todas las ejecuciones |
| Supabase SQL migration + `off-fbv-001` reconciliation | Aplicado en proyecto `fmcotpmydstyrwcmqazb` vía SQL Editor | pass | `trigger_installed: true`, `orphan_remaining: false`, `restitution_row: csm-recup-isabella-2026-12-19 ($380.000)`, `fbv_sync_version: 9375` |
| Post-reconciliation Mobile ↔ Desktop peso parity | `verify_post_reconcile.py` (solo lectura sobre snapshot local) | pass | `DESKTOP == MOBILE`: Base `-$235.000`, Cartera `$7.287.000`, Patrimonio `$7.052.000` |
| Mobile Web Production Deploy (`web 1.2.41`) | `npx expo export -p web --clear; npx eas-cli deploy --prod --non-interactive` | pass | Activo en `https://cartera-movil.expo.app` (`index-bb45176082e7d82b0d8b3241ba198ac3.js`) |
| Android EAS OTA `1.2.41` (`preview` & `production`) | `npx eas-cli update --branch preview/production --platform android` | pass | `preview`: `01a29201-c19e-74ed-80b8-df405febd385`; `production`: `01a29203-4924-7b61-a952-fb56c6eb07a2` (`runtimeVersion: 1.2.2`) |

## Output Excerpts

- Mobile finance & typecheck:
  - `PASS cloud-sync-safety.test.ts (86/86 assertions)`
  - `✅ Test de protección de historial pagado, anulación limpia de crédito y consecutivo monotónico superado al 100%`
  - `tsc --noEmit` → exit code `0`
- Desktop Gradle suites:
  - `DesktopCloudSyncServiceTest`: `BUILD SUCCESSFUL`
  - `DesktopFullMobileParityTest` + `UnifiedMobileDesktopParityTest`: `BUILD SUCCESSFUL`
  - `Phase3OperationalRemediationTest` + `Phase2FinancialRemediationTest`: `BUILD SUCCESSFUL`
- Supabase verification JSON:
  - `{"trigger_installed": true, "orphan_remaining": false, "fbv_sync_version": 9375, "restitution_row": {"id": "csm-recup-isabella-2026-12-19", "amount": 380000, "category": "CAPITAL_INJECTION"}}`
- Parity verification:
  - `DESKTOP => Base en caja: -235,000 | Cartera: 7,287,000 | Patrimonio: 7,052,000`
  - `MOBILE  => Base en ofic: -235,000 | Cartera: 7,287,000 | Patrimonio: 7,052,000`

## Residual Risks

- Los dispositivos ya abiertos con sesión activa de `Inversiones FBV` verán el ajuste de `+$380.000` en su siguiente ciclo de sincronización automática (o al pulsar **↻ Actualizar**), pasando de `-$615.000` a `-$235.000` (el déficit real por haber prestado `$400.000` con `$165.000` acumulados). Si el administrador puso dinero de su bolsillo para cubrir los `$235.000` faltantes del préstamo de Isabella, debe registrar ese aporte como **Aporte de Capital** en *Patrimonio & Caja* para dejar la base en `$0` o positivo según el efectivo físico real.
- La mejora cosmética de mapeo `LOAN_CANCELLATION → ANULACION_CREDITO` en Desktop ya está probada en código; Desktop `v1.2.16` actual ya calcula correctamente ambos nombres (`LOAN_CANCELLATION` y `ANULACION_CREDITO`) sin requerir parche urgente.

## Recommendation

Close the bug — verified end-to-end across Mobile, Desktop, Supabase schema/triggers, and live `Inversiones FBV` ledger reconciliation.
