# Bug Fix: Botón "Anular Abono" no reversa en la Base y resucita pagos anulados durante sincronización

- **Slug**: anular-abono-no-reversa-base
- **Fixed**: 2026-12-27
- **Assessment**: ./assessment.md
- **Status**: applied

## Summary

Se blindó de extremo a extremo la anulación de abonos en Supabase, Móvil y Escritorio para impedir que la sincronización resucite pagos `REVERSED` o cuotas revertidas, se corrigió el cálculo de `cashAvailableInHand` en Móvil para que ningún préstamo posterior con caja negativa absorba el reverso de un abono, y se reparó el único abono atascado en producción (`#00149` / `pay-1798328270638-vwv6s`, `\$10.000` en `Inversiones FBV`).

## Changes

| File | Change | Notes |
|------|--------|-------|
| `supabase/migrations/20261227000000_immutable_payment_reversal_guard.sql` | added | Triggers `trg_payments_reversal_monotonic` (impide degradar `REVERSED`/`ANNULLED` a `COMPLETED` en `public.payments`) y `trg_installments_guard_reversed_resurrection` (impide que clientes viejos `< 1.2.46` / `< 1.2.21` resuciten cuotas revertidas en `public.installments`). Aplicado en producción junto con la reparación atómica de `pay-1798328270638-vwv6s` y `cuota-9` (`#00149`, `off-fbv-001`), bajando la Base calculada exactamente de `\$181.000` a `\$171.000`. |
| `mobile/src/infrastructure/storage/local-store.ts` | modified | Protección monotónica de `payments` `REVERSED`/`ANNULLED`, `locallyReversedLoanIds` en fusión de préstamos y cuotas, auto-sanación bidireccional en `reconcileInstallmentsWithCompletedPayments()` (revierte cuotas excedentes en créditos no migrados con abonos anulados), reapertura segura de créditos `PAID -> ACTIVE` por reversos remotos/locales, deducción íntegra de `l.principal` en préstamos con `LOAN_DISBURSEMENT` registrado (sin absorción de reversos), validación contra reversos en créditos `RENEWED`/`CANCELLED` y jornadas `SETTLED`, limpieza/recálculo de `lastPaymentDate`, formato horario local Colombia sin `'Z'` errónea en `PAYMENT_REVERSAL`, ajuste de `activeSession.collectedAmount`, y sufijo aleatorio en IDs de `CashMovement` para evitar colisiones en el mismo milisegundo. |
| `mobile/src/infrastructure/sync/supabase-client.ts` | modified | Reintento individual ante `23505`/`409` en `payments` usando `ignoreDuplicates: false` y respaldo `.update({ status, notes })` por `(office_id, idempotency_key)` para pagos `REVERSED`/`ANNULLED`. |
| `mobile/src/infrastructure/sync/cloud-sync.ts` | modified | Temporizador de respaldo de 45 s ejecuta `pollSyncCursor()` (solo lectura) cuando el dispositivo no tiene cambios locales pendientes, evitando sobrescrituras desde equipos inactivos. |
| `mobile/src/presentation/views/collector/CustomerDetailView.tsx` | modified | Dispara `cloudSyncEngine.scheduleRealtimeSync(150)` inmediatamente tras `reversePayment` y `cancelLoan`. |
| `mobile/src/presentation/utils/appUpdates.ts` | modified | Bump de versión `OTA_PATCH_VERSION` `1.2.44` → `1.2.46` (`2026-12-27`). |
| `desktop/src/main/java/com/cartera/infrastructure/licensing/SupabaseRegistryClient.java` | modified | Nuevo método `patchPaymentStatusByIdempotencyKey(...)` para propagar `REVERSED` vía `PATCH` ante conflictos 409 heredados. |
| `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java` | modified | Protección de `locallyReversedLoanIds` durante PULL-antes-de-PUSH en préstamos y cuotas, auto-sanación bidireccional en `reconcileInstallmentsWithCompletedPayments(...)` para cuotas excedentes con pagos anulados, y corrección del fallback 409 en `payments` para usar `ignoreDuplicates=false` + `PATCH` explícito en anulaciones. |
| `desktop/src/main/java/com/cartera/payments/application/ReversePaymentUseCase.java` | modified | Respaldo determinista sobre las últimas cuotas pagadas cuando un pago sincronizado no tiene filas en `payment_allocation`. |
| `desktop/src/main/java/com/cartera/ui/views/CustomersView.java` | modified | Invoca `OfficialReceiptService.voidReceiptAsync("PAYMENT", finalPayId, "REVERSED")` al anular abonos (paridad con `Customer360Dialog`). |
| `desktop/src/main/java/com/cartera/infrastructure/version/AppVersion.java` | modified | Bump de versión `1.2.19` → `1.2.21` (`2026-12-27`). |
| `mobile/src/infrastructure/sync/__tests__/cloud-sync-safety.test.ts` | updated test | Caso 19 (17 aserciones, `103/103` total): Base tras reverso con préstamo posterior en caja negativa, carrera de `mergeCloudPortfolio` con snapshot atrasado, auto-sanación bidireccional (`#00149` excedente `\$10.000`), reverso digital del día, fallback `23505`/`409` por `idempotency_key`, y bloqueo sobre jornada `SETTLED`. |
| `desktop/src/test/java/com/cartera/sync/application/DesktopCloudSyncServiceTest.java` | added test | `syncPreservesLocallyReversedInstallmentsAndPushesReversalEvenAfter409BatchConflict`: valida protección de préstamo/cuota revertidos localmente durante PULL y propagación `REVERSED` tras 409. |
| `desktop/src/test/java/com/cartera/payments/application/AuditFixesTest.java` | added test | `testReversePaymentRestoresInstallmentAndCashBaseEvenWithoutAllocations`: valida restauración de cuotas y Base en caja cuando faltan `payment_allocation`. |

