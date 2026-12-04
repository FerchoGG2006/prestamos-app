# Guía de Contribución — Kredia (`prestamos-app-1`)

Gracias por contribuir a **Kredia**. Antes de abrir un Pull Request, revisa nuestras reglas no negociables de arquitectura y el flujo de ingeniería basado en **GitHub Spec Kit**.

---

## 1. Reglas Absolutas del Proyecto (Constitución)

Están definidas en [`AGENTS.md`](AGENTS.md) y [`.specify/memory/constitution.md`](.specify/memory/constitution.md):

1. **Interfaz de Escritorio 100% Nativa en JavaFX 21**: Prohibido introducir React, Electron, Tauri, PWA, WebView o HTML/CSS como UI de escritorio.
2. **Exactitud Financiera (`BigDecimal`)**: Todo monto monetario en `desktop` DEBE usar `BigDecimal` (y aritmética entera exacta en `mobile/src/core/domain/money.ts`). Nunca usar `double` ni `float`.
3. **Separación de Pagos e Imputaciones**: Persistir siempre `Payment` separado de `PaymentAllocation`.
4. **No inventar fórmulas de mora**: La estrategia de mora permanece abstracta y en modo `NONE` (`$0`) por defecto salvo parametrización explícita del negocio.
5. **Transaccionalidad, Inmutabilidad y Auditoría**: Toda operación financiera o de seguridad crítica debe ser transaccional, autorizada, idempotente y auditable. Las liquidaciones cerradas son inmutables.
6. **Seguridad y Privacidad (Ley 1581)**: Prohibido almacenar contraseñas en texto plano, filtrar PII en telemetría/logs o crear políticas SQL RLS abiertas (`USING (true)`).

---

## 2. Flujo de Trabajo con GitHub Spec Kit

- **Nuevas funcionalidades o cambios estructurales (SDD)**:
  `/speckit-specify` → `/speckit-clarify` → `/speckit-plan` → `/speckit-tasks` → `/speckit-implement` → `/speckit-converge`
  (artefactos versionados en `specs/<NNN-feature>/`).
- **Corrección de errores**:
  `/speckit-bug-assess` → `/speckit-bug-fix` → `/speckit-bug-test`
  (artefactos en `.specify/bugs/<slug>/`).
- **Evaluación de ideas previas**:
  `/speckit-assess-intake` → `research` → `define` → `shape` → `decide`.

---

## 3. Entorno Local y Verificación Obligatoria

### Requisitos
- **JDK 21 LTS** (Eclipse Temurin recomendado)
- **Node.js 22 LTS** (para verificación y pruebas del módulo `mobile/`)

### Comandos obligatorios antes de abrir un PR

```powershell
# 1. Compilar y ejecutar toda la suite JUnit 5 de Escritorio
cd desktop
.\gradlew.bat compileJava test --console=plain --no-daemon

# 2. Verificar tipos y ejecutar suite financiera/seguridad Móvil
cd ..\mobile
npm run typecheck
npm run test:finance
```

---

## 4. Convenciones de Commits y Pull Requests

- Usa mensajes claros tipo Conventional Commits: `feat(backup): add AES-256-GCM encrypted backup container`, `fix(ledger): ...`, `docs(security): ...`.
- Completa la lista de verificación de [`.github/PULL_REQUEST_TEMPLATE.md`](.github/PULL_REQUEST_TEMPLATE.md).
- Asegúrate de que todos los jobs de CI (`.github/workflows/desktop-ci.yml`) — incluyendo pruebas Desktop, pruebas Móvil, higiene SQL y auditoría de vulnerabilidades — pasen en verde.
- Nunca incluyas secretos, llaves `.pem`/`.key`, archivos `.env`, ni bases de datos reales de clientes en tus commits.
