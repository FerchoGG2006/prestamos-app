# Bug Fix: Collector Settlement Session Revert & Duplicate Closes (`collector-settlement-session-revert`)

- **Slug**: `collector-settlement-session-revert`
- **Fixed**: 2026-11-29
- **Assessment**: `./assessment.md`
- **Status**: applied

## Summary

Fixed the startup/reload race that overwrote `STORAGE_KEYS.SESSION` with today's calendar date (`ses-YYYY-MM-DD`) before `localStore.initialize()` read disk, made `daily_settlements` the single source of truth for advancing/locking settled route-days across local startup and cloud sync, added immutability/idempotency guards in `localStore.closeDailySettlement()`, `CollectorCuadreModal`, `SettlementModal`, `supabase-client.ts`, and PostgreSQL (`public.daily_settlements`), preserved confirmed business policy **Opción A** (`KEEP_IN_ROUTE`) with clear UI copy, and deduplicated existing duplicate `SETTLED` rows in production Supabase.

## Changes

| File | Change | Notes |
|------|--------|-------|
| `mobile/src/infrastructure/storage/local-store.ts` | modified | Prevent `getActiveSession()` from persisting before `isInitialized`; load `@prestamos_operating_date` fallback in `initialize()`; add `deduplicateSettlements()`, `getSettlementForRouteDate()`, `hasSettledRouteDate()`, `reconcileActiveSessionWithSettlements()`, `reconcileSessionForActiveRoute()`; enforce immutability/idempotency in `closeDailySettlement()`; preserve settled route/collector in `renewCollectionDayAfterSettlement()`; reconcile session and deduplicate settlements on `initialize()`, `applyLinkedOfficeBundle()`, and `mergeCloudPortfolio()`. |
| `mobile/App.tsx` | modified | Initialize `todayStr` with `getLocalTodayStr()` without invoking `localStore.getActiveSession()` pre-init; fix stale `todayStr` closure in `syncFromStore` using functional state update; call `localStore.reconcileSessionForActiveRoute(...)` when active user/route settles after hydration. |
| `mobile/src/presentation/components/CollectorCuadreModal.tsx` | modified | Detect existing `SETTLED` settlement for `(routeId, todayStr)` (and same-calendar-day post-close state when `todayStr > calendarToday` with zero new-day activity) and render the read-only Sealed Receipt immediately; compute post-close/WhatsApp receipt metrics for `settledRecord.date`; clarify Opción A (`KEEP_IN_ROUTE`) cash-in-route wording. |
| `mobile/src/presentation/components/SettlementModal.tsx` | modified | Split modal-open reset `useEffect` from `metrics.openingRouteBase` sync so closing never clears `settledRecord`; detect existing `SETTLED` record on open; read settled-day metrics for sealed receipt & WhatsApp text. |
| `mobile/src/infrastructure/sync/supabase-client.ts` | modified | Deduplicate `daily_settlements` by `(routeId, date)` before push and gracefully skip `23505` duplicate conflicts per row. |
| `mobile/src/presentation/utils/appUpdates.ts` | modified | Bump `WEB_BUILD_LABEL` to `web 1.2.37 (2026-11-29)`. |
| `supabase/migrations/20261129000000_unique_daily_settlement_per_route_date.sql` | added | Deduplicate existing duplicate `SETTLED` rows keeping earliest canonical close; add partial unique index `uq_daily_settlements_office_route_date`; install `BEFORE INSERT` idempotency trigger `trg_prevent_duplicate_daily_settlement`. |
| `mobile/src/infrastructure/storage/__tests__/paperwork-and-settlement.test.ts` | modified | Add regression suite `testCollectorSettlementColdReloadImmutabilityAndCloudReconciliation` covering cold-start race, duplicate close rejection, Opción A base preservation, cloud reconciliation + deduplication, and multi-route isolation. |

## Deviations from Assessment

- None. All changes stayed strictly within the planned remediation scope.
