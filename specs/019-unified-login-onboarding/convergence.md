# Convergence Audit: 019-unified-login-onboarding

- **Date**: 2026-11-29
- **Status**: **Converged**

## Verification Matrix

| Requirement | Implementation | Evidence | Status |
|---|---|---|---|
| RF-01 (Creación controlada + login directo Usuario/Contraseña) | `OfficeLicensingService.java`, `LoginView.java`, `LoginView.tsx` | Sin autorregistro público; inicio de sesión directo contra nube en ambos | Pass |
| RF-02 (Panel distribuidor invisible + `Ctrl+Shift+K` / 5 clics logo) | `LoginView.java` (`SECRET_LOGO_CLICKS = 5`, `KeyCode.K`) | `DesktopLoginOnboardingTest::loginViewHidesDistributorButtonAndIncludesParityControls` | Pass |
| RF-03 (Paridad Desktop: ver/ocultar clave + recordar cifrado AES-256-GCM) | `RememberedLoginStore.java`, `LoginView.java` | `DesktopLoginOnboardingTest::rememberedLoginStoreEncryptsCredentialsAndClearsCleanly` | Pass |
| RF-04 (Enlaces limpios + WhatsApp `+57 300 539 0069`; retiro setup heredado Móvil) | `LoginView.java`, `LoginView.tsx`, `vendor-support.ts` | `DesktopLoginOnboardingTest::vendorWhatsAppUrlsUseOfficialDistributorNumber` + `vendor-support.test.ts` | Pass |
| RF-05 (Banner opcional descartable en primer ingreso de oficina nueva) | `DashboardView.java`, `CarteraApplication.java`, `mobile/App.tsx` | `DesktopLoginOnboardingTest::welcomeBannerShowsOnlyForAdminInBrandNewUndismissedOffice` + `vendor-support.test.ts` | Pass |
| Regresión Desktop & Móvil | `gradlew --no-daemon test buildOtaPatch` (30/30 tests), `tsc --noEmit` (0 errors), `npm run test:finance` (all suites) | Build verde + OTA `v1.2.11` (`1,409,853` bytes) | Pass |
