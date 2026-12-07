# Bug Fix: Mobile Settlements & Cash Movements Blocked by Immutable Settlement Trigger

- **Slug**: `mobile-settlement-sync-immutable-trigger`
- **Fixed**: `2026-12-07`
- **Assessment**: `./assessment.md`
- **Status**: `applied`

## Summary

Fixed the three-layer root cause blocking Mobile daily settlements and subsequent `cash_movements` / `financial_events` / `pullFullPortfolio` syncs whenever historical `SETTLED` rows collided with PostgreSQL trigger `trg_daily_settlements_immutable` (`ERRCODE 42501`).

## Changes

| File | Change | Notes |
|------|--------|-------|
| `mobile/src/infrastructure/sync/supabase-client.ts` | modified | Switched `daily_settlements` upsert to `{ onConflict: 'id', ignoreDuplicates: true }`, handled `42501` / `IMMUTABLE_SETTLEMENT_VIOLATION` in fallback, added 20s `AbortController` fetch timeout (preventing iOS Safari background hangs), and switched `upsertOffice` to `.update().eq('id', officeId)` when the office already exists (complying with `offices` UPDATE-only RLS). |
| `mobile/src/infrastructure/sync/cloud-sync.ts` | modified | Added `try/finally` + 30s stale `isSyncing` watchdog auto-recovery (preventing stuck `"Sincronizando oficina y rutas..."` lock), and gated `syncUsersAndRoutes` strictly to `ADMIN`/`SUPER_ADMIN` so `COBRADOR`/`SUPERVISOR` never hit admin-only RLS on `users`/`routes`. |
| `mobile/src/presentation/components/OfficeConfigModal.tsx` | modified | Extracted `hydrateFormFromStore()` after `Sincronizar Ahora` and avoided passing default dead LAN URL `192.168.1.10:8765` into cloud sync. |
| `mobile/src/presentation/utils/appUpdates.ts` | modified | Restored and bumped `WEB_BUILD_LABEL` from `web 1.2.28 (2026-11-25)` to `web 1.2.38 (2026-12-07)`. |
| `supabase/migrations/20261207000000_idempotent_immutable_settlement_upsert.sql` | added & applied live | Updated `private.prevent_settled_daily_settlement_mutation()` so `DELETE` and any mutation to identity/financial columns still raise `42501 IMMUTABLE_SETTLEMENT_VIOLATION`, while identical no-op re-upserts from older cached mobile clients return `NULL` safely without mutating the sealed row or aborting the batch. |
| `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java` | modified | When hydrating remote `daily_settlements`, existing local `CollectionSessionEntity` records that are still `ABIERTA` are upgraded to `CERRADA` immediately. |
| `mobile/src/infrastructure/sync/__tests__/cloud-sync-safety.test.ts` | added tests | Added regression tests #15–#18 covering `daily_settlements` `ignoreDuplicates: true` + `42501` recovery, `COBRADOR` skipping `syncUsersAndRoutes`, stale `isSyncing` (>30s) auto-recovery, and `offices` `.update().eq()`. |
| `desktop/src/test/java/com/cartera/parity/UnifiedMobileDesktopParityTest.java` | added test | Added `remoteSettledHydrationClosesExistingOpenSessionAndAdvancesOperatingDateToZero` verifying remote `SETTLED` closes local `ABIERTA` session and advances Desktop to `$0` on the new day. |

## Deviations from Assessment

None. All changes matched the approved assessment and remediation plan.
