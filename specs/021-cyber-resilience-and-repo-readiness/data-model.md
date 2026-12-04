# Data Model: Resiliencia Cibernética, Evidencia Forense y Continuidad 3-2-1

**Feature**: `021-cyber-resilience-and-repo-readiness` | **Date**: 2026-12-04

## 1. Claves Persistidas en `system_setting` (sin migración destructiva)

| Key | Tipo / Formato | Valor por defecto | Reglas de validación |
|---|---|---|---|
| `backup.secondary_dir` | Ruta absoluta del sistema de archivos | `""` (no configurado) | Debe ser distinta y no subcarpeta de la carpeta de la BD activa ni de `backups/`. |
| `backup.secondary_last_ok_at` | ISO-8601 (`Instant`) | `""` | Actualizado solo tras copia verificada en destino secundario. |
| `backup.secondary_last_file` | Nombre de archivo | `""` | Nombre del último archivo replicado. |
| `backup.secondary_last_error` | Texto descriptivo corto | `""` | Se limpia a `""` al completar una réplica exitosa. |
| `backup.last_drill_at` | ISO-8601 (`Instant`) | `""` | Actualizado únicamente cuando `runRecoveryDrill()` retorna `passed = true`. |
| `backup.last_drill_summary` | Texto resumen | `""` | Conteos y archivo verificado en el último simulacro. |
| `security.inactivity_timeout_minutes` | Entero (`0..480`) | `15` | `0` = desactivado; valores `< 0` o `> 480` se rechazan. |

## 2. Formato Binario del Contenedor Cifrado (`.kredia-backup`)

| Offset | Longitud | Campo | Restricción |
|---|---|---|---|
| `0` | 8 bytes | `MAGIC` | Literal ASCII `"KRDB1\0\0\0"` (`4B 52 44 42 31 00 00 00`) |
| `8` | 4 bytes | `ITERATIONS` | Entero big-endian; mínimo `100_000`, actual `210_000` |
| `12` | 16 bytes | `SALT` | Bytes aleatorios (`SecureRandom`) únicos por archivo |
| `28` | 12 bytes | `IV` | Nonce GCM de 96 bits (`SecureRandom`) único por archivo |
| `40` | `N` bytes | `CIPHERTEXT + TAG` | `AES-256-GCM` (tag de 128 bits) con los bytes `[0..39]` como AAD |

- **Regla de contraseña**: Al cifrar, `passphrase.length >= 8`; rechaza contraseñas vacías o cortas.
- **Regla de fallo determinista**: Cualquier cambio de 1 byte en encabezado o carga útil falla con error de integridad/clave inválida y nunca deja archivos temporales descifrados en disco.

## 3. Estructura del Paquete de Evidencia Forense (`evidencia-forense-*.zip`)

- `metadata.json`: `{ exportId, officeName, appVersion, generatedAt, actorUserId, actorUsername, fromDate, toDate, reason }`
- `audit-log.csv`: columnas `id,created_at,user_id,action,entity_type,entity_id,previous_value,new_value,reason` (escapado RFC 4180; nunca incluye contraseñas ni tokens).
- `ledger-integrity.json`: serialización de `ImmutableLedgerService.LedgerIntegrityReport`.
- `fraud-alerts.json`: lista de `FraudDetectionService.FraudAlert`.
- `security-kri.json`: serialización de `SecurityKriService.SecurityKriReport`.
- `manifest-sha256.json`: `{ algorithm: "SHA-256", generatedAt, files: { "<entry>": "<64-hex>" }, bundleRootHash: "<64-hex>" }`.

## 4. Modelos de Dominio en Memoria (Java Records)

- `DatabaseBackupService.BackupContinuityStatus`: `(int localBackupCount, String lastLocalBackupAt, String secondaryDir, boolean secondaryDirConfigured, boolean secondaryDirAvailable, String lastSecondaryBackupAt, String lastSecondaryError, String lastDrillAt, String lastDrillSummary, Long daysSinceExternalBackup)`
- `OfficeRecoveryService.DrillResult`: `(boolean passed, boolean encrypted, Validation validation, int attachmentsVerified, String sha256, String executedAt, String summary)`
- `ForensicEvidenceService.EvidenceExportResult`: `(Path targetFile, String exportId, int auditEventsCount, int fraudAlertsCount, boolean ledgerVerified, String bundleRootHash, String generatedAt)`
- `ForensicEvidenceService.EvidenceVerificationResult`: `(boolean valid, int filesVerified, List<String> discrepancies, String bundleRootHash, String summary)`
- `IncidentContainmentService.ContainmentReport`: `(String targetUserId, String targetUsername, boolean localUserDisabled, boolean passwordRotated, boolean lanPairingsRevoked, boolean cloudSessionsRevoked, String cloudNote, String auditId, String executedAt)`
- `SecurityKriService.SecurityKriReport`: `(RiskLevel riskLevel, String evaluatedAt, int localBackupCount, Long hoursSinceLocalBackup, boolean externalBackupConfigured, boolean externalBackupAvailable, Long daysSinceExternalBackup, Long daysSinceLastDrill, boolean ledgerVerified, int activeAdminsCount, int adminsWith2faCount, int activeLockoutsCount, int highSeverityFraudAlertsCount, int totalFraudAlertsCount, int inactivityTimeoutMinutes, List<String> recommendations)`

## 5. Eventos de Auditoría Nuevos (`audit_log.action`)

- `EXPORTAR_OFICINA_CIFRADA` (`OFFICE_BACKUP`)
- `SIMULACRO_RECUPERACION` (`OFFICE_RECOVERY`)
- `CONFIGURAR_RESPALDO_321` (`SYSTEM_SETTING`)
- `EXPORTAR_EVIDENCIA_FORENSE` (`FORENSIC_EVIDENCE`)
- `CONTENCION_INCIDENTE` (`APP_USER`)
- `AUTO_LOGOUT_INACTIVIDAD` (`APP_USER`)
