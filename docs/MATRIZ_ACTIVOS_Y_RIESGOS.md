# Matriz de Activos Críticos, Riesgos Cibernéticos y Controles (KRI) — Kredia

**Versión:** 1.0  
**Alineación metodológica:** NIST CSF (Identificar, Proteger, Detectar, Responder, Recuperar), ISO/IEC 27005, ISO 22301 y lineamientos de gestión de riesgo digital en Colombia (MSPI / CONPES 3995 / Ley 1581 / Ley 1273).

---

## 1. Inventario y Clasificación de Activos Digitales Críticos

| ID | Activo Digital | Ubicación / Componente | Criticidad | Impacto si falla o se filtra | Controles Implementados en Kredia |
|---|---|---|---|---|---|
| **ACT-01** | Base de datos transaccional de cartera (`cartera.db`) | `%USERPROFILE%\.sistema-cartera\cartera.db` (SQLite + Flyway) | **CRÍTICO** | Pérdida de saldos, pagos, liquidaciones y datos de clientes | Transacciones ACID, `BigDecimal`, Hash-Chain SHA-256 (`ImmutableLedgerService`), Partida Doble PUC (`DoubleEntryAccountingService`), liquidaciones inmutables. |
| **ACT-02** | Respaldos locales y externos 3-2-1 | `backups/*.db`, paquetes `.kredia-backup` y destino secundario USB/nube | **CRÍTICO** | Imposibilidad de recuperación ante ransomware o exposición masiva de PII | Snapshots `VACUUM INTO` con `PRAGMA integrity_check` y `foreign_key_check`, cifrado autenticado `AES-256-GCM` (`BackupEncryptionUtil`), réplica 3-2-1 (`DatabaseBackupService`), simulacros no destructivos (`OfficeRecoveryService`). |
| **ACT-03** | Credenciales, secretos y sesiones | `app_user`, `user_mfa`, `RememberedLoginStore`, `SecureVault` móvil, `private.office_sessions` | **CRÍTICO** | Suplantación administrativa, desvío de recaudos, escalamiento de privilegios | `PBKDF2-HMAC-SHA256`, 2FA TOTP RFC 6238, bloqueo fuerza bruta (`LoginLockoutService`), DPAPI/ACL Windows, RBAC en servidor Supabase, contención rápida (`IncidentContainmentService`), cierre por inactividad (`InactivityPolicy`). |
| **ACT-04** | Adjuntos de clientes (cédulas, fotos, pagarés) | `%USERPROFILE%\.sistema-cartera\attachments\` | **CRÍTICO** | Exposición directa de datos personales sensibles (Ley 1581) | Verificación de integridad `SHA-256` por archivo (`AttachmentService`), empaquetado cifrado `.kredia-backup`, anonimización ARCO (`HabeasDataArcoService`). |
| **ACT-05** | Canal de sincronización LAN y Nube | `LanSyncServerService`, `DesktopCloudSyncService`, Supabase RLS | **IMPORTANTE** | Manipulación en tránsito, fuga inter-oficina o desincronización de rutas | Firma `HMAC-SHA256` anti-replay + rate limiting IP + PIN LAN, RLS estricto por `office_id` en Supabase, Delta Sync incremental. |
| **ACT-06** | Canal de actualizaciones automáticas (OTA) | `DesktopOtaService`, `OtaSignatureVerifier`, `desktop-version.json` | **IMPORTANTE** | Ejecución de binarios alterados (ataque a cadena de suministro) | Verificación de `SHA-256` obligatoria + verificación de firma digital `Ed25519` en manifiestos OTA. |
| **ACT-07** | Bitácora de auditoría y evidencia forense | `audit_log`, `operational_telemetry`, `ForensicEvidenceService` | **IMPORTANTE** | Pérdida de trazabilidad ante fraude interno o litigio | Registro *append-only*, telemetría sin PII (`DesktopTelemetryService`), exportación forense sellada con `manifest-sha256.json`. |

---

## 2. Matriz de Riesgos (Probabilidad × Impacto, Escala 3×3)

Escala: **1 = Baja**, **2 = Media**, **3 = Alta** · Nivel = `Probabilidad × Impacto` (`1–2 Bajo`, `3–4 Medio`, `6 Alto`, `9 Crítico`).

| ID | Amenaza / Vector | Activos | Prob. | Imp. | Riesgo Inherente | Controles Preventivos | Controles Detectivos | Controles Correctivos | Riesgo Residual |
|---|---|---|---|---|---|---|---|---|---|
| **RSK-01** | **Ransomware / malware** en PC de oficina (phishing o USB) | ACT-01, ACT-02, ACT-04 | 2 | 3 | **6 (ALTO)** | Destino secundario 3-2-1 aislado + respaldos `.kredia-backup` cifrados + principio de mínimo privilegio Windows | KRI de antigüedad de copia 3-2-1 y verificación `PRAGMA integrity_check` | Recuperación limpia desde copia 3-2-1 validada con simulacro + Playbook Escenario B | **2 (BAJO)** |
| **RSK-02** | **Robo o extravío de celular de cobrador** en ruta | ACT-03, ACT-05 | 3 | 3 | **9 (CRÍTICO)** | `SecureVault` móvil, bloqueo por fuerza bruta, RBAC estricto en servidor (cobrador no edita políticas) | Alertas antifraude (cobros fuera de horario, reversos múltiples) y registro de dispositivos | **Contención Rápida** en 1 flujo (`IncidentContainmentService`): desactiva usuario + revoca LAN y nube + rota clave | **3 (MEDIO)** |
| **RSK-03** | **Robo o filtración de copia de seguridad en USB** | ACT-02, ACT-04 | 2 | 3 | **6 (ALTO)** | Cifrado autenticado `AES-256-GCM` + `PBKDF2` (210k iteraciones, AAD en encabezado) | Rechazo determinista ante alteración de 1 byte o contraseña errónea | Rotación de credenciales + evaluación reporte SIC (Ley 1581) | **2 (BAJO)** |
| **RSK-04** | **Alteración maliciosa directa de SQLite** (fraude interno) | ACT-01, ACT-07 | 1 | 3 | **3 (MEDIO)** | Liquidaciones inmutables, RBAC, cierre automático por inactividad en escritorio | Hash-Chain `SHA-256` (`ImmutableLedgerService`), Partida Doble PUC y `FraudDetectionService` | Exportación de **Evidencia Forense** sellada (`ForensicEvidenceService`) + contención de cuenta | **1 (BAJO)** |
| **RSK-05** | **Ataque de fuerza bruta o credenciales débiles en Admin** | ACT-03 | 2 | 3 | **6 (ALTO)** | `PBKDF2-HMAC-SHA256`, bloqueo temporal (5 fallos / 15 min), 2FA TOTP opcional | KRI de cobertura 2FA y conteo de cuentas bloqueadas en `SecurityKriService` | Activación obligatoria de 2FA + rotación de contraseña y revocación de sesiones | **2 (BAJO)** |
| **RSK-06** | **PC de oficina desatendido con sesión abierta** | ACT-01, ACT-03 | 3 | 2 | **6 (ALTO)** | Cierre automático por inactividad configurable (`InactivityPolicy`, defecto 15 min) | Evento auditable `AUTO_LOGOUT_INACTIVIDAD` y KRI de configuración | Reautenticación obligatoria con credencial (+ 2FA si aplica) | **2 (BAJO)** |
| **RSK-07** | **Vulnerabilidades (CVEs) en dependencias de terceros** | ACT-01, ACT-05, ACT-06 | 2 | 2 | **4 (MEDIO)** | Dependabot semanal (Gradle, npm, GitHub Actions) | Escaneo automatizado Trivy + `npm audit` en `.github/workflows/desktop-ci.yml` | Actualización controlada de dependencias y despliegue OTA firmado | **2 (BAJO)** |

---

## 3. Indicadores Clave de Riesgo (KRI) y Umbrales Operativos

Evaluados automáticamente en tiempo real dentro de Kredia Desktop (**Informes y Auditoría → BI y Riesgo → Postura de Ciberseguridad**) mediante `SecurityKriService`:

| KRI | Verde (`BAJO`) | Amarillo (`MEDIO`) | Naranja (`ALTO`) | Rojo (`CRÍTICO`) |
|---|---|---|---|---|
| **Integridad Libro Mayor (Hash-Chain + PUC)** | `VERIFICADO` | — | — | `ALTERADO` / Descuadre |
| **Respaldos locales verificados** | `>= 1` reciente | — | — | `0` copias |
| **Copia externa 3-2-1 (USB/Nube)** | Configurada, conectada y `<= 7 días` | — | No configurada, desconectada o `> 7 días` | — |
| **Simulacro de restauración** | Aprobado en últimos `30 días` | Pendiente o `> 30 días` | — | — |
| **Cobertura 2FA en Administradores** | `100%` | `< 100%` | — | — |
| **Cuentas bloqueadas por fuerza bruta** | `0` | `1–2` | `>= 3` | — |
| **Alertas antifraude severidad ALTA** | `0` | — | `>= 1` | — |
| **Bloqueo por inactividad en escritorio** | `1–480 min` (rec. `15 min`) | `0` (desactivado) | — | — |

---

## 4. Ciclo de Revisión Continua
- **Semanal:** revisar tablero de KRI en Desktop y alertas de Dependabot/Trivy en GitHub.
- **Mensual:** ejecutar un **Simulacro de Restauración** sobre la copia externa más reciente.
- **Trimestral:** revisar usuarios activos/inactivos, cobertura 2FA de administradores y actualización de esta matriz ante nuevas funcionalidades.
