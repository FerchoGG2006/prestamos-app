# Kredia — Sistema de Cartera y Cobros (Windows Desktop + App de Ruta)

[![CI & Security](https://github.com/FerchoGG2006/prestamos-app/actions/workflows/desktop-ci.yml/badge.svg)](https://github.com/FerchoGG2006/prestamos-app/actions/workflows/desktop-ci.yml)
![Java 21 LTS](https://img.shields.io/badge/Java-21%20LTS-007396?logo=openjdk&logoColor=white)
![JavaFX 21](https://img.shields.io/badge/UI-JavaFX%2021%20Nativo-2563eb)
![Spring Boot 3.4](https://img.shields.io/badge/Spring%20Boot-3.4.2-6db33f?logo=springboot&logoColor=white)
![SQLite + Flyway](https://img.shields.io/badge/DB-SQLite%20%2B%20Flyway-003b57?logo=sqlite&logoColor=white)
![Spec Kit SDD](https://img.shields.io/badge/Workflow-GitHub%20Spec%20Kit-0f172a)

Plataforma nativa de escritorio para administración de cartera, microcréditos, multi-ruta, tesorería, liquidación diaria y cumplimiento operativo en Colombia, acompañada de aplicación móvil de cobradores y sincronización bidireccional (LAN protegida y Supabase multi-oficina).

> **Principio rector de arquitectura:** **Kredia Desktop es 100% nativo en JavaFX 21 + Spring Boot 3.4 + SQLite** (sin Electron, Tauri, WebView ni UI web). Todos los montos operan con aritmética exacta (`BigDecimal`), libro mayor inmutable encadenado criptográficamente y partida doble PUC.

---

## Arquitectura del Repositorio

```text
prestamos-app-1/
├── desktop/                # Aplicación nativa Windows (Java 21, JavaFX 21, Spring Boot 3.4, SQLite, Flyway)
├── mobile/                 # App operativa de cobradores en ruta (Expo / React Native / TypeScript)
├── supabase/migrations/    # Migraciones SQL idempotentes con RLS estricto multi-oficina y RBAC servidor
├── docs/                   # Guías de instalación, marco legal Colombia, playbooks y matriz de riesgos
├── specs/                  # Especificaciones, planes, tareas y auditorías de convergencia (GitHub Spec Kit)
└── .github/                # CI/CD (Desktop, Mobile, SQL Hygiene, Trivy/npm audit), Dependabot y plantillas
```

---

## Capacidades Principales

### Operación Financiera y Contable
- **Exactitud Monetaria (`BigDecimal`):** cero errores de punto flotante en escritorio y aritmética entera exacta en móvil (`mobile/src/core/domain/money.ts`).
- **Libro Mayor Inmutable y Partida Doble PUC:** encadenamiento criptográfico `SHA-256` por oficina (`ImmutableLedgerService`) y asientos cuadrados Débito = Crédito (`DoubleEntryAccountingService`), con exportación a Excel/CSV PUC.
- **Modalidades de Crédito y Cumplimiento Colombia:** soporte para interés plano y amortización sobre saldos (sistema francés), cálculo transparente de **Tasa Efectiva Anual (EA%)** con alerta frente al techo de usura SFC y estrategia de mora abstracta (`NONE = $0` por defecto).
- **Liquidaciones Diarias Inmutables:** separación estricta entre `Payment` y `PaymentAllocation`, arqueo multi-ruta y correcciones auditables sin borrados silenciosos.
- **Analítica Ejecutiva (BI) y Scoring Interno:** indicadores **PAR 1 / 7 / 30 / 90**, cosechas mensuales (*vintage*), proyección de flujo de caja a 7/15/30 días, puntaje crediticio interno `0–1000` (bandas A–D) y detector determinista de anomalías operativas (`FraudDetectionService`).

### Ciberseguridad, Continuidad 3-2-1 y Cumplimiento (Ley 1581 / Ley 1273)
- **Identidad y Control de Acceso:** `PBKDF2-HMAC-SHA256`, **2FA TOTP (RFC 6238)** opcional para administradores, bloqueo contra fuerza bruta (`LoginLockoutService`), Windows DPAPI/ACL, `SecureVault` móvil, RBAC/RLS estricto en Supabase y **cierre automático por inactividad** configurable (`InactivityPolicy`).
- **Respaldos 3-2-1 Cifrados y Simulacros:** snapshots SQLite `VACUUM INTO` verificados (`PRAGMA integrity_check` + `foreign_key_check`), réplica automática *best-effort* a destino externo **3-2-1** (USB/disco/nube), paquetes cifrados autenticados **AES-256-GCM + PBKDF2** (`.kredia-backup`) y **simulacros no destructivos de restauración** (`OfficeRecoveryService`).
- **Evidencia Forense Verificable:** exportación de expedientes `.zip` con bitácora de auditoría, dictamen del libro mayor, alertas antifraude, KRI y manifiesto `manifest-sha256.json` con verificador independiente (`ForensicEvidenceService`).
- **Contención Rápida de Incidentes:** acción administrativa de 1 clic para desactivar cuenta comprometida (protegiendo siempre al último administrador), rotar clave, revocar emparejamientos LAN y solicitar revocación de sesiones en nube (`IncidentContainmentService`).
- **Postura de Ciberseguridad (KRI):** tablero integrado (`SecurityKriService`) con nivel global (`BAJO`, `MEDIO`, `ALTO`, `CRÍTICO`) y recomendaciones accionables sin PII.
- **Habeas Data (Ley 1581 de 2012):** consentimiento auditable, exportación del titular y anonimización ARCO sin dañar la integridad contable (`HabeasDataArcoService`).
- **Actualizaciones OTA Firmadas:** verificación `SHA-256` y firma digital **Ed25519** (`OtaSignatureVerifier`).

---

## Ejecución, Pruebas y Empaquetado

### Requisitos de Desarrollo
- **JDK 21 LTS** (Eclipse Temurin recomendado)
- **Node.js 22 LTS** (para verificación y pruebas de `mobile/`)

### 1. Compilar y probar Kredia Desktop (JUnit 5)
```powershell
cd desktop
.\gradlew.bat compileJava test --console=plain --no-daemon
```

### 2. Verificar Kredia Móvil (TypeScript + Suite Financiera/Seguridad)
```powershell
cd mobile
npm install --legacy-peer-deps
npm run typecheck
npm run test:finance
```

### 3. Ejecutar Kredia Desktop en modo desarrollo
```powershell
.\ejecutar.bat
# o directamente con Gradle:
cd desktop
.\gradlew.bat run
```

### 4. Empaquetar instalador nativo Windows (JRE 21 embebido, sin requerir Java en oficinas)
```powershell
.\empaquetar-windows.bat
# o vía Gradle:
cd desktop
.\gradlew.bat packageZip
```

---

## Documentación Operativa, Legal y de Seguridad

| Documento | Propósito |
|---|---|
| [Guía de Instalación en Oficinas](docs/GUIA_INSTALACION_OFICINAS.md) | Despliegue paso a paso en equipos Windows sin instalar Java |
| [Guía Móvil para Cobradores](docs/GUIA_MOVIL_COBRADORES.md) | Operación de ruta y sincronización segura |
| [Guía de Continuidad Operativa y Respaldos 3-2-1](docs/GUIA_CONTINUIDAD_Y_RESPALDOS_321.md) | Configuración 3-2-1, paquetes cifrados `.kredia-backup` y simulacros mensuales |
| [Playbook de Respuesta ante Incidentes (Colombia)](docs/PLAYBOOK_RESPUESTA_INCIDENTES.md) | Protocolos en < 5 min (robo de celular, ransomware, acceso indebido) y ruta SIC / CAI Virtual |
| [Matriz de Activos Críticos, Riesgos y KRI](docs/MATRIZ_ACTIVOS_Y_RIESGOS.md) | Clasificación de activos, matriz 3×3, controles y umbrales KRI |
| [Marco de Titularidad, DNDA y Licenciamiento (Colombia)](docs/TITULARIDAD_LEGAL_Y_LICENCIAMIENTO_COLOMBIA.md) | Separación legal proveedor/oficina, SBOM de licencias y registro DNDA |
| [Reglas de Negocio](docs/BUSINESS_RULES.md) · [Modelo de Dominio](docs/DOMAIN_MODEL.md) | Especificación de reglas financieras y entidades del dominio |
| [Política de Seguridad (`SECURITY.md`)](SECURITY.md) | Divulgación responsable de vulnerabilidades y arquitectura criptográfica |
| [Guía de Contribución (`CONTRIBUTING.md`)](CONTRIBUTING.md) | Constitución del proyecto, flujo **GitHub Spec Kit** y checklist de PR |

---

## Persistencia Local en Oficinas
- **Base de datos activa:** `%USERPROFILE%\.sistema-cartera\cartera.db`
- **Copias locales automáticas:** `%USERPROFILE%\.sistema-cartera\backups\` (hasta 30 snapshots verificados)
- **Réplica externa 3-2-1:** configurable desde *Configuración → Destino 3-2-1 (USB/Externo)*
