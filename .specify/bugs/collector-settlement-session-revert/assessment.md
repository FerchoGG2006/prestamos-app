# Bug Assessment: Collector Settlement Session Revert & Duplicate Closes (`collector-settlement-session-revert`)

- **Slug**: `collector-settlement-session-revert`
- **Reported**: 2026-11-29
- **Severity**: High (Financial UX & Accounting Integrity — causes collectors to re-close an already-settled shift and creates duplicate `daily_settlements` rows)
- **Verdict**: Confirmed valid (verified in code and in live production Supabase `public.daily_settlements`)

## Symptom

When a collector closes the daily settlement ("Cerrar Cuadre y Sellar Jornada") from the Collector view (`CollectorCuadreModal`), the close appears to succeed normally, but moments/seconds later (or upon reload / refresh / returning from WhatsApp / re-syncing) the Collector view reverts to showing the exact same opening base, collected amount, and open settlement button, forcing the user to settle the same day repeatedly.

### Production Evidence (Read-Only Query on `fmcotpmydstyrwcmqazb`, 2026-11-29)

- Office `off-c995615df9` (*Inversiones el plancha*), route `rt-c995615d-01`, date `2026-11-29`: **5 identical `SETTLED` rows** (`set-1796005314845`, `set-1796005433337`, `set-1796005530262`, `set-1796009353824`, `set-1796011594851`), all with `session_id = "ses-2026-11-29"`, `actualCollection = 250000`, `openingRouteBase = 7000`, `cashHandedOver = 227000`, `withdrawnToOffice = 0`.
- Office `off-fbv-001` (*Inversiones FBV*), route `route-1`, date `2026-11-24`: **2 identical `SETTLED` rows** (`set-1795577461970`, `set-1795580108794`), both with `session_id = "ses-2026-11-24"`, `actualCollection = 687000`, `openingRouteBase = 136000`, `cashHandedOver = 533000`.
- None of the retries had `session_id` starting with `session-` (created by `renewCollectionDayAfterSettlement`); every single retry had `ses-YYYY-MM-DD`, proving `STORAGE_KEYS.SESSION` was overwritten back to today's calendar date.

## Verified Root Causes

1. **Startup/Reload Race Overwriting `STORAGE_KEYS.SESSION` (`mobile/App.tsx:649-651`, `mobile/src/infrastructure/storage/local-store.ts:814-833`)**:
   - During `MainApp`'s first render—before `useEffect` runs `localStore.initialize()` (`App.tsx:867`)—`useState(() => localStore.getActiveSession()?.date || getLocalTodayStr())` calls `localStore.getActiveSession()`.
   - Because `this.activeSession` is still `null` prior to hydration, `getActiveSession()` fabricates a brand-new `OPEN` session with `id: "ses-${getLocalTodayStr()}"` and `date: getLocalTodayStr()`, and immediately executes `safeStorage.setItem(STORAGE_KEYS.SESSION, ...)` (`local-store.ts:830`), synchronously destroying the next-day `session-YYYY-MM-DD-...` persisted by `renewCollectionDayAfterSettlement()`.
   - Milliseconds later, `localStore.initialize()` reads back that freshly overwritten `ses-YYYY-MM-DD`. Any reload (pull-to-refresh `forceReloadWebBundle()`, iOS PWA resume after WhatsApp, app restart, or web bundle update) immediately reverts the collector back to the settled day.
2. **Cloud Sync Ignores `daily_settlements` as Source of Truth (`mobile/src/infrastructure/storage/local-store.ts:326-343, 1027, 1372, 1445`)**:
   - `closeDailySettlement()` uploads `daily_settlements` to Supabase, but `activeSession.date` is local-only.
   - `initialize()`, `applyLinkedOfficeBundle()` (which clears `this.activeSession = null`), and `mergeCloudPortfolio()` never reconcile `this.activeSession` against `this.settlements` to advance past an already-`SETTLED` `(routeId, date)` nor deduplicate duplicate local settlement entries.
   - `renewCollectionDayAfterSettlement()` (`local-store.ts:705-709`) also hardcoded `this.routes[0]?.id` instead of preserving the settled `routeId`/`collectorId`, and `App.tsx:828-832` (`syncFromStore`) captured stale `todayStr` in `useEffect(..., [])`.
