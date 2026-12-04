# Security Policy — Kredia (Sistema de Cartera y Cobros)

## Versiones Soportadas

| Versión | Soporte de Seguridad |
|---|---|
| `1.2.x` (rama `main`) | Activo (parches OTA firmados con Ed25519 + migraciones SQLite/Supabase) |
| `< 1.2.0` | Sin soporte — actualizar a la última versión en `main` |

## Arquitectura de Seguridad Implementada

Kredia aplica controles de defensa en profundidad sobre tres capas:

1. **Identidad, Acceso y Sesiones**:
   - Derivación criptográfica de contraseñas `PBKDF2-HMAC-SHA256` con sal aleatoria de 128 bits (`PasswordHasher.java` y `mobile/src/core/utils/security.ts`).
   - Verificación en dos pasos opcional **2FA TOTP (RFC 6238)** con códigos de recuperación de un solo uso (`TotpMfaService.java`).
   - Bloqueo progresivo contra fuerza bruta (`LoginLockoutService.java`, 5 intentos / 15 minutos) en servidor, escritorio y móvil.
   - Control de acceso basado en roles (**RBAC**) reforzado a nivel de base de datos en Supabase con Row Level Security (**RLS**) estricto por `office_id`.
   - Protección de credenciales recordadas mediante **Windows DPAPI** en escritorio y almacén aislado `SecureVault` en móvil.
   - **Bloqueo automático por inactividad** en escritorio (`InactivityPolicy.java`) y **Contención Rápida de Incidentes** por cuenta/dispositivo (`IncidentContainmentService.java`).

2. **Integridad Financiera, Respaldos y Evidencia**:
   - Aritmética monetaria exacta (`BigDecimal` en Java / aritmética entera exacta en TypeScript; prohibido `double`/`float`).
   - Libro mayor *append-only* con encadenamiento criptográfico **Hash-Chain SHA-256** (`ImmutableLedgerService.java`) y asientos balanceados de **Partida Doble PUC** (`DoubleEntryAccountingService.java`).
   - Liquidaciones diarias cerradas inmutables tanto en SQLite como por trigger en Supabase.
   - Respaldos locales verificados (`VACUUM INTO` + `PRAGMA integrity_check` + `foreign_key_check`), réplica **3-2-1** a destino secundario (`DatabaseBackupService.java`) y paquetes cifrados autenticados **AES-256-GCM + PBKDF2** (`.kredia-backup`, `BackupEncryptionUtil.java`).
   - Exportación y verificación independiente de **Paquetes de Evidencia Forense** sellados con `manifest-sha256.json` (`ForensicEvidenceService.java`).

3. **Tránsito, Actualizaciones y Privacidad (Ley 1581 de 2012)**:
   - Sincronización LAN protegida con firma **HMAC-SHA256 anti-replay**, límite de tasa por IP y PIN de oficina.
   - Actualizaciones OTA verificadas con `SHA-256` y firma digital **Ed25519** (`OtaSignatureVerifier.java`).
   - Telemetría operativa sanitizada sin PII (`DesktopTelemetryService.java`) y gestión de derechos **ARCO / Habeas Data** (`HabeasDataArcoService.java`).

## Cómo Reportar una Vulnerabilidad

**Por favor, NO reportes vulnerabilidades de seguridad abriendo un Issue público en GitHub.**

1. Utiliza **GitHub Private Vulnerability Reporting** en la pestaña *Security → Advisories → Report a vulnerability* del repositorio (o contacta directamente al mantenedor del repositorio por canal privado).
2. Incluye en el reporte:
   - Descripción clara del vector de ataque y componente afectado (`desktop`, `mobile`, `supabase` o CI/CD).
   - Pasos reproducibles o prueba de concepto mínima.
   - Impacto estimado (confidencialidad, integridad financiera, disponibilidad o privacidad Ley 1581).
3. **Compromiso de respuesta**:
   - Acuse de recibo en menos de **48 horas hábiles**.
   - Evaluación de severidad y plan de remediación (vía `/speckit-bug-assess` → `/speckit-bug-fix` → `/speckit-bug-test`) dentro de **5 días hábiles**.
   - Publicación coordinada del parche antes de divulgar detalles públicos.

## Documentación Operativa Relacionada
- [Playbook de Respuesta ante Incidentes (Colombia)](docs/PLAYBOOK_RESPUESTA_INCIDENTES.md)
- [Matriz de Activos Críticos, Riesgos y KRI](docs/MATRIZ_ACTIVOS_Y_RIESGOS.md)
- [Guía de Continuidad Operativa y Respaldos 3-2-1](docs/GUIA_CONTINUIDAD_Y_RESPALDOS_321.md)
- [Marco de Titularidad Legal y Cumplimiento en Colombia](docs/TITULARIDAD_LEGAL_Y_LICENCIAMIENTO_COLOMBIA.md)
