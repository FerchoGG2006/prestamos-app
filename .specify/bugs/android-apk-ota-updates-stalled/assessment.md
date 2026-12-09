# Bug Assessment: Android APK Stuck on v1.2.18 (OTA Updates Not Reaching Android Devices)

**Slug**: `android-apk-ota-updates-stalled`  
**Date**: 2026-12-09  
**Severity**: High (Production Android fleet out of sync with Web/iOS and Desktop)  
**Tenant Safety Constraint**: Read-only inspection ONLY on `Inversiones el plancha` (`off-c995615df9`) — zero writes/modifications permitted or performed.

## Symptom

User reported that recent releases (`web 1.2.38`, `web 1.2.39`, printable 2-column Route Sheet PDF, resilient settlement cloud sync) are visible on iPhone (Expo Web Hosting), but installed Android APKs (verified on a controlled Android device and reflected in `Inversiones el plancha`) remain stuck showing `v1.2.18` without receiving updates.

## Diagnostic Evidence

### 1. EAS Channels & Builds (`eas channel:list` / `eas build:list --platform android`)
- **Latest Android APK**: Build `4df3b0a3-61e2-4aaa-9995-2ed04ca8c6c5` (`2026-11-25`, commit `728a47fb`, `version: 1.2.18`, `versionCode: 20`, `channel: preview`, `runtimeVersion: 1.2.2`, `SDK 57.0.0`). Download artifact URL in `version.json` is still live (`HTTP 200 OK`, `83,440,221` bytes).
- **Previous compatible APK**: Build `71cbe4da` (`2026-11-21`, `version: 1.2.3`, `versionCode: 7`, `channel: preview`, `runtimeVersion: 1.2.2`).
- **EAS Branch `preview`** (target of installed Android APKs): Last update Group `f3b7cb35-b5ae-488a-888c-ff295d23d9df` — `"fix(settlement): prevent collector session revert and duplicate daily settlements (web 1.2.37)"` (**1 week ago**).
- **EAS Branch `production`**: Last update Group `3fbdad70-caa9-427c-bdce-1d7265d05917` — `"fix(finance): correct renewal balances and zero-paperwork cases (21a3864)"` (**2 weeks ago**).
- **Binary Compatibility Check (`git diff 728a47fb..HEAD -- mobile/package.json mobile/eas.json`)**: **ZERO native dependency changes** since APK `v1.2.18`. Existing APKs on `runtimeVersion: 1.2.2` are 100% binary-compatible with immediate EAS OTA JS updates.

### 2. Read-Only Supabase Inspection of `Inversiones el plancha` (`off-c995615df9`)
- Query executed: Strictly read-only `SELECT` on `public.offices`, `private.office_sessions`, and `public.operational_telemetry`.
- Result:
  - `company_name`: `"Inversiones el plancha"`, `license_status`: `"ACTIVE"`, `sync_version`: `2636`, `updated_at`: `"2026-12-09T16:49:52Z"`.
  - Active session: `role: "ADMIN"`, `created_at: "2026-11-26T18:39:18Z"`, `expires_at: "2027-12-09T16:49:35Z"`, `device_id: null`, `device_label: null`.
  - `operational_telemetry`: **`[]` (0 rows)** — confirms the device is running code prior to `2026-11-30` (`d340922`), matching the stalled `preview` EAS branch (`web 1.2.37`).

### 3. Code-Level Defects Discovered
1. **Missing EAS Update publication on Android branches (`preview` and `production`)**: Recent deploys only executed `eas deploy --prod` (Web/iPhone PWA at `cartera-movil.expo.app`), never running `eas update --branch preview` / `--branch production`.
2. **Stale Android version display (`CURRENT_APP_VERSION = '1.2.18'` only)**: On Android, `OfficeConfigModal.tsx`, `App.tsx`, `LoginView.tsx`, and `appUpdates.ts` displayed only the static native binary version (`v1.2.18`) instead of the active OTA JS patch version (`OTA 1.2.40`), and `LoginView.tsx`'s bottom update button was a no-op on Android (`typeof window !== 'undefined'`).
3. **Concurrent `expo-updates` race & lack of periodic native OTA polling**: `Updates.checkForUpdateAsync()` could overlap between `ON_LOAD`, `useEffect`, and `AppState 'active'` without an in-flight mutex, and native Android lacked a periodic background OTA check when kept open all day.
4. **Expo SDK 57 `expo-file-system` breaking change in PDF viewers on Android**: Both `route-sheet-pdf.ts` and `receipt-pdf.ts` called `require('expo-file-system')` for `cacheDirectory`, `writeAsStringAsync`, and `getContentUriAsync`, which in `expo-file-system ~57.0.7` live exclusively under `expo-file-system/legacy`.

## Remediation Plan

1. Fix `mobile/src/presentation/utils/appUpdates.ts`:
   - Introduce unified `OTA_PATCH_VERSION = '1.2.40'` / `OTA_BUILD_DATE = '2026-12-09'`, `WEB_BUILD_LABEL = 'web 1.2.40 (2026-12-09)'`, and `getDisplayAppVersion()` (`v1.2.18 · OTA 1.2.40` on Android/iOS; `web 1.2.40 (2026-12-09)` on Web), keeping `CURRENT_APP_VERSION = '1.2.18'` / `CURRENT_VERSION_CODE = 20` intact so `checkApkVersion()` accurately compares native binary versions against `version.json`.
   - Guard `checkAndDownloadUpdate()` with an `otaCheckInFlight` mutex + `Updates.isEnabled` check + clear diagnostic message (`v1.2.18 · OTA 1.2.40 • Canal: <channel>`) on manual check.
   - Add `startNativeOtaAutoUpdater()` (periodic 10-minute silent OTA check on Android/iOS mirroring `startWebAutoUpdater()`).
2. Fix Android PDF export compatibility in `mobile/src/core/utils/route-sheet-pdf.ts` and `mobile/src/core/utils/receipt-pdf.ts` to prefer `require('expo-file-system/legacy')` (with fallback to `require('expo-file-system')`).
3. Surface exact Android OTA version + working 1-tap update action in `mobile/App.tsx`, `mobile/src/presentation/views/auth/LoginView.tsx`, `mobile/src/presentation/views/collector/TodayCollectionsView.tsx`, and `mobile/src/presentation/components/OfficeConfigModal.tsx`.
4. Add `ota:android:preview`, `ota:android:production`, and `ota:android` scripts to `mobile/package.json` so Web + Android OTA are always published together.
5. Publish EAS OTA Update `1.2.40` to **BOTH** `preview` and `production` branches (Android + iOS, `runtimeVersion: 1.2.2`), plus deploy matching `web 1.2.40` to Expo Web Hosting (`cartera-movil.expo.app`), commit/push to `origin/main`, and verify via `eas channel:list`, `eas update:list`, and live web check.
