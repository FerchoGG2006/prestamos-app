# Bug Verification Report: Android APK OTA Updates

**Slug**: `android-apk-ota-updates-stalled`  
**Date**: 2026-12-09  
**Result**: **verified**

## Automated Tests

- `mobile`: `npm run typecheck` -> **0 errors** (exit 0).
- `mobile`: `npm run test:finance` -> **100% PASS** (including `PASS route-sheet-pdf.test.ts (36/36 assertions)` verifying `expo-file-system/legacy` in both `route-sheet-pdf.ts` and `receipt-pdf.ts` plus `otaCheckInFlight` mutex and `startNativeOtaAutoUpdater` in `appUpdates.ts`; `cloud-sync-safety.test.ts` `86/86`; `RENEWAL_MATRIX` `1632` assertions).

## Live Production Verification

1. **EAS Channels (`eas channel:list`)**:
   - `preview` (`android`, `runtimeVersion: 1.2.2`) -> Group `3625fe95-c594-486b-9632-a3f709de388d` (`OTA 1.2.40`).
   - `production` (`android`, `runtimeVersion: 1.2.2`) -> Group `f219a192-a8ba-45c6-8513-7ccd14d0e081` (`OTA 1.2.40`).
2. **Direct Live HTTP Manifest Probe (`u.expo.dev`)**:
   - `preview` (`expo-platform: android`, `expo-runtime-version: 1.2.2`, `expo-channel-name: preview`) returned Update ID `01a25be1-be2a-7e8c-acf1-89e5f26ce328` (`createdAt: 2026-12-09T17:37:30.666Z`, `runtimeVersion: 1.2.2`, `branchName: preview`).
   - `production` (`expo-channel-name: production`) verified returning Update ID `01a25be3-248e-751f-b4aa-ee81578a040f`.
3. **Expo Web Hosting (`https://cartera-movil.expo.app`)**:
   - Verified serving `web 1.2.40 (2026-12-09)` (`index-273cda7566c69f73ede4b4fcb78bfbba.js`).
4. **Tenant Integrity**: `Inversiones el plancha` (`off-c995615df9`) was inspected strictly read-only (`SELECT`) and remains 100% untouched.
