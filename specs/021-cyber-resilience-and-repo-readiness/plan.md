# Implementation Plan: Resiliencia Cibernética, Evidencia Forense, Continuidad 3-2-1 y Preparación del Repositorio GitHub

**Branch**: `021-cyber-resilience-and-repo-readiness` | **Date**: 2026-12-04 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `/specs/021-cyber-resilience-and-repo-readiness/spec.md`

## Summary

Cerrar las brechas prácticas de resiliencia cibernética y preparación operativa identificadas a partir de la Acción de Formación AF8 (UT1–UT5) sobre Kredia, manteniendo 100% intacta la arquitectura nativa JavaFX 21 + Spring Boot 3.4 + SQLite y la suite financiera existente:
1. **Respaldos 3-2-1 cifrados y simulacro de restauración**: cifrado autenticado `AES-256-GCM` + `PBKDF2-HMAC-SHA256` (`.kredia-backup`), réplica automática *best-effort* a destino externo secundario y simulacro verificable de recuperación sin alterar la BD activa.
2. **Evidencia forense verificable**: generador y verificador de paquetes de evidencia `.zip` con manifiesto `SHA-256` (`metadata.json`, `audit-log.csv`, `ledger-integrity.json`, `fraud-alerts.json`, `security-kri.json`).
3. **Contención rápida e inactividad**: servicio unificado de contención de cuentas comprometidas (local + LAN + nube) y cierre automático por inactividad en escritorio.
4. **KRI de seguridad + vigilancia de vulnerabilidades en CI**: servicio de postura de riesgo (`BAJO`/`MEDIO`/`ALTO`/`CRITICO`) visible en el panel BI/Salud, más escaneo Trivy/npm audit y Dependabot en GitHub.
5. **Documentación operativa y repositorio GitHub profesional**: playbooks de incidentes/continuidad/matriz de riesgos en Colombia (`docs/`), `SECURITY.md`, `CONTRIBUTING.md`, plantillas `.github/`, `README.md` renovado e higiene de `.gitignore`.

## Technical Context

**Language/Version**: Java 21 LTS (Desktop), TypeScript / Node.js 22 (Mobile tests), YAML / Markdown (CI y documentación)

**Primary Dependencies**: JavaFX 21.0.2, Spring Boot 3.4.2, SQLite JDBC + Flyway, Jackson 2.18.2, JCA estándar JDK 21 (`AES/GCM/NoPadding`, `PBKDF2WithHmacSHA256`, `SHA-256`)

**Storage**: SQLite local (`%USERPROFILE%\.sistema-cartera\cartera.db`, configuración en `system_setting`, auditoría en `audit_log`), archivos locales `.db`/`.zip`/`.kredia-backup`, sincronización opcional Supabase

**Testing**: JUnit 5 + Spring Boot Test (`desktop\gradlew.bat compileJava test`), TypeScript typecheck + Node finance suite (`mobile`: `npm run typecheck`, `npm run test:finance`)

**Target Platform**: Windows 10/11 x64 Desktop (JavaFX nativo), GitHub Actions (`windows-latest` y `ubuntu-latest`)

**Project Type**: Native Desktop Application (`desktop/`) + Companion Mobile Route App (`mobile/`) + Supabase SQL Migrations (`supabase/`)

**Performance Goals**: Cifrado/descifrado y simulacro de oficina típica (<20 MB) en <2 s; cálculo de KRI en <200 ms; cero bloqueo del hilo UI de JavaFX en exportaciones o verificaciones

**Constraints**: Cero UI web/WebView/React en escritorio; cero dependencias pagas; 100% operable offline; retrocompatibilidad total con respaldos `.db`/`.zip` legados y bases SQLite existentes sin migración destructiva

**Scale/Scope**: 5 nuevos servicios/utilidades en `desktop`, integración en 4 vistas JavaFX existentes (`RecoveryDialog`, `ConfigurationView`, `AuditView`, `ReportsView`, `CarteraApplication`), 1 suite de pruebas integral dedicada, 3 documentos operativos en `docs/` y artefactos de gobernanza GitHub

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- [x] **Principio I — Aplicación Nativa de Escritorio en JavaFX 21**: Toda la interfaz nueva (respaldo cifrado, simulacro, evidencia forense, contención rápida, KRI e inactividad) se construye 100% en JavaFX nativo. Cero React/WebView/HTML.
- [x] **Principio II — Exactitud e Integridad Financiera**: No altera cálculos monetarios ni `BigDecimal`; respeta la separación `Payment`/`PaymentAllocation` y no inventa reglas de mora.
- [x] **Principio III — Transaccionalidad, Inmutabilidad y Auditoría**: Toda operación sensible (exportación cifrada, simulacro, evidencia forense, contención de incidente, cierre por inactividad) registra auditoría; los simulacros y verificaciones son estrictamente de solo lectura sobre archivos aislados sin modificar la BD activa ni liquidaciones cerradas.
- [x] **Principio IV — Seguridad Criptográfica y Sincronización LAN Protegida**: Usa `PBKDF2-HMAC-SHA256` (210k iteraciones) + `AES-256-GCM` con AAD para respaldos cifrados y revoca emparejamientos LAN durante contención de incidentes.
- [x] **Principio V — Verificación con Gradle y Pruebas Automatizadas**: Toda funcionalidad nueva incluye pruebas JUnit 5 dedicadas y verificación de regresión completa (`.\gradlew.bat compileJava test` y suite móvil).

