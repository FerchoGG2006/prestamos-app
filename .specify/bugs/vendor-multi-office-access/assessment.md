# Bug Assessment: Acceso multi-oficina bloqueado visualmente en "Inversiones FBV" y sin ingreso maestro desde el Panel Comercial

- **Slug**: `vendor-multi-office-access`
- **Created**: 2026-11-30
- **Source**: Reporte directo con captura de pantalla de Kredia Desktop v1.2.11 mostrando `Oficina: Inversiones FBV`, usuario `admin moy` y error `Credenciales incorrectas o usuario no registrado.`
- **Verdict**: valid
- **Severity**: high

## Report (verbatim)

> "Necesito que me soluciones esto. Ahí siempre nos debe aparecer Inversiones FBV porque ese prácticamente va a ser nuestro panel donde voy a crear todos los usuarios y registros y todo. Entonces tengo que acceder a todo, absolutamente todo, tanto a la creación de todo eso y a cualquier oficina que yo quiera porque yo voy a tener acceso a todo eso. Por favor, haz eso porque acabo de ingresar a una oficina y como aparece Inversiones FBV no puedo ingresar las credenciales que le di a esa oficina por eso. Así que soluciónalo, tenemos 20 minutos para eso, soluciónalo antes de 20 minutos."

## Symptom

1. Tras registrar la oficina **Inversiones El Moy** (`off-1a6f77cf79`) desde el Panel Comercial en el equipo principal de **Inversiones FBV**, el usuario intentó iniciar sesión con `admin moy` y recibió `Credenciales incorrectas o usuario no registrado.` mientras la pantalla mostraba el badge `Oficina: Inversiones FBV`.
2. El equipo del distribuidor maestro (Inversiones FBV) carece de un acceso directo y visible para:
   - Entrar con 1 clic a cualquier oficina registrada (`Inversiones FBV`, `Inversiones El Moy`, `Inversiones el plancha`, etc.) y volver a `Inversiones FBV` sin perder datos ni quedar atrapado en el login.
   - Ver claramente las credenciales creadas al registrar una oficina y poder agregar nuevos administradores o cobradores a cualquier oficina.
   - Identificar en todo momento dentro del escritorio qué oficina está activa.

## Reproduction

1. Consultar `audit_log` local en `~/.sistema-cartera/cartera.db`: el registro `2026-11-30T18:59:41` muestra `OFFICE_REGISTERED | off-1a6f77cf79 | Oficina registrada: Inversiones El Moy | Admin: admin1`.
2. Consultar `vendor_username_exists` en Supabase: `admin1 => True`, mientras `admin moy => False`. Al crear la oficina, `VendorLicensingDialog` solo mostraba el código de activación en una línea de estado y no un resumen de credenciales ni opción para entrar directo a la oficina.
3. En `LoginView.java:330`, el badge estático `Oficina: Inversiones FBV` induce a creer que el formulario solo autentica usuarios de Inversiones FBV, y oculta el acceso al Panel Comercial incluso cuando el equipo ya posee `cloud.vendor_secret_key`.
4. En `VendorLicensingDialog.java` y `CarteraApplication.java`, no existe botón `Entrar a esta Oficina`, ni `Crear / Agregar Admin`, ni indicador/selector de oficina activa en el panel principal para el distribuidor.
5. En `DesktopCloudSyncService.java:246-262` y `clearMutableOperationalTables()`, al cambiar de oficina no se realiza un push previo de cambios locales pendientes antes de reemplazar el token de sesión, ni se limpia `non_payment_visit` (tabla añadida en V7).

## Suspected Code Paths

- `desktop/src/main/java/com/cartera/ui/views/LoginView.java` — Badge `Oficina: ...` confuso y falta botón visible al Panel Maestro cuando `isDistributorDeviceConfigured()` es verdadero.
- `desktop/src/main/java/com/cartera/ui/views/VendorLicensingDialog.java` — Falta botón `Entrar a esta Oficina`, botón `Crear / Agregar Admin`, columnas Dueño/Ciudad y resumen claro de credenciales tras crear oficina.
- `desktop/src/main/java/com/cartera/infrastructure/licensing/OfficeLicensingService.java` — Falta `isDistributorDeviceConfigured()`, `registerAdminForOffice(...)` y emisión segura de sesión maestra por oficina usando las RPC existentes (`vendor_upsert_user` + `authenticate_kredia_user`).
- `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java` — Falta `enterOfficeAsMaster(RemoteOffice)`, sincronización previa al cambio de oficina antes de reemplazar el token y limpieza de `non_payment_visit` en `clearMutableOperationalTables()`.
- `desktop/src/main/java/com/cartera/ui/CarteraApplication.java` — Falta badge visible de la oficina activa en barra lateral/título y botón directo al Panel Maestro de Oficinas (solo en equipo distribuidor) con cambio de sesión en caliente.
- `desktop/src/main/java/com/cartera/ui/views/ConfigurationView.java` — Filtrar cuenta técnica de soporte maestro (`usr-vnd-*`) en la tabla de usuarios cliente y pasar callback de cambio de oficina al `VendorLicensingDialog`.

