# Bug Assessment: Mobile Settlements & Cash Movements Blocked by Immutable Settlement Trigger

- **Slug**: `mobile-settlement-sync-immutable-trigger`
- **Assessed**: `2026-12-07`
- **Verdict**: `confirmed`

## Symptom

When the office owner/admin closes a daily settlement in Mobile (e.g., Saturday's route with \$37.000 collected on operating date `2026-12-03`), the settlement never appears in Desktop (`Inversiones FBV`), which continues showing the \$37.000 as an open un-settled day. Simultaneously, `cash_movements` and `financial_events` stop syncing after `2026-12-01`, and Mobile fails to pull updated settings (such as `paperworkFeeEnabled`) from Desktop.

## Root Cause Analysis (Verified Against Real Local DB + Code + SQL Migration)

1. **PostgreSQL Immutability Trigger (`20261130000000_fintech_tier1_hardening.sql:198-221`)**:
   - `trg_daily_settlements_immutable` (`BEFORE UPDATE OR DELETE ON public.daily_settlements`) calls `private.prevent_settled_daily_settlement_mutation()`, which unconditionally raises `ERRCODE = '42501'` (`IMMUTABLE_SETTLEMENT_VIOLATION`) on any `UPDATE` touching a row where `OLD.status = 'SETTLED'`.
2. **Mobile `pushFullPortfolio` Upsert Mode (`mobile/src/infrastructure/sync/supabase-client.ts:827`)**:
   - Unlike Desktop (`DesktopCloudSyncService.java:2070`, which uses `ignoreDuplicates = true`) and `financial_events` (`supabase-client.ts:892`), Mobile calls `this.client.from('daily_settlements').upsert(chunk)` **without** `{ onConflict: 'id', ignoreDuplicates: true }`.
   - Every push sends all historical `SETTLED` rows (`2026-11-15` … `2026-11-30`) together with new settlements (`2026-12-01`, `2026-12-02`, `2026-12-03`). PostgreSQL attempts `ON CONFLICT (id) DO UPDATE` on the first old settled row, fires `trg_daily_settlements_immutable`, and raises `42501`.
   - Mobile's fallback handler only inspects `23505`, `uq_daily_settlements`, and `409` — NOT `42501` or `IMMUTABLE_SETTLEMENT_VIOLATION` — so it rethrows and aborts `pushFullPortfolio`.
3. **Domino Effect Confirmed in `~/.sistema-cartera/cartera.db`**:
   - `customers`, `loans`, `installments`, `payments` (including the 3 payments totaling \$37.000 on `2026-12-03`), and `renewals` run *before* `daily_settlements`, so they succeed.
   - `daily_settlements` aborts -> **0** new settlements after `2026-11-30` reach Supabase/Desktop.
   - `cash_movements` (line 846) and `financial_events` (line 868) run *after* `daily_settlements`, so they are never reached -> frozen on `2026-12-01`.
   - `cloud-sync.ts:869` skips `pullFullPortfolio` + `mergeCloudPortfolio` whenever `pushResult.ok === false` -> Mobile never pulls settings/changes from Desktop.
4. **Secondary Desktop Hydration Gap (`DesktopCloudSyncService.java:1500-1506`)**:
   - When hydrating remote `daily_settlements`, if a `CollectionSessionEntity` already exists locally with status `ABIERTA` for the same `sessionId`, its status is not upgraded to `CERRADA`.
5. **Secondary Mobile UX Refresh Gap (`OfficeConfigModal.tsx` & `appUpdates.ts`)**:
   - `OfficeConfigModal` does not re-hydrate its `useState` controls after manual sync (`Sincronizar Ahora`) or background cloud merge while open; `WEB_BUILD_LABEL` regressed to `web 1.2.28 (2026-11-25)`.

## Proposed Remediation

1. **Mobile `supabase-client.ts`**:
   - Pass `{ onConflict: 'id', ignoreDuplicates: true }` to `daily_settlements` upsert (so PostgreSQL uses `ON CONFLICT DO NOTHING` and never triggers `BEFORE UPDATE`).
   - Also recognize `42501` / `IMMUTABLE_SETTLEMENT_VIOLATION` in the row-by-row fallback so already-sealed rows are skipped idempotently and never block `cash_movements`, `financial_events`, or `pullFullPortfolio`.
2. **Mobile `OfficeConfigModal.tsx` & `appUpdates.ts`**:
   - Re-sync modal form state from `localStore.getOfficeConfig()` after manual sync completes (and when remote settings arrive while not actively editing) and bump `WEB_BUILD_LABEL` to `web 1.2.38 (2026-12-07)`.
3. **Supabase SQL Migration (`supabase/migrations/20261207000000_idempotent_immutable_settlement_upsert.sql`)**:
   - Update `private.prevent_settled_daily_settlement_mutation()` to preserve 100% immutability (`DELETE` and any mutation to status, date, route, or monetary payload fields still raise `42501 IMMUTABLE_SETTLEMENT_VIOLATION`) while treating a true no-op re-upsert of an identical already-`SETTLED` row from older cached clients as `RETURN NULL` (skipped safely without mutating data or aborting the batch).
   - Execute live in Supabase (`fmcotpmydstyrwcmqazb`).
4. **Desktop `DesktopCloudSyncService.java`**:
   - When hydrating a remote `daily_settlement`, if `collectionSessionRepository.findById(sessionId)` already exists and is not `CERRADA`, update it to `CERRADA` (`closedAt`, `expectedCollection`, `actualCollection`) and flush cleanly.

## Files Likely to Change

- `mobile/src/infrastructure/sync/supabase-client.ts`
- `mobile/src/presentation/components/OfficeConfigModal.tsx`
- `mobile/src/presentation/utils/appUpdates.ts`
- `supabase/migrations/20261207000000_idempotent_immutable_settlement_upsert.sql`
- `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java`
- `mobile/src/infrastructure/sync/__tests__/cloud-sync-safety.test.ts`
- `desktop/src/test/java/com/cartera/parity/UnifiedMobileDesktopParityTest.java`

## Tests to Add or Update

- Mobile test proving `pushFullPortfolio` sends `ignoreDuplicates: true` for `daily_settlements`, survives `42501 IMMUTABLE_SETTLEMENT_VIOLATION`, and still uploads `cash_movements` & `financial_events`.
- Desktop test proving remote `SETTLED` hydration upgrades an existing open `CollectionSessionEntity` to `CERRADA` and advances `OperatingDateResolver` past the settled day.

## Risks & Considerations

- Strict financial immutability MUST NOT be weakened: any `DELETE` or any modification to `status`, `settlement_date`, `route_id`, or financial totals in `payload` (`actualCollection`, `expectedCollection`, `cashHandedOver`, `cashDifference`, `withdrawnToOffice`) MUST still raise `42501`.