*Re-check post-design*: Todas las puertas constitucionales pasan sin excepciones ni violaciones.

## Project Structure

### Documentation (this feature)

```text
specs/021-cyber-resilience-and-repo-readiness/
├── spec.md                                 # Especificación funcional aprobada
├── checklists/requirements.md              # Validación de calidad de spec
├── plan.md                                 # Este plan técnico
├── research.md                             # Decisiones técnicas y alternativas
├── data-model.md                           # Entidades, claves de configuración y formatos
├── quickstart.md                           # Guía verificable de pruebas extremo a extremo
├── contracts/
│   └── cyber-resilience-contracts.md       # Contratos de formato y APIs internas
├── tasks.md                                # Generado por /speckit-tasks
└── convergence.md                          # Auditoría final de convergencia
```

### Source Code (repository root)

```text
desktop/
├── src/main/java/com/cartera/
│   ├── analytics/application/
│   │   └── SecurityKriService.java                # [NEW] Evaluación KRI y postura de riesgo
│   ├── infrastructure/backup/
│   │   ├── BackupEncryptionUtil.java              # [NEW] Cifrado AES-256-GCM + PBKDF2 (.kredia-backup)
│   │   ├── DatabaseBackupService.java             # [MOD] Réplica 3-2-1 best-effort y estado de continuidad
│   │   └── OfficeRecoveryService.java             # [MOD] Exportación cifrada, recuperación cifrada y simulacro
│   ├── infrastructure/security/
│   │   ├── ForensicEvidenceService.java           # [NEW] Generación y verificación de evidencia forense
│   │   ├── InactivityPolicy.java                  # [NEW] Política configurable de timeout por inactividad
│   │   ├── IncidentContainmentService.java        # [NEW] Contención rápida local + LAN + nube
│   │   └── LoginLockoutService.java               # [MOD] Conteo de bloqueos activos para KRI
│   └── ui/
│       ├── CarteraApplication.java                # [MOD] Inyección de servicios y monitor de inactividad
│       └── views/
│           ├── AuditView.java                     # [MOD] Botones exportar y verificar evidencia forense
│           ├── ConfigurationView.java             # [MOD] Carpeta 3-2-1, timeout inactividad y contención rápida
│           ├── RecoveryDialog.java                # [MOD] Exportación cifrada (.kredia-backup) y simulacro
│           └── ReportsView.java                   # [MOD] Tarjeta de Postura de Ciberseguridad (KRI)
└── src/test/java/com/cartera/fintech/
    └── CyberResilienceTest.java                   # [NEW] Pruebas JUnit 5 de todos los FR/SC

docs/
├── PLAYBOOK_RESPUESTA_INCIDENTES.md               # [NEW] Playbook operativo Colombia (SIC / Ley 1273 / 1581)
├── MATRIZ_ACTIVOS_Y_RIESGOS.md                    # [NEW] Inventario de activos críticos, matriz 3x3 y KRI
└── GUIA_CONTINUIDAD_Y_RESPALDOS_321.md            # [NEW] Guía práctica 3-2-1, cifrado y simulacros

.github/
├── dependabot.yml                                 # [NEW] Actualizaciones automáticas Gradle, npm, Actions
├── PULL_REQUEST_TEMPLATE.md                       # [NEW] Plantilla PR con gates de Constitución y seguridad
├── ISSUE_TEMPLATE/
│   ├── bug_report.yml                             # [NEW] Formulario de reporte de fallos
│   ├── feature_request.yml                        # [NEW] Formulario de propuestas SDD
│   └── config.yml                                 # [NEW] Enlace directo a política de seguridad
└── workflows/
    └── desktop-ci.yml                             # [MOD] Job de escaneo de vulnerabilidades y auditoría npm

README.md                                          # [MOD] README profesional con enlaces relativos válidos
SECURITY.md                                        # [NEW] Política de divulgación de vulnerabilidades
CONTRIBUTING.md                                    # [NEW] Guía de contribución y flujo Spec Kit
.gitignore                                         # [MOD] Higiene para artefactos temporales y respaldos
```

**Structure Decision**: Se mantiene intacta la arquitectura modular existente del monorepo (`desktop/`, `mobile/`, `supabase/`, `docs/`, `.github/`), agregando los nuevos servicios de resiliencia en los paquetes de infraestructura y analítica ya establecidos sin crear subproyectos artificiales.

## Complexity Tracking

*Sin violaciones a la Constitución; no se requiere justificación adicional.*
