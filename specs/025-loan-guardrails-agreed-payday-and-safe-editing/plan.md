# Implementation Plan: Guardrails de Crédito, Fecha Acordada de Primera Cuota y Edición Segura

**Branch**: `025-loan-guardrails-agreed-payday-and-safe-editing` | **Date**: 2026-12-22 | **Spec**: [spec.md](./spec.md)

## Summary

Implementar de extremo a extremo (Móvil React Native/Expo + Escritorio nativo JavaFX 21/Spring Boot + sincronización segura en Supabase) los cuatro guardrails aprobados para evitar errores operativos y proteger la Base en oficina:
1. **Fecha acordada de primera cuota** en créditos nuevos y renovaciones (Admin y Cobrador) con chips rápidos `Lun–Sáb` en modalidad Semanal y validaciones de rango seguro.
2. **Edición segura de crédito sin abonos** (solo Admin/Supervisor) con reemplazo transaccional de cuotas, ajuste exacto de `LOAN_DISBURSEMENT` y RPC atómica en Supabase para podar cuotas sobrantes cuando baja el plazo (ej. 30 diarias → 4 semanales).
3. **Detector de clientes duplicados en tiempo real** (nombre sin tildes, cédula, teléfono, incluyendo archivados) + **confirmación de desembolso con modalidad destacada y alerta de Base negativa proyectada**.
4. **Reprogramación de día de pago de cuotas futuras pendientes** (solo Admin/Supervisor, sin tocar cuotas pagadas ni caja) + **filtro Archivados y botón Reactivar Cliente en Móvil** (paridad con Escritorio).

## Technical Context

**Language/Version**: TypeScript 6 / React Native 0.86 / Expo SDK 57 (Mobile) + Java 21 / JavaFX 21 / Spring Boot 3.4.13 (Desktop) + PostgreSQL / PL/pgSQL (Supabase)
**Primary Dependencies**: `localStore` + `calculator.ts` + `supabase-client.ts` (Mobile); `CreateLoanUseCase`, `RenewLoanUseCase`, `CustomerLifecycleService`, `TodayCollectionsService`, `DesktopCloudSyncService` + JavaFX dialogs (Desktop)
**Storage**: AsyncStorage/localStorage (Mobile offline-first) + SQLite `%USERPROFILE%\.sistema-cartera\cartera.db` (Desktop) + Supabase multi-tenant PostgreSQL (`fmcotpmydstyrwcmqazb`)
**Testing**: `npm run test:finance` + `npm run typecheck` (Mobile) + `.\gradlew.bat test` (Desktop JUnit 5 / Spring Boot)
**Target Platform**: iOS/Web PWA (`https://cartera-movil.expo.app`), Android APK (EAS OTA `runtimeVersion: 1.2.2`), Windows Desktop nativo JavaFX 21 (OTA JAR)
**Constraints**:
- UI de Escritorio 100% JavaFX 21 nativa (cero HTML/WebView).
- Dinero en Escritorio estrictamente `BigDecimal` (cero `double`/`float`).
- Liquidaciones cerradas inmutables; todas las mutaciones financieras transaccionales, autorizadas y auditables.
- Aislamiento estricto multi-tenant (`office_id`): no tocar datos de `Inversiones el plancha` ni otros clientes.

## Constitution Check

*GATE: Passed before design and implementation.*

- [x] **I. Aplicación Nativa JavaFX 21**: Todas las adiciones en Desktop son controles JavaFX puros (`DatePicker`, `Button`, `Dialog`, `Alert`, `Label`, `VBox`/`HBox`).
- [x] **II. Exactitud Financiera (`BigDecimal`)**: Todos los nuevos casos de uso en Desktop (`EditUnpaidLoanUseCase`, `RescheduleLoanDueDatesUseCase`, actualizaciones en `CreateLoanUseCase`/`RenewLoanUseCase`) operan exclusivamente con `BigDecimal` y `Money`.
- [x] **III. Transaccionalidad, Inmutabilidad y Auditoría**: Todas las ediciones y reprogramaciones están anotadas `@Transactional`, validan rol `access.manager()`, bloquean jornadas cerradas (`access.requireOpen`), preservan cuotas pagadas y registran `AuditLogEntity` / `AuditLog`.
- [x] **IV. Seguridad y RLS**: La nueva RPC en Supabase (`public.replace_unpaid_loan_installments`) valida `private.current_session_actor()` con rol `ADMIN`/`SUPER_ADMIN`/`SUPERVISOR` y filtra estrictamente por `office_id = v_actor.office_id`.
- [x] **V. Verificación Automatizada**: Se añaden suites dedicadas en Mobile (`loan-guardrails-and-editing.test.ts`) y Desktop (`LoanGuardrailsAndSafeEditingTest.java`) antes de empaquetar/publicar.