## Root Cause Hypothesis

**Confianza: alta.** Combinación de: (a) desfase de credencial al crear `Inversiones El Moy` (`admin1` creado vs `admin moy` ingresado sin resumen ni gestión de admins en Panel Comercial), (b) UX engañosa del badge `Oficina: Inversiones FBV` en Login, y (c) ausencia de flujo de acceso maestro multi-oficina desde el equipo del distribuidor que preserve los datos de Inversiones FBV y permita entrar/cambiar entre cualquier oficina en caliente.

## Proposed Remediation

**Preferred**:
1. En `OfficeLicensingService`: añadir `isDistributorDeviceConfigured()`, `registerAdminForOffice(...)` y `authenticateMasterAccessForOffice(RemoteOffice)` (generando contraseña efímera criptográfica para `usr-vnd-<officeId>` vía `vendor_upsert_user` + `authenticate_kredia_user` en Supabase en vivo).
2. En `DesktopCloudSyncService`: añadir `enterOfficeAsMaster(RemoteOffice)`, ejecutar sync previo antes de cambiar de oficina para cero pérdida de datos, limpiar `non_payment_visit` en `clearMutableOperationalTables()` preservando `cloud.vendor_secret_key` y `vendor.master_pin_hash`, e hidratar la oficina destino de forma transaccional y auditable.
3. En `VendorLicensingDialog`: mostrar columnas Dueño y Ciudad, botón principal **Entrar a esta Oficina**, botón **Crear / Agregar Admin**, y diálogo resumen copiable con usuario/contraseña/código y acceso directo al crear una oficina.
4. En `LoginView`: cambiar badge a `Última oficina: ...` / `Panel Maestro · Última sesión: ...` con nota aclaratoria de ingreso multi-oficina y botón directo `Panel Maestro (Todas las Oficinas)` visible únicamente si `isDistributorDeviceConfigured()`.
5. En `CarteraApplication` y `ConfigurationView`: mostrar siempre la oficina activa en el sidebar y título de ventana, añadir botón `Panel Maestro (Oficinas)` en la barra superior cuando es equipo distribuidor para entrar/cambiar de oficina en caliente, y ocultar `usr-vnd-*` de la lista de usuarios visibles a clientes.
6. Incrementar `AppVersion.CURRENT` a `1.2.12`, compilar y ejecutar pruebas (`gradlew test buildOtaPatch`), e instalar el parche OTA local en `~/.sistema-cartera/updates/` preservando rollback a `1.2.11`.

**Files likely to change**:
- `desktop/src/main/java/com/cartera/infrastructure/licensing/OfficeLicensingService.java`
- `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java`
- `desktop/src/main/java/com/cartera/ui/views/VendorLicensingDialog.java`
- `desktop/src/main/java/com/cartera/ui/views/LoginView.java`
- `desktop/src/main/java/com/cartera/ui/CarteraApplication.java`
- `desktop/src/main/java/com/cartera/ui/views/ConfigurationView.java`
- `desktop/src/main/java/com/cartera/infrastructure/version/AppVersion.java`
- `desktop/src/test/java/com/cartera/infrastructure/licensing/OfficeLicensingServiceTest.java`

**Tests to add or update**:
- Pruebas unitarias en `OfficeLicensingServiceTest` verificando `isDistributorDeviceConfigured()`, `registerAdminForOffice(...)`, `authenticateMasterAccessForOffice(...)` (incluyendo rechazo de oficina suspendida) y aislamiento multi-tenant al cambiar de oficina.

## Risks & Considerations

- **Aislamiento multi-tenant**: al cambiar de oficina en el equipo maestro se debe respaldar la BD local (`SWITCH_OFFICE_<id>`), sincronizar cambios pendientes de la oficina anterior antes de rotar el token y limpiar tablas operativas mutables sin borrar `cloud.vendor_secret_key` ni `vendor.master_pin_hash`.
- **Seguridad comercial**: los botones visibles del Panel Maestro solo se muestran si el equipo ya tiene `cloud.vendor_secret_key` configurado y siguen exigiendo el PIN maestro de vendedor; las oficinas clientes nunca los ven.