3. **Missing Immutability & Idempotency Guards (`CollectorCuadreModal.tsx`, `local-store.ts:4020-4229`, `public.daily_settlements`)**:
   - `CollectorCuadreModal.tsx:69, 108-115` stores `settledRecord` only in ephemeral React state and resets it to `null` on every modal open without consulting `localStore.getSettlements()`.
   - `localStore.closeDailySettlement()` never checks whether `(targetRouteId, session.date)` already has a `SETTLED` settlement (unlike `recordPayment()` at line `2695` and Desktop `SettlementUseCase.java:878`).
   - `public.daily_settlements` lacked a uniqueness guard on `(office_id, COALESCE(route_id, ''), settlement_date) WHERE status = 'SETTLED'`.
4. **Related Bugs in Same Settlement Flow**:
   - `SettlementModal.tsx:129-149` includes `metrics.openingRouteBase` in its reset `useEffect` dependency array and calls `setSettledRecord(null)`, wiping the Admin settlement receipt milliseconds after closing when `todayStr` advances.
   - `CollectorCuadreModal.tsx:188-197, 376` read post-close receipt metrics (`expensesToday`, `recaudoRetiradoToday`, `netCashExpected`) from live `metrics` (which already shifted to tomorrow = `\$0`) rather than the settled day's metrics.

## Confirmed Business Policy (User Decision: Opción A)

- When a collector closes the day in `CollectorCuadreModal`, cash remains in the route (`closingDisposition: 'KEEP_IN_ROUTE'`, `withdrawnToOffice: 0`) until an Administrator explicitly records an office withdrawal.
- UI copy in `CollectorCuadreModal` must clarify that the closing cash balance remains in route base until the office records the withdrawal.
- User explicitly authorized deduplicating the redundant duplicate `SETTLED` rows in `public.daily_settlements` (keeping 1 canonical closed settlement per route/date).

## Proposed Remediation

### Files Likely to Change

- `mobile/src/infrastructure/storage/local-store.ts` — Guard `getActiveSession()` against persisting before `isInitialized`; add `getSettlementForRouteDate`, `deduplicateSettlements`, and `reconcileActiveSessionWithSettlements`; enforce immutability/idempotency in `closeDailySettlement()`; preserve settled route/collector in `renewCollectionDayAfterSettlement()`; reconcile session & deduplicate settlements on `initialize()`, `applyLinkedOfficeBundle()`, and `mergeCloudPortfolio()`.
- `mobile/App.tsx` — Avoid calling `localStore.getActiveSession()` before `initialize()` in `useState` initializer; fix stale `todayStr` closure in `syncFromStore` using functional state update; reconcile active session for the logged-in user's active route.
- `mobile/src/presentation/components/CollectorCuadreModal.tsx` — Detect existing `SETTLED` settlement for `(routeId, todayStr)` (and same-calendar-day post-close state when `todayStr > calendarToday` with zero new-day activity) and show the read-only Sealed Receipt immediately; fix post-close/WhatsApp metrics to read from `settledRecord.date`; clarify Opción A cash-in-route wording.
- `mobile/src/presentation/components/SettlementModal.tsx` — Decouple modal-open reset from `metrics.openingRouteBase` so closing never wipes `settledRecord`; detect already-settled `(routeId, todayStr)` on open.
- `mobile/src/infrastructure/sync/supabase-client.ts` — Deduplicate `daily_settlements` by `(routeId, date)` before push and gracefully handle `23505` unique conflicts per row.
- `mobile/src/presentation/utils/appUpdates.ts` — Bump `WEB_BUILD_LABEL` to `web 1.2.37 (2026-11-29)`.
- `supabase/migrations/20261129000000_unique_daily_settlement_per_route_date.sql` — Deduplicate existing duplicate `SETTLED` rows keeping earliest canonical close per `(office_id, COALESCE(route_id, ''), settlement_date)`, add partial `UNIQUE INDEX`, and add `BEFORE INSERT` idempotency trigger so stale devices never fail batch upserts.
- `mobile/src/infrastructure/storage/__tests__/paperwork-and-settlement.test.ts` & `mobile/src/infrastructure/sync/__tests__/cloud-sync-safety.test.ts` — Add regression tests covering startup race, duplicate close rejection, cloud settlement reconciliation, and deduplication.

## Risks & Considerations

- Multi-route offices: settling Route A must advance Route A's collector session without advancing Route B's collector session; reconciliation must scope strictly by `routeId` (or all routes when in single-route/ALL mode).
- Legacy tests (`renewal-matrix.test.ts:18`) mutate `localStore.getActiveSession()` in-place without calling `initialize()`, so `getActiveSession()` must still return a mutable in-memory object while refraining from writing to `safeStorage` until `this.isInitialized === true`.
- Existing production duplicate settlements must be deduplicated cleanly before creating the partial unique index, and a `BEFORE INSERT` trigger must silently drop stale-device duplicates (`RETURN NULL`) so cached phones never fail `pushFullPortfolio`.
