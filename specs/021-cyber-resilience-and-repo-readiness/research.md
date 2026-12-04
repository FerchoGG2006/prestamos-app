# Phase 0 Research: Resiliencia Cibernética, Evidencia Forense, Continuidad 3-2-1 y Preparación GitHub

**Feature**: `021-cyber-resilience-and-repo-readiness` | **Date**: 2026-12-04

## Decision 1: Formato criptográfico de respaldo cifrado en escritorio (`.kredia-backup`)
- **Decision**: Contenedor binario versionado `KRDB1` con derivación de clave `PBKDF2WithHmacSHA256` (210.000 iteraciones, sal aleatoria de 128 bits) y cifrado autenticado `AES-256-GCM` (IV aleatorio de 96 bits, etiqueta de autenticación de 128 bits, encabezado completo como AAD), implementado 100% con JCA estándar de JDK 21 (`javax.crypto`).
- **Rationale**: Cero dependencias nuevas, protege tanto confidencialidad como integridad (cualquier alteración de 1 bit en encabezado o cuerpo lanza `AEADBadTagException`), cumple estándares OWASP/NIST SP 800-38D y evita exponer cédulas y adjuntos en USBs o nubes externas (Ley 1581 de 2012).
- **Alternatives considered**:
  - *ZIP con ZipCrypto tradicional*: Rechazado por ser criptográficamente débil y vulnerable a ataques de texto plano conocido.
  - *Librería externa Zip4j*: Rechazada para evitar ampliar la superficie de dependencias de terceros cuando JDK 21 provee `AES/GCM/NoPadding` nativo y auditado.

## Decision 2: Estrategia de réplica 3-2-1 sin acoplamiento bloqueante a operaciones financieras
- **Decision**: Persistir `backup.secondary_dir` y métricas (`backup.secondary_last_ok_at`, `backup.secondary_last_file`, `backup.secondary_last_error`, `backup.last_drill_at`, `backup.last_drill_summary`) en `system_setting`. Al ejecutar `DatabaseBackupService.snapshot(...)`, replicar en modo *best-effort* al destino secundario tras verificar `PRAGMA integrity_check` y `PRAGMA foreign_key_check`, aplicando la misma política de retención de 30 copias y validando que la ruta secundaria no apunte a la misma carpeta de la BD activa.
- **Rationale**: Garantiza que si la memoria USB o disco externo está desconectado durante el cierre diario, la liquidación financiera y el respaldo primario local nunca fallen; en cambio se registra el fallo de réplica y se refleja inmediatamente en el KRI de seguridad.
- **Alternatives considered**:
  - *Fallar el cierre si falta el disco externo*: Rechazado porque bloquearía la operación diaria de oficinas ante un olvido físico de USB.
  - *Nueva tabla SQL con migración Flyway*: Innecesaria para 6 claves de configuración simples; usar `system_setting` mantiene cero riesgo migratorio en oficinas activas.

## Decision 3: Cadena de custodia para Paquetes de Evidencia Forense
- **Decision**: Empaquetar en un archivo `.zip` auto-contenido: `metadata.json`, `audit-log.csv`, `ledger-integrity.json`, `fraud-alerts.json`, `security-kri.json` y `manifest-sha256.json` (con SHA-256 individual de cada archivo más `bundleRootHash` calculado sobre la lista canónica ordenada), acompañado de un método determinista `verifyEvidenceBundle(Path)` reutilizable desde UI y tests.
- **Rationale**: Produce evidencia auditable, legible por humanos y máquinas, verificable sin conexión y compatible con procedimientos de preservación de evidencia digital (Ley 1273 de 2009 / guías forenses).
- **Alternatives considered**:
  - *Solo exportar CSV plano de auditoría*: Rechazado porque carece de dictamen de hash-chain, alertas antifraude y verificación de integridad del expediente.

## Decision 4: Bloqueo por inactividad en JavaFX y contención rápida híbrida (local + nube)
- **Decision**:
  - Para inactividad: encapsular la lógica en `InactivityPolicy` (configurable 0–480 min, default 15 min) e instalar un `EventFilter` global en la `Scene` principal de `CarteraApplication` que actualice `lastActivity` ante eventos de teclado/ratón, verificado por un scheduler daemon cada 15 segundos.
  - Para contención rápida: crear `IncidentContainmentService` que ejecute en una sola operación administrativa (1) validación anti-autobloqueo y protección del último `ADMIN`, (2) desactivación opcional del usuario, (3) rotación opcional de contraseña con `PasswordHasher`, (4) revocación de emparejamientos LAN (`LanSyncServerService.revokePairings()`), (5) revocación de sesiones en nube vía `SupabaseRegistryClient.revokeUserSessions(...)` en modo *best-effort* offline-safe, y (6) trazabilidad en `audit_log` + `DesktopTelemetryService`.
- **Rationale**: Maximiza la velocidad de contención ante robo de teléfonos en ruta o PCs compartidos sin romper la operación offline de escritorio.

## Decision 5: Vigilancia de vulnerabilidades y preparación de repositorio GitHub
- **Decision**: Extender `.github/workflows/desktop-ci.yml` con un job `security-scan` (Trivy filesystem/dependency scan para Java/Gradle + Node/npm + detección de secretos y `npm audit`), añadir `.github/dependabot.yml` (Gradle, npm y GitHub Actions), `SECURITY.md`, `CONTRIBUTING.md`, plantillas YAML de Issues y PRs, documentación operativa en `docs/` y renovar `README.md` con enlaces 100% relativos.
- **Rationale**: Cero costo operativo (herramientas abiertas nativas de GitHub), cobertura continua de CVEs y cumplimiento de buenas prácticas open-source / enterprise en GitHub.
