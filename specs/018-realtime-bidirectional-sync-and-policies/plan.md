# Implementation Plan: 018-realtime-bidirectional-sync-and-policies

1. **Supabase (`20261128010000_realtime_sync_cursor.sql`)**:
   - Add `sync_version BIGINT NOT NULL DEFAULT 1` to `public.offices`.
   - `BEFORE UPDATE` trigger `trg_offices_bump_sync_version` on `public.offices`.
   - Statement-level `AFTER INSERT`, `AFTER UPDATE`, `AFTER DELETE` triggers using transition tables (`REFERENCING NEW/OLD TABLE AS changed_rows`) across `users`, `routes`, `customers`, `loans`, `installments`, `payments`, `renewals`, `cash_movements`, `daily_settlements`, `deleted_entities`.
   - `STABLE SECURITY DEFINER` RPC `public.get_office_sync_version()` scoped to `private.current_office_id()`.
2. **Mobile (`mobile/`)**:
   - Add `settingsUpdatedAt?: string` and `settingsLocalDirty?: boolean` to `OfficeCompanyConfig`.
   - `supabase-client.ts`: add `getOfficeSyncVersion()`, upgrade `upsertOffice()` with `includePolicies: boolean` so only Admin devices with `settingsLocalDirty` (or newer `settingsUpdatedAt`) write policy fields while still merging opening bases, promises, and visits safely.
   - `local-store.ts`: mark `settingsLocalDirty = true` & `settingsUpdatedAt = new Date().toISOString()` on policy/company edits; absorb ALL remote policy + company fields in `mergeCloudPortfolio()` when remote `settingsUpdatedAt >= local` or `!settingsLocalDirty`; enforce `allowRouteNewLoans`, `maxNewLoanLimit`, and `allowCollectorExpenses` for `COBRADOR` in `createLoan()` & `recordRouteExpense()`.
   - `cloud-sync.ts`: add `hasLocalDirtyChanges` tracking, `pullOnlyFromCloud()` (no-push fast path preventing ping-pong), 4-second foreground cursor watcher (`setForegroundActive(boolean)`), and record `lastKnownSyncVersion` after every push/pull.
   - `App.tsx`, `TodayCollectionsView.tsx`, `NewLoanModal.tsx`, `OfficeConfigModal.tsx`: hook foreground state to cursor watcher; enforce all 5 collector permissions live; bump `WEB_BUILD_LABEL` to `web 1.2.35 (2026-11-28)`.
3. **Desktop (`desktop/`)**:
   - `SupabaseRegistryClient.java`: add `fetchOfficeSyncVersion()` and `patchOfficeProfileAndSettings()`.
   - `DesktopCloudSyncService.java`: add `requestImmediateSync(Runnable onUpdated)` (400 ms debounced single-thread executor), `checkRemoteCursorAndSyncIfChanged()` (skips full pull if unchanged), sync `company_name`/`support_phone`/`city`/`settingsUpdatedAt`/`graceDays`/`receiptFooterMessage` bidirectionally.
   - `CarteraApplication.java` & `ConfigurationView.java`: wire `requestImmediateSync` on all data/settings mutations, run 4-second cursor check in background, refresh `ConfigurationView` when remote updates arrive; bump `AppVersion` to `1.2.7`.
4. **Tests & Deployment**:
   - Mobile `typecheck` + `test:finance` + new Spec 018 assertions.
   - Desktop `compileJava` + JUnit suite + `buildOtaPatch` (`v1.2.7`).
   - Deploy Web (`1.2.35`), Android OTA (`preview`), and Desktop OTA (`v1.2.7`).
