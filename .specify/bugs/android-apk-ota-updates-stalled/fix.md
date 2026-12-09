# Bug Fix: Android APK Stuck on v1.2.18 (OTA Updates & SDK 57 Compatibility)

**Slug**: `android-apk-ota-updates-stalled`  
**Date**: 2026-12-09  
**Assessment**: [assessment.md](file:///c:/Users/ASUS/prestamos-app-1/.specify/bugs/android-apk-ota-updates-stalled/assessment.md)

## Changes Applied

1. **Android OTA Update Hardening & Unified Version Display** ([appUpdates.ts](file:///c:/Users/ASUS/prestamos-app-1/mobile/src/presentation/utils/appUpdates.ts)):
   - Added `OTA_PATCH_VERSION = '1.2.40'`, `OTA_BUILD_DATE = '2026-12-09'`, `WEB_BUILD_LABEL = 'web 1.2.40 (2026-12-09)'`, and `getDisplayAppVersion()` (shows `v1.2.18 · OTA 1.2.40` on Android/iOS APK and `web 1.2.40 (2026-12-09)` on Web, while preserving `CURRENT_APP_VERSION = '1.2.18'` / `CURRENT_VERSION_CODE = 20` for native APK binary comparison against `version.json`).
   - Added `otaCheckInFlight` concurrency mutex + `Updates.isEnabled` check + clear channel diagnostic message in `checkAndDownloadUpdate`.
   - Added `startNativeOtaAutoUpdater()` for automatic 10-minute silent OTA polling on Android/iOS devices kept open all day.
2. **Expo SDK 57 Native Android PDF Fix** ([route-sheet-pdf.ts](file:///c:/Users/ASUS/prestamos-app-1/mobile/src/core/utils/route-sheet-pdf.ts), [receipt-pdf.ts](file:///c:/Users/ASUS/prestamos-app-1/mobile/src/core/utils/receipt-pdf.ts)):
   - Switched native Android/iOS PDF writer to prefer `require('expo-file-system/legacy')` (with fallback to `require('expo-file-system')`) so `cacheDirectory`, `writeAsStringAsync`, and `getContentUriAsync` execute cleanly on Expo SDK 57 APKs.
3. **Android UI Version Visibility & 1-Tap OTA Check** ([App.tsx](file:///c:/Users/ASUS/prestamos-app-1/mobile/App.tsx), [TodayCollectionsView.tsx](file:///c:/Users/ASUS/prestamos-app-1/mobile/src/presentation/views/collector/TodayCollectionsView.tsx), [LoginView.tsx](file:///c:/Users/ASUS/prestamos-app-1/mobile/src/presentation/views/auth/LoginView.tsx), [OfficeConfigModal.tsx](file:///c:/Users/ASUS/prestamos-app-1/mobile/src/presentation/components/OfficeConfigModal.tsx)):
   - Wired `startNativeOtaAutoUpdater()` at app boot.
   - Surfaced `getDisplayAppVersion()` (`v1.2.18 · OTA 1.2.40`) on Admin Home bar, Login screen bottom pill (now wired to `checkAllUpdates({ silent: false })` on Android instead of Web-only no-op), Operations menu, and Office Config modal.
4. **Repeatable Android OTA Release Scripts** ([package.json](file:///c:/Users/ASUS/prestamos-app-1/mobile/package.json)):
   - Added `ota:android:preview` and `ota:android:production` scripts with `--environment` and `--non-interactive`.
5. **Published Live OTA Updates**:
   - **Android EAS `preview` (`runtimeVersion: 1.2.2`)**: Update Group `3625fe95-c594-486b-9632-a3f709de388d` / Update ID `01a25be1-be2a-7e8c-acf1-89e5f26ce328`.
   - **Android EAS `production` (`runtimeVersion: 1.2.2`)**: Update Group `f219a192-a8ba-45c6-8513-7ccd14d0e081` / Update ID `01a25be3-248e-751f-b4aa-ee81578a040f`.
   - **Expo Web Hosting (`https://cartera-movil.expo.app`)**: Promoted matching `web 1.2.40 (2026-12-09)` (`index-273cda7566c69f73ede4b4fcb78bfbba.js`).
6. **Tenant Safety**: Zero modifications made to `Inversiones el plancha` (`off-c995615df9`).
