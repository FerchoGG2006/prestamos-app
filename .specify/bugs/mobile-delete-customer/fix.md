# Bug Fix Record: `mobile-delete-customer`

## Root Causes Fixed
1. **Cloud Persistence & Tombstone Anti-Resurrection**:
   - Applied Supabase migration `20261128000000_customer_deletion_tombstones.sql`: created `public.deleted_entities` (strict office RLS), `private.current_session_actor()`, `SECURITY DEFINER` RPC `public.delete_customer_completely(p_customer_id, p_reason)` restricted to `ADMIN`/`SUPER_ADMIN`/`SUPERVISOR`, and `BEFORE INSERT` anti-resurrection triggers across `customers`, `loans`, `installments`, `payments`, and `renewals`.
   - Updated `local-store.ts`, `supabase-client.ts`, and `cloud-sync.ts`: persisted `pendingDeletedCustomerIds` tombstones offline, flushed deletions to `delete_customer_completely` before push/pull, and honored both local and remote `deletedCustomerIds` in `mergeCloudPortfolio`.
   - Updated `DesktopCloudSyncService.java` to fetch `deleted_entities` and purge tombstoned customers from SQLite during sync.
2. **iOS/Android Modal Collision**:
   - Added dismissal delay (`50ms` Web / `280ms` native) in `CustomerOptionsModal.tsx` and `App.tsx` between closing the options bottom-sheet modal and opening `ConfirmDeleteCustomerModal`.
3. **Orphan Cash Movements**:
   - `localStore.deleteCustomer` and `mergeCloudPortfolio` tombstone pruning now also remove cash movements referencing deleted `payment.id` and `renewal.id` rows.
4. **Role/Authorization Enforcement**:
   - Strictly gated `isAdmin` and `onDeleteCustomer` to `userRole === 'ADMIN'` across `App.tsx` and `TodayCollectionsView.tsx`, and enforced role checks in both `localStore.deleteCustomer` and PostgreSQL `delete_customer_completely`.
