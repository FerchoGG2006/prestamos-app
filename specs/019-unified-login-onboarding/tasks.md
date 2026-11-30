# Tasks: 019-unified-login-onboarding

- [x] T001 — Añadir constantes y constructores de soporte WhatsApp (`+57 300 539 0069`) en `desktop/src/main/java/com/cartera/infrastructure/licensing/OfficeLicensingService.java`
- [x] T002 — Crear `desktop/src/main/java/com/cartera/infrastructure/security/RememberedLoginStore.java` con almacenamiento local cifrado AES-256-GCM
- [x] T003 — Actualizar `desktop/src/main/java/com/cartera/ui/views/LoginView.java`: quitar botón visible "Acceso distribuidor", activar atajo oculto `Ctrl+Shift+K` + 5 clics en logo, añadir ver/ocultar contraseña, casilla recordar credenciales y enlaces `¿Olvidaste tu contraseña?` / `Solicitar acceso por WhatsApp`
- [x] T004 — Añadir banner opcional descartable de bienvenida para oficinas nuevas (`0` clientes, rol `ADMIN`) en `desktop/src/main/java/com/cartera/ui/views/DashboardView.java` y cablear `CustomerRepository` en `desktop/src/main/java/com/cartera/ui/CarteraApplication.java`
- [x] T005 — Actualizar `desktop/src/main/java/com/cartera/infrastructure/version/AppVersion.java` a `1.2.11`
- [x] T006 — Crear `mobile/src/core/utils/vendor-support.ts` con URLs de soporte/solicitud WhatsApp (`573005390069`) y lógica `shouldShowNewOfficeWelcomeBanner`
- [x] T007 — Actualizar `mobile/src/presentation/views/auth/LoginView.tsx`: retirar botón heredado "Configurar oficina y rutas" del login y añadir enlaces `¿Olvidaste tu contraseña?` + `Solicitar acceso por WhatsApp` preservando el diseño actual
- [x] T008 — Añadir banner opcional descartable de bienvenida para oficinas nuevas (`ADMIN`, `0` clientes) en `mobile/App.tsx` y actualizar `WEB_BUILD_LABEL` en `mobile/src/presentation/utils/appUpdates.ts`
- [x] T009 — Crear pruebas `desktop/src/test/java/com/cartera/ui/DesktopLoginOnboardingTest.java` y `mobile/src/core/utils/__tests__/vendor-support.test.ts`
- [x] T010 — Ejecutar verificación completa Desktop (`gradlew --no-daemon compileJava test buildOtaPatch`) y Móvil (`npm run typecheck`, `npm run test:finance`)
- [x] T011 — Publicar Desktop OTA `v1.2.11` en Supabase Storage, desplegar Móvil Web (`eas deploy --prod`) + Android OTA (`eas update`), verificar en vivo, hacer commit/push y auditar convergencia (`Converged`)