## Project Structure

### Documentation (this feature)

```text
specs/025-loan-guardrails-agreed-payday-and-safe-editing/
├── spec.md
├── plan.md
├── tasks.md
└── checklists/
    └── requirements.md
```

### Source Code (repository root)

```text
mobile/
├── src/
│   ├── core/
│   │   ├── domain/calculator.ts                  # firstDueDate en generateInstallments + reschedulePendingInstallments + nextWeekday helper
│   │   └── utils/customer-duplicates.ts          # detector compartido de duplicados (nombre sin tildes, cédula, teléfono)
│   ├── infrastructure/
│   │   ├── storage/local-store.ts                # firstDueDate en createLoan/recordRenewal, editUnpaidLoan(), rescheduleLoanInstallments(), reactivateCustomer()
│   │   ├── storage/__tests__/loan-guardrails-and-editing.test.ts
│   │   └── sync/supabase-client.ts               # RPC replace_unpaid_loan_installments al sincronizar préstamos editados
│   └── presentation/
│       ├── components/NewLoanModal.tsx           # fecha 1ª cuota + chips Lun-Sáb + alerta duplicados + confirmación con aviso Base negativa
│       ├── components/RenewalModal.tsx           # fecha 1ª cuota + chips Lun-Sáb + confirmación con aviso Base negativa
│       ├── components/EditLoanModal.tsx          # modal limpio solo Admin: Editar crédito sin abonos + Reprogramar día de pago
│       ├── components/CustomerOptionsModal.tsx   # botones solo Admin: Editar crédito (sin abonos) / Reprogramar día de pago
│       └── views/collector/TodayCollectionsView.tsx & App.tsx  # conectar EditLoanModal + filtro Archivados y Reactivar Cliente
└── scripts/test-finance.cjs

desktop/
├── src/main/java/com/cartera/
│   ├── loans/application/CreateLoanUseCase.java          # soporte firstDueDate (nextDueDate) para créditos NUEVO + simulatePlanFromFirstDueDate
│   ├── loans/application/EditUnpaidLoanUseCase.java      # nuevo caso de uso transaccional solo Admin/Supervisor
│   ├── loans/application/RescheduleLoanDueDatesUseCase.java # nuevo caso de uso transaccional solo Admin/Supervisor
│   ├── renewals/application/RenewLoanUseCase.java        # soporte agreedFirstDueDate en renovaciones
│   ├── sync/application/DesktopCloudSyncService.java     # sincronizar limpieza de cuotas sobrantes de préstamos editados + pull correcto
│   └── ui/views/
│       ├── CreateLoanDialog.java                 # selector 1ª cuota + chips Lun-Sáb + alerta duplicados + confirmación Base negativa
│       ├── RenewLoanDialog.java                  # selector 1ª cuota + chips Lun-Sáb
│       ├── EditLoanDialog.java                   # diálogo JavaFX nativo para Editar crédito sin abonos y Reprogramar día de pago
│       ├── LoansView.java                        # botones Admin: Editar / Reprogramar en tabla de préstamos
│       └── MainWindow.java                       # inyección de nuevos casos de uso en LoansView/CreateLoanDialog
└── src/test/java/com/cartera/loans/application/LoanGuardrailsAndSafeEditingTest.java

supabase/
└── migrations/20261223000000_replace_unpaid_loan_installments_rpc.sql
```

**Structure Decision**: Reutilizamos los módulos y patrones existentes (Mobile `localStore` + modales + `calculator.ts`; Desktop Spring Boot UseCases + JavaFX Dialogs; Supabase RPC segura con `current_session_actor()`). Cero dependencias externas nuevas.
