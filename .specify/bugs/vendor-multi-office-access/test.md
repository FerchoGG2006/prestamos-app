# Bug Verification: Acceso multi-oficina y Panel Maestro de Oficinas (v1.2.12)

- **Slug**: `vendor-multi-office-access`
- **Tested**: 2026-11-30
- **Assessment**: ./assessment.md
- **Fix**: ./fix.md
- **Result**: partial

## Summary

La compilación completa, toda la suite de pruebas de Kredia Desktop (incluidos los 3 nuevos tests de acceso maestro y `DesktopLoginOnboardingTest`), el dry-run de la migración V7 sobre una copia exacta de la base de datos local y la instalación del parche OTA `v1.2.12` con verificación SHA-256 pasaron al 100%. Se marca como `partial` únicamente a la espera de que el usuario reinicie `SistemaCartera.exe` y confirme en pantalla el ingreso directo a **Inversiones El Moy** y regreso a **Inversiones FBV**.

## Checks Performed

| Check | Command / Action | Result | Notes |
|-------|------------------|--------|-------|
| Reproduction (root cause verification) | Consulta `audit_log` local + `vendor_list_offices` + `vendor_username_exists` en Supabase | pass | Confirmado que `Inversiones El Moy` (`off-1a6f77cf79`) fue creada con usuario `admin1` (no `admin moy`) y que el equipo distribuidor ya posee `cloud.vendor_secret_key`. |
| New / updated tests | `cd desktop && .\gradlew.bat test` (`OfficeLicensingServiceTest`) | pass | 3 nuevos tests de distribuidor, registro de admin y sesión maestra efímera aprobados. |
| Regression suite | `cd desktop && .\gradlew.bat test` (incluye `DesktopLoginOnboardingTest`, `DesktopCloudSyncServiceTest`, `FintechTier1HardeningTest`) | pass | BUILD SUCCESSFUL (exit code 0). |
| Flyway V7 migration compatibility | Dry-run de `V7__fintech_tier1_hardening.sql` sobre copia temporal de `~/.sistema-cartera/cartera.db` | pass | V1–V6 presentes; V7 aplicó limpiamente sin errores sobre copia real. |
| OTA Package & Local Staging | `.\gradlew.bat buildOtaPatch` + copia a `~/.sistema-cartera/updates/kredia-app-1.2.12.jar` y `active-ota.json` | pass | JAR de 1495 KB, SHA-256 `ce79d11667a031c76c86b250b3bdbda54fb0a69d4a7455d1e3cadc79c6beafee`, rollback a `1.2.11` preservado. |
| Interactive GUI confirmation on restarted app | Reabrir `SistemaCartera.exe` y probar clic en `Entrar a esta Oficina` | not-run | La instancia `v1.2.11` del usuario seguía abierta en pantalla; al cerrarla y reabrirla cargará `v1.2.12`. |

## Output Excerpts

```text
> Task :test
> Task :buildOtaPatch
OTA patch listo en: C:\Users\ASUS\prestamos-app-1\desktop\dist\ota
  JAR   : kredia-app-1.2.12.jar (1495 KB)
  SHA256: ce79d11667a031c76c86b250b3bdbda54fb0a69d4a7455d1e3cadc79c6beafee
  JSON  : latest.json (v1.2.12, min_shell=1.2.0)

BUILD SUCCESSFUL in 1m 52s
V7 DRY-RUN ON COPY OF REAL DB: PASSED 100%
```

## Residual Risks

- Mientras el usuario tenga abierta la ventana antigua `v1.2.11`, seguirá viendo la versión anterior hasta cerrarla y volver a abrir Kredia Desktop.
- Si el usuario prefiere que el administrador de **Inversiones El Moy** también pueda entrar con `admin moy` o `admin.moy` además de `admin1`, ahora puede crearlo en 3 segundos con el botón **Crear / Agregar Admin** en el Panel Maestro.

## Recommendation

Cerrar Kredia Desktop (`v1.2.11`), volver a abrirlo (arrancará automáticamente en `v1.2.12`), pulsar **Panel Maestro — Todas las Oficinas** y probar entrar con 1 clic a **Inversiones El Moy** y regresar a **Inversiones FBV**. Una vez confirmado en pantalla, el bug queda cerrado definitivamente.
