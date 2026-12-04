# Bug Fix: Acceso multi-oficina y Panel Maestro de Oficinas para Distribuidor (v1.2.12)

- **Slug**: `vendor-multi-office-access`
- **Fixed**: 2026-11-30
- **Assessment**: ./assessment.md
- **Status**: applied

## Summary

Se eliminó la apariencia de bloqueo en el Login (`Oficina: Inversiones FBV`) aclarando que admite credenciales de cualquier oficina, se habilitó el botón directo **Panel Maestro — Todas las Oficinas** en el Login y **Panel Maestro** en la barra superior (exclusivo del equipo con `cloud.vendor_secret_key`), y se implementó ingreso maestro 1-clic (**Entrar a esta Oficina**) más creación de administradores (**Crear / Agregar Admin**) y resumen copiable de credenciales en `VendorLicensingDialog`, con sincronización y respaldo automático previo al cambio de oficina.

## Changes

| File | Change | Notes |
|------|--------|-------|
| `desktop/src/main/java/com/cartera/infrastructure/licensing/OfficeLicensingService.java` | modified | Añadidos `MASTER_SUPPORT_USER_PREFIX`, `isDistributorDeviceConfigured()`, `registerAdminForOffice(...)` y `authenticateMasterAccessForOffice(RemoteOffice)` con contraseña efímera criptográfica de un solo uso y validación de licencia activa. |
| `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java` | modified | Añadido `enterOfficeAsMaster(RemoteOffice)` con sincronización previa y respaldo `SWITCH_OFFICE_<id>` antes de cambiar de oficina; limpieza de `non_payment_visit` en `clearMutableOperationalTables()`; omisión de `usr-vnd-*` en `pushLocalChangesToCloud`. |
| `desktop/src/main/java/com/cartera/ui/views/VendorLicensingDialog.java` | modified | Añadido constructor con callback de cambio de oficina, columnas Dueño y Ciudad, botón principal **Entrar a esta Oficina** (y doble clic en fila), botón **Crear / Agregar Admin**, y diálogo resumen copiable de credenciales al crear una oficina. |
| `desktop/src/main/java/com/cartera/ui/views/LoginView.java` | modified | Badge actualizado a `Panel Maestro · Última oficina: ...` / `Última oficina: ...` con nota aclaratoria de acceso multi-oficina y botón directo `Panel Maestro — Todas las Oficinas` visible únicamente en equipos con clave de distribuidor configurada. |
| `desktop/src/main/java/com/cartera/ui/CarteraApplication.java` | modified | Badge de oficina activa en sidebar, título dinámico de ventana `Kredia — <Oficina> (v1.2.12)`, botón `Panel Maestro` en barra superior (solo distribuidor) y `switchActiveOfficeSession(...)` para cambiar entre oficinas en caliente. |
| `desktop/src/main/java/com/cartera/ui/views/ConfigurationView.java` | modified | Cableado `setVendorOfficeSwitcher(...)` para cambiar de oficina desde Configuración y filtrado de cuentas técnicas `usr-vnd-*` en la tabla de usuarios cliente. |
| `desktop/src/main/java/com/cartera/infrastructure/version/AppVersion.java` | modified | Actualizada versión a `1.2.12` (`2026-11-30`). |
| `desktop/src/test/java/com/cartera/infrastructure/licensing/OfficeLicensingServiceTest.java` | added test | Añadidos 3 tests para `isDistributorDeviceConfigured()`, `registerAdminForOffice(...)` y `authenticateMasterAccessForOffice(...)` (incluyendo rechazo de oficina suspendida). |

## Diff Highlights

```java
// OfficeLicensingService.java — Acceso maestro con contraseña efímera y RLS real por oficina
registryClient.upsertAdminUser(
        url, key, supportUserId, officeId,
        "Distribuidor Maestro (Kredia)", supportUsername,
        PasswordHasher.hash(ephemeralPassword), VENDOR_WHATSAPP_DISPLAY
);
SupabaseRegistryClient.CloudAuthResponse authResp =
        registryClient.authenticateUser(url, key, supportUsername, ephemeralPassword);
```

## Tests Added or Updated

- `OfficeLicensingServiceTest::isDistributorDeviceConfiguredReflectsVendorSecretKey` — Verifica que los controles de distribuidor solo se habiliten si existe `cloud.vendor_secret_key`.
- `OfficeLicensingServiceTest::registerAdminForOfficeValidatesUniquenessAndHashesPassword` — Verifica creación de administradores adicionales por oficina con unicidad global y hash seguro.
- `OfficeLicensingServiceTest::authenticateMasterAccessCreatesEphemeralSessionAndRejectsSuspendedOffice` — Verifica emisión de sesión maestra efímera para oficina activa y rechazo seguro para oficinas suspendidas.

## Local Verification

- Commands run:
  - `cd desktop && .\gradlew.bat test buildOtaPatch` → PASS (exit code 0, 100% tests verdes, `kredia-app-1.2.12.jar` generado de 1495 KB)
  - Dry-run de `V7__fintech_tier1_hardening.sql` sobre copia temporal de `~/.sistema-cartera/cartera.db` → PASS (100% compatible con V1–V6 instalados)
  - Instalación OTA local en `~/.sistema-cartera/updates/kredia-app-1.2.12.jar` + `active-ota.json` (con rollback seguro a `1.2.11`)

## Deviations from Assessment

Ninguna.

## Follow-ups

- El usuario cierra y reabre Kredia Desktop (`SistemaCartera.exe`) para cargar `v1.2.12` al instante y confirmar visualmente el ingreso directo a **Inversiones El Moy** y retorno a **Inversiones FBV**.
- Opcionalmente publicar `desktop/dist/ota/kredia-app-1.2.12.jar` y `latest.json` a Supabase Storage con `scripts/publish-desktop-ota.ps1` si desea distribuir `v1.2.12` a otros equipos.
