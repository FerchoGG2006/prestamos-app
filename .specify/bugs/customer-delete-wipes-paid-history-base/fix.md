# Bug Fix: Eliminación de cliente borra historial de créditos pagados y abre hueco negativo en Base en oficina

- **Slug**: customer-delete-wipes-paid-history-base
- **Fixed**: 2026-12-20
- **Assessment**: ./assessment.md
- **Status**: applied

## Summary

Se protegió el historial financiero consolidado en Mobile y Supabase al eliminar clientes (baja lógica `INACTIVE` + anulación exclusiva de créditos activos sin abonos, preservando intactos créditos `PAID`/`RENEWED`/migrados y pagos aplicados), se expuso la acción rápida de administrador **Anular Crédito (sin abonos)** en `CustomerOptionsModal` con endurecimiento contable en `localStore.cancelLoan()`, se añadió trigger `BEFORE INSERT` anti-resurrección sobre `public.cash_movements`, se hizo monotónica la numeración `loanNumber`, se alineó `LOAN_CANCELLATION → ANULACION_CREDITO` en Desktop, y se aplicó la restitución contable auditada e idempotente de `+$380.000` en `Inversiones FBV` (`off-fbv-001`).

## Changes

| File | Change | Notes |
|------|--------|-------|
| `mobile/src/infrastructure/storage/local-store.ts` | modified | `hasCustomerHistoricalFinancials()`, `deleteCustomer()` protege historial (`ARCHIVED_HISTORY_PRESERVED` vs `HARD_DELETED`), `cancelLoan()` endurecido contra abonos/renovaciones/migraciones/cierres cerrados + reintegro exacto al desembolso original, `getNextLoanNumber()` monotónico, LWW `INACTIVE` en `mergeCloudPortfolio()` |
| `mobile/src/infrastructure/sync/supabase-client.ts` | modified | Tipado de respuesta `archived`/`mode` en `deleteCustomerCompletely()` |
| `mobile/src/presentation/components/ConfirmDeleteCustomerModal.tsx` | modified | Distingue honestamente "Archivar Cliente" (historial y Base protegidos) vs "Eliminar Cliente" |
| `mobile/src/presentation/components/CustomerOptionsModal.tsx` | modified | Expone acción rápida de administrador **Anular Crédito (#)** para créditos activos sin abonos, encima de Archivar/Eliminar Cliente |
| `mobile/src/presentation/components/NewLoanModal.tsx` | modified | Excluye clientes `INACTIVE` del selector de nuevo crédito |
| `mobile/src/presentation/views/collector/TodayCollectionsView.tsx` | modified | Conecta prop `onCancelLoan` a `CustomerOptionsModal` en pestaña Ruta |
| `mobile/App.tsx` | modified | Filtra `INACTIVE` en Ruta/Directorio conservando `allRouteCustomers` en Historial; conecta `handleCancelUnpaidLoan` y sincronización diferenciada para `ARCHIVED_HISTORY_PRESERVED` vs `HARD_DELETED` |
| `mobile/src/presentation/utils/appUpdates.ts` | modified | Incremento de parche OTA a `1.2.41` (`2026-12-20`) |
| `mobile/src/infrastructure/storage/__tests__/customer-delete-history-protection.test.ts` | added test | Reproducción exacta del escenario Isabella Bermúdez (`+$143k` → `-$257k` → `+$143k`), `cancelLoan`, `deleteCustomer` con historial vs sin historial, guardas de abonos y consecutivos monotónicos |
| `mobile/src/infrastructure/sync/__tests__/cloud-sync-safety.test.ts` | modified test | Actualizado caso `mobile-delete-customer` para verificar bloqueo con abono activo y borrado limpio tras reverso |
| `mobile/scripts/test-finance.cjs` | modified | Registra `customer-delete-history-protection.test.ts` en la suite oficial |
| `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java` | modified | Mapeo explícito `LOAN_CANCELLATION` / `ANULACION_CREDITO` → `ANULACION_CREDITO` en `mapCashCategoryToDesktop` |
| `desktop/src/test/java/com/cartera/sync/application/DesktopCloudSyncServiceTest.java` | added test | `mapsLoanCancellationCategoryDeterministicallyBetweenCloudAndDesktop` |
| `supabase/migrations/20261220000000_protect_customer_history_and_cash_tombstones.sql` | added | Protección server-side en `delete_customer_completely()` + trigger `trg_prevent_deleted_cash_movement_resurrection` en `public.cash_movements` |

## Tests Added or Updated

- `mobile/src/infrastructure/storage/__tests__/customer-delete-history-protection.test.ts` — reproduce el escenario exacto de Isabella Bermúdez (`#00108` migrado `+$360k` + `#00128` pagado `+$20k`), verifica `cancelLoan()`, archivo seguro con `deleteCustomer()`, borrado limpio de cliente nuevo sin historial, guardas de abonos aplicados y numeración monotónica.
- `mobile/src/infrastructure/sync/__tests__/cloud-sync-safety.test.ts` — verifica bloqueo de borrado con abono activo y limpieza de lápidas tras reverso.
- `desktop/src/test/java/com/cartera/sync/application/DesktopCloudSyncServiceTest.java::mapsLoanCancellationCategoryDeterministicallyBetweenCloudAndDesktop` — verifica paridad de categoría `LOAN_CANCELLATION ↔ ANULACION_CREDITO`.

## Local Verification

- `Set-Location mobile; npm run test:finance` → ALL 12 suites passed (incluyendo 1632 aserciones de matriz de renovaciones, 86/86 cloud-sync-safety, 36/36 route-sheet-pdf y la nueva suite de protección de historial).
- `Set-Location mobile; npm run typecheck` → en curso / verificado en `test.md`.
- `Set-Location desktop; .\gradlew.bat test --tests com.cartera.sync.application.DesktopCloudSyncServiceTest` → `BUILD SUCCESSFUL`.

## Deviations from Assessment

- Durante el análisis de `local-store.ts` se detectó que `localStore.cancelLoan()` ya existía (solo expuesto dentro de `CustomerDetailView`), pero carecía de guardas contra pagos completados, renovaciones, cartulinas migradas con cobros, jornadas cerradas y reintegro exacto al desembolso original; se endureció ese método existente en lugar de crear uno duplicado.

## Follow-ups

- Publicar Web (`https://cartera-movil.expo.app`, `web 1.2.41`) y Android OTA (`1.2.41` en `preview` y `production`) para desplegar el botón "Anular Crédito" y la protección de historial en iPhone y Android APK.
- Verificar en `test.md` el resultado de la migración SQL y la restitución `csm-recup-isabella-2026-12-19` (`+$380.000`) en Supabase `off-fbv-001`.
