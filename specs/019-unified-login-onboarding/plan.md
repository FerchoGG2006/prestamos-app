# Implementation Plan: 019-unified-login-onboarding

## 1. Arquitectura y Decisiones Técnicas

### Desktop (JavaFX 21 + Spring Boot 3.4)
- **`OfficeLicensingService.java`**: Centralizar constantes comerciales (`VENDOR_WHATSAPP_PHONE = "573005390069"`, `VENDOR_WHATSAPP_DISPLAY = "+57 300 539 0069"`) y constructores puros `buildVendorAccessRequestUrl()` / `buildVendorPasswordSupportUrl(String username)`.
- **`RememberedLoginStore.java`** (nuevo en `com.cartera.infrastructure.security`): Persiste credenciales recordadas localmente bajo `%USERPROFILE%\.sistema-cartera\.remembered_login.dat` (o directorio configurable en tests) cifradas con `AES-256-GCM` + clave derivada `PBKDF2WithHmacSHA256` específica del equipo/usuario. Nunca escribe texto claro ni toca SQLite/Supabase.
- **`LoginView.java`**:
  - Mantener exactamente la paleta, tarjeta blanca y disposición visual actual.
  - Quitar el botón visible `btnVendorPanel`.
  - Instalar activador oculto de 5 clics en `wordmark` (ventana 2.5s) y atajo de teclado `Ctrl+Shift+K` (`KeyEvent.KEY_PRESSED`) sobre la vista/escena.
  - Reemplazar el campo simple de contraseña por contenedor con `PasswordField` + `TextField` sincronizados y botón `Ver` / `Ocultar` protegido con `UiLabels.keepFullText`.
  - Añadir `CheckBox("Recordar contraseña en este equipo")` cargando/guardando vía `RememberedLoginStore`.
  - Añadir debajo de la tarjeta los enlaces discretos `¿Olvidaste tu contraseña?` y `¿Quieres Kredia para tu oficina? Solicitar acceso por WhatsApp`, ambos protegidos con `UiLabels.keepFullText` / `UiLabels.ensureReadableButtons`.
- **`DashboardView.java` + `CarteraApplication.java`**:
  - Inyectar `CustomerRepository` en `DashboardView` para evaluar `isNewOffice` (`customerRepository.count() == 0`) solo para usuarios `ADMIN`.
  - Renderizar `welcomeBannerBox` descartable sobre `alertsContainer` usando clave `onboarding.welcome_banner.dismissed` en `SystemSettingRepository`.
- **`AppVersion.java`**: Subir a `1.2.11` (`2026-11-29`) para entrega OTA en 1 clic (`min_shell_version: 1.2.0`).

### Móvil (React Native / Expo / Web)
- **`mobile/src/core/utils/vendor-support.ts`** (nuevo):
  - Constantes `VENDOR_WHATSAPP_PHONE = '573005390069'`, `VENDOR_WHATSAPP_DISPLAY = '+57 300 539 0069'`.
  - Funciones puras `buildVendorAccessRequestUrl()`, `buildVendorPasswordSupportUrl(username?: string)` y `shouldShowNewOfficeWelcomeBanner({ role, activeRoleView, customersCount, loansCount, dismissed })`.
- **`mobile/src/presentation/views/auth/LoginView.tsx`**:
  - Mantener intacto el estilo visual, ojo de contraseña y checkbox de recordar.
  - Eliminar del login el botón heredado `"Configurar oficina y rutas (Requiere clave Admin)"`.
  - Añadir debajo de la tarjeta los enlaces `¿Olvidaste tu contraseña?` (modal/alerta con explicación cobrador vs admin + botón WhatsApp) y `¿Quieres Kredia para tu oficina? Solicitar acceso por WhatsApp`.
- **`mobile/App.tsx`**:
  - Mostrar banner de bienvenida descartable para `ADMIN` cuando `shouldShowNewOfficeWelcomeBanner(...)` sea `true`, con botones `"Configurar rutas y claves"` (`openOfficeConfig('RUTAS')`) y `"Ocultar"` (persistido en `safeStorage`).
- **`mobile/src/presentation/utils/appUpdates.ts`**: Subir `WEB_BUILD_LABEL` a `'web 1.2.36 (2026-11-29)'`.

## 2. Verificación
- Desktop: Nuevo `DesktopLoginOnboardingTest.java` validando cifrado `RememberedLoginStore` (sin texto plano en disco, borrado al desmarcar, roundtrip OK), URLs WhatsApp con `573005390069`, y regresión estructural en `LoginView` / `DashboardView` + suites existentes (`UiButtonReadabilityTest`, `SettlementOpeningBaseTest`, `DesktopFinancialJourneyTest`, `DesktopFullMobileParityTest`, `DesktopCloudSyncServiceTest`).
- Móvil: `npm run typecheck` (`tsc --noEmit`) + prueba unitaria en `mobile/src/core/utils/__tests__/vendor-support.test.ts` (ejecutada con node/tsx o test script) + `npm run test:finance`.
- Despliegue en vivo: Desktop OTA `v1.2.11` en Supabase Storage (`desktop-updates`), Mobile Web (`expo export --platform web` + `eas deploy --prod`), Android OTA (`eas update --branch preview --platform android`).
