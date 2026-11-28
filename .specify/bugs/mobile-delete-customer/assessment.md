# Bug Assessment: Mobile Delete Customer (`mobile-delete-customer`)

**Slug**: `mobile-delete-customer`  
**Reported**: 2026-11-28  
**Symptom**: Deleting a customer in Mobile fails to persist / customer reappears seconds later, confirmation modal can fail to open on iOS/Android from the options sheet, orphan cash movements remain, and collectors could see the delete action.

## Root Causes (Verified in Code)
1. **No Server Deletion + Sync Resurrection (`local-store.ts:2692`, `App.tsx:726`, `cloud-sync.ts`)**:
   - `localStore.deleteCustomer()` only deleted the customer from local storage and never deleted them in Supabase.
   - ~800 ms later, real-time `cloudSyncEngine.syncBidirectional()` pushed remaining rows and pulled `public.customers`/`loans`/`installments`/`payments` from Supabase, where `mergeCloudPortfolio()` (`mergeById`) resurrected the deleted customer immediately.
   - Furthermore, Desktop (`DesktopCloudSyncService.java`) also lacked tombstone awareness and would re-upsert deleted customers every 15s.
2. **Modal-on-Modal Presentation Collision (`CustomerOptionsModal.tsx:107-110`, `App.tsx:713-718`)**:
   - Calling `onClose()` on `CustomerOptionsModal` (`<Modal animationType="slide">`) and `setDeleteCustomerModalData({ visible: true })` (`<Modal animationType="fade">`) in the exact same render tick causes iOS/Android React Native modal dismissal to drop the second modal presentation.
3. **Orphan Cash Movements (`local-store.ts:2735`)**:
   - Filtering `this.cashMovements` checked only `customerLoanIds` and `customerId`, leaving behind `COLLECTION`, `PAYMENT_REVERSAL`, and `RENEWAL_DISBURSEMENT` cash rows whose `referenceId` was a deleted `payment.id` or `renewal.id`.
4. **Role/Authorization Leak (`App.tsx:730,1044,1255,2221-2222`, `TodayCollectionsView.tsx:2209`)**:
   - `isAdmin={true}` and `onDeleteCustomer={handleDeleteCustomer}` were passed unconditionally regardless of `userRole === 'ADMIN'`, and `localStore.deleteCustomer` was invoked with hardcoded `'ADMIN'`.

## Remediation
1. **Supabase (`20261128000000_customer_deletion_tombstones.sql`)**:
   - Create `public.deleted_entities` with strict office RLS.
   - Add `private.current_session_info()` and `SECURITY DEFINER` RPC `public.delete_customer_completely(p_customer_id, p_reason)` restricted to `ADMIN`/`SUPER_ADMIN`/`SUPERVISOR`, atomically recording tombstones, voiding `official_receipts`, cleaning dependent rows and `offices.settings` promises/visits.
   - Add `BEFORE INSERT` anti-resurrection triggers on `customers`, `loans`, `installments`, `payments`, `renewals` that silently ignore (`RETURN NULL`) stale-device upserts for tombstoned customers/loans.
2. **Mobile (`local-store.ts`, `supabase-client.ts`, `cloud-sync.ts`, `App.tsx`, `CustomerOptionsModal.tsx`, `TodayCollectionsView.tsx`)**:
   - Persist `pendingDeletedCustomerIds` tombstone queue in `localStore`, clean all `paymentId`/`renewalId` cash movements, honor tombstones in `mergeCloudPortfolio`, flush pending deletions to `delete_customer_completely` in `cloudSyncEngine` before push/pull, and apply server tombstones on pull.
   - Fix modal transition delay (`CustomerOptionsModal` -> `ConfirmDeleteCustomerModal`) so iOS/Android always opens the confirmation modal reliably.
   - Strictly restrict delete UI & handler to `userRole === 'ADMIN'`.
3. **Desktop (`DesktopCloudSyncService.java`)**:
   - Fetch `deleted_entities` during `hydrateOfficeFromCloud` and cleanly purge tombstoned customers and their dependents from SQLite so Mobile deletions stay deleted across Desktop too.