## Diff Highlights

- **Monotonicidad en Supabase (`public.payments`)**: trigger `trg_payments_reversal_monotonic` mantiene `OLD.status` y `OLD.notes` cuando un cliente atrasado envía `status = 'COMPLETED'` sobre un pago ya `REVERSED`.
- **Base exacta en Móvil (`local-store.ts`)**: `const deducted = disbursementTsByLoanId.has(l.id) ? l.principal : Math.min(Math.max(0, runningBaselineCash), l.principal);` alinea la deducción de préstamos desembolsados con Desktop y elimina la absorción de reversos por préstamos posteriores.
- **Resistencia a carreras de sync (`local-store.ts` y `DesktopCloudSyncService.java`)**: ambos motores calculan `locallyReversedLoanIds` antes de fusionar préstamos y cuotas, y el reintento ante `409`/`23505` jamás descarta `status = 'REVERSED'`.

## Tests Added or Updated

- `mobile/src/infrastructure/sync/__tests__/cloud-sync-safety.test.ts` (Caso 19) — verifica Base exacta tras reverso con caja negativa, protección contra resurrección en `mergeCloudPortfolio`, reverso digital, fallback `23505` con `UPDATE` por `idempotency_key` y bloqueo en jornada `SETTLED`.
- `desktop/src/test/java/com/cartera/sync/application/DesktopCloudSyncServiceTest.java::syncPreservesLocallyReversedInstallmentsAndPushesReversalEvenAfter409BatchConflict` — verifica protección en PULL-antes-de-PUSH y `PATCH` tras 409.
- `desktop/src/test/java/com/cartera/payments/application/AuditFixesTest.java::testReversePaymentRestoresInstallmentAndCashBaseEvenWithoutAllocations` — verifica respaldo determinista sin `payment_allocation` y reverso exacto en `TodayCollectionsService`.

## Local Verification

- Supabase SQL Editor (`fmcotpmydstyrwcmqazb`): `trigger_exists = true`, `pay-1798328270638-vwv6s` → `REVERSED`, `cuota-9` → `VENCIDA` (`paid_amount = 0`, `pending_amount = 10000`), `evt-rev-pay-1798328270638-vwv6s` insertado, `remaining_mismatched_reversals = 0`.
- `cd mobile; npm run test:finance` → todas las 14 suites aprobadas (`127` escenarios / `1632` aserciones de renovación + `100/100` en `cloud-sync-safety.test.ts`).
- `cd desktop; .\gradlew.bat test --rerun-tasks` → `157/157` pruebas aprobadas (`BUILD SUCCESSFUL`).

## Deviations from Assessment

- Durante las pruebas de regresión se detectó una colisión potencial en IDs de `CashMovement` (`cm-${Date.now()}` sin sufijo aleatorio) cuando múltiples operaciones ocurrían en el mismo milisegundo y luego pasaban por `mergeById`. Se agregó un sufijo aleatorio de 4 caracteres base-36 en los 4 puntos de creación de `CashMovement` en `local-store.ts`.

## Follow-ups

- Ejecutar `/speckit-bug-test slug=anular-abono-no-reversa-base`, desplegar Mobile Web/PWA + EAS OTA `1.2.45` (`preview` y `production`) y Desktop OTA `v1.2.20`, y subir cambios a `origin/main`.
