# Contracts: Resiliencia Cibernética, Evidencia Forense y Continuidad 3-2-1

**Feature**: `021-cyber-resilience-and-repo-readiness` | **Date**: 2026-12-04

## 1. Contrato de Cifrado y Recuperación de Respaldos (`BackupEncryptionUtil` & `OfficeRecoveryService`)

- `BackupEncryptionUtil.encryptFile(Path plainZip, Path target, char[] passphrase)`:
  - **Precondición**: `plainZip` existente, `passphrase != null && passphrase.length >= 8`.
  - **Postcondición**: Escribe atómicamente (vía archivo `.partial` + `Files.move`) un contenedor `KRDB1` cifrado con `AES-256-GCM`.
- `BackupEncryptionUtil.decryptToTempFile(Path encryptedFile, char[] passphrase)`:
  - **Precondición**: Archivo con encabezado `KRDB1`, `passphrase != null && passphrase.length > 0`.
  - **Postcondición**: Retorna un `Path` temporal con el `.zip` descifrado solo si la etiqueta GCM es válida; si la clave es errónea o el archivo fue alterado, borra cualquier temporal y lanza `IllegalArgumentException`.
- `OfficeRecoveryService.exportEncryptedOffice(Path target, char[] passphrase)`:
  - Requiere rol administrativo (`FinancialAccess.manager()`).
  - Verifica integridad SQLite + SHA-256 de adjuntos antes de cifrar.
  - Elimina siempre el `.zip` plano intermedio en `finally`.
- `OfficeRecoveryService.runRecoveryDrill(Path source, char[] passphrase)`:
  - Requiere rol administrativo (`FinancialAccess.manager()`).
  - Soporta `.kredia-backup`, `.zip` y `.db`.
  - Ejecuta `inspect()` + verificación SHA-256 de adjuntos en carpeta temporal aislada y la elimina al finalizar.
  - Nunca modifica la BD activa ni archivos de la oficina en ejecución.

## 2. Contrato de Réplica 3-2-1 (`DatabaseBackupService`)

- `configureSecondaryBackupDirectory(Path dir)`:
  - Si `dir == null`, desactiva la réplica secundaria.
  - Si `dir` equivale a o está contenido en la carpeta de la BD activa o de `backups/`, lanza `IllegalArgumentException` (evita falsa redundancia en el mismo directorio).
- `snapshot(...)` / `createBackup(...)`:
  - Siempre crea y verifica primero el respaldo local primario.
  - Si `backup.secondary_dir` está configurado, intenta replicar el respaldo en modo *best-effort*:
    - Éxito → actualiza `backup.secondary_last_ok_at`, `backup.secondary_last_file`, limpia `backup.secondary_last_error`.
    - Fallo (disco desconectado, sin permisos) → actualiza `backup.secondary_last_error`, registra warning en log y **retorna normalmente** el respaldo primario.

## 3. Contrato de Evidencia Forense (`ForensicEvidenceService`)

- `exportEvidenceBundle(Path targetZip, LocalDate fromDate, LocalDate toDate, String reason)`:
  - Requiere rol administrativo (`FinancialAccess.manager()`).
  - `reason` obligatorio (no vacío).
  - Si `fromDate > toDate`, lanza `IllegalArgumentException`.
  - Genera `.zip` con los 5 archivos de evidencia + `manifest-sha256.json`.
  - Registra `EXPORTAR_EVIDENCIA_FORENSE` en `audit_log` y evento `FORENSIC_EXPORT` en telemetría.
- `verifyEvidenceBundle(Path bundleZip)`:
  - Valida presencia de `manifest-sha256.json`, verifica cada entrada listada, detecta archivos extra no listados y recalcula `bundleRootHash`.
  - Retorna `valid = true` únicamente cuando `discrepancies.isEmpty()`.

## 4. Contrato de Contención Rápida e Inactividad (`IncidentContainmentService` & `InactivityPolicy`)

- `containUserIncident(String targetUserId, String reason, boolean disableUser, String newPasswordOrBlank, boolean revokeLanAndCloud)`:
  - Requiere rol administrativo (`FinancialAccess.manager()`).
  - `reason` obligatorio.
  - Si `disableUser == true`: rechaza desactivar al actor actual o al último `ADMIN` activo.
  - Si `newPasswordOrBlank` no está vacío: requiere longitud `>= 6`, aplica `PasswordHasher.hash(...)` y limpia el contador de `LoginLockoutService`.
  - Si `revokeLanAndCloud == true`: revoca emparejamientos LAN locales y solicita revocación de sesiones en Supabase si hay sesión cloud configurada (sin fallar si está offline).
- `InactivityPolicy`:
  - `DEFAULT_TIMEOUT_MINUTES = 15`, `MIN_TIMEOUT_MINUTES = 0`, `MAX_TIMEOUT_MINUTES = 480`.
  - `isTimedOut(lastActivity, now, timeoutMinutes)`: retorna `false` si `timeoutMinutes <= 0`, `true` cuando `Duration.between(lastActivity, now) >= Duration.ofMinutes(timeoutMinutes)`.

## 5. Contrato de KRI de Seguridad (`SecurityKriService`)

- `evaluate(LocalDate asOfDate)`:
  - Nunca lanza excepción por repositorios vacíos o falta de internet.
  - Nunca incluye PII (cédulas, teléfonos, direcciones, contraseñas, tokens) en el reporte ni en recomendaciones.
  - Determinismo de severidad:
    - `CRITICO`: libro mayor alterado (`!ledgerVerified`) o `0` respaldos locales.
    - `ALTO`: alertas antifraude `HIGH > 0`, sin respaldo externo 3-2-1 configurado/disponible, respaldo externo > 7 días, o `>= 3` bloqueos por fuerza bruta activos.
    - `MEDIO`: admins sin 2FA, sin simulacro aprobado o > 30 días, timeout de inactividad desactivado (`0`), o `1–2` bloqueos activos.
    - `BAJO`: todos los controles saludables.
