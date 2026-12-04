# Quickstart Validation Guide: Resiliencia Cibernética, Evidencia Forense, Continuidad 3-2-1 y Repositorio GitHub

**Feature**: `021-cyber-resilience-and-repo-readiness` | **Date**: 2026-12-04

## Prerrequisitos
- JDK 21 instalado (verificado con `java -version`).
- Node.js 22 y dependencias instaladas en `mobile/`.
- Repositorio en raíz `c:\Users\ASUS\prestamos-app-1`.

## Escenarios de Validación Automatizada

1. **Suite completa de Escritorio (incluye `CyberResilienceTest`)**:
   ```powershell
   cd desktop
   .\gradlew.bat compileJava test --console=plain --no-daemon
   ```
   **Resultado esperado**: `BUILD SUCCESSFUL`, con verificación verde de:
   - Exportación cifrada `.kredia-backup`, restauración con clave correcta y rechazo determinista ante clave errónea o alteración de 1 byte.
   - Réplica 3-2-1 en carpeta secundaria disponible y continuidad sin fallo cuando el destino secundario está desconectado.
   - Simulacro de recuperación sobre `.kredia-backup`, `.zip` y `.db` sin alterar la base activa.
   - Exportación y verificación de paquete de evidencia forense + detección de alteración de 1 byte en cualquier archivo interno.
   - Contención rápida de cobrador comprometido + protección contra desactivación del último administrador + política de timeout por inactividad.
   - Cálculo de KRI en los 4 niveles (`CRITICO`, `ALTO`, `MEDIO`, `BAJO`) sin PII.

2. **Validación Móvil (sin regresiones)**:
   ```powershell
   cd mobile
   npm run typecheck
   npm run test:finance
   ```
   **Resultado esperado**: `0` errores TypeScript y 100% de pruebas financieras y de seguridad aprobadas.

3. **Verificación de Documentación y Enlaces GitHub**:
   - Confirmar ausencia de rutas absolutas `file:///` locales en `README.md`, `SECURITY.md`, `CONTRIBUTING.md`, `docs/PLAYBOOK_RESPUESTA_INCIDENTES.md`, `docs/MATRIZ_ACTIVOS_Y_RIESGOS.md` y `docs/GUIA_CONTINUIDAD_Y_RESPALDOS_321.md`.
   - Confirmar sintaxis válida de `.github/workflows/desktop-ci.yml`, `.github/dependabot.yml` y plantillas en `.github/ISSUE_TEMPLATE/`.

## Referencias
- Especificación funcional: [spec.md](./spec.md)
- Modelo de datos y formatos: [data-model.md](./data-model.md)
- Contratos técnicos: [contracts/cyber-resilience-contracts.md](./contracts/cyber-resilience-contracts.md)
