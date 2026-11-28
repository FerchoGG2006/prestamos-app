# Bug Verification Report: `mobile-delete-customer`

**Verdict**: `verified`  
**Verified At**: 2026-11-28

## Verification Evidence
1. **Supabase Live Verification (`kredia-cartera`)**:
   - Applied `supabase/migrations/20261128000000_customer_deletion_tombstones.sql` with zero errors.
   - Verified `public.deleted_entities` exists, `public.delete_customer_completely` RPC exists, and all 5 `BEFORE INSERT` anti-resurrection triggers (`customers`, `loans`, `installments`, `payments`, `renewals`) are active.
2. **Mobile Automated Tests**:
   - `npm run typecheck`: 0 errors.
   - `npm run test:finance`: 100% PASS, including `cloud-sync-safety.test.ts` **46/46 assertions**:
     - `COBRADOR` rejected from `localStore.deleteCustomer`.
     - `ADMIN` deletion clears `cashMovements` referencing `payment.id` / `renewal.id` / `loan.id` / `customer.id` and persists tombstone.
     - Offline/stale-pull protection prevents customer resurrection before server confirmation.
     - Server confirmation clears local pending tombstone.
     - Remote tombstones (`deletedCustomerIds`) propagate customer deletion to other devices.
3. **Desktop Automated Tests & OTA Build**:
   - `.\gradlew.bat --no-daemon compileJava test --tests "com.cartera.sync.application.DesktopCloudSyncServiceTest" buildOtaPatch`: `BUILD SUCCESSFUL`.
   - Packaged `kredia-app-1.2.6.jar` (`1,382,835` bytes, SHA-256 `47b0420b05a768bc458111d7c82202eb7877c9d843377fe34187b8855b5913e2`).
4. **Deployments**:
   - Mobile Web `web 1.2.34` (`https://cartera-movil.expo.app`)
   - Android OTA (`preview`, `runtimeVersion: 1.2.2`)
   - Desktop OTA `v1.2.6` (`desktop-updates` bucket)
