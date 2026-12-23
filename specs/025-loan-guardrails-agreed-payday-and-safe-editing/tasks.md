---
description: "Task list for Spec 025: Guardrails de Crédito, Fecha Acordada de Primera Cuota y Edición Segura"
---

# Tasks: Spec 025 — Guardrails de Crédito, Fecha Acordada de Primera Cuota y Edición Segura

**Input**: `specs/025-loan-guardrails-agreed-payday-and-safe-editing/{spec.md, plan.md}`

## Phase 1: Domain & Utilities (Mobile + Desktop Foundations)

- [x] T001 [US1] Extender `generateInstallments` en `mobile/src/core/domain/calculator.ts` con parámetro opcional `firstDueDateStr?: string`, añadir helpers `computeDefaultFirstDueDate`, `getNextDateForWeekday`, `validateAgreedFirstDueDate`, y `reschedulePendingInstallmentDates`.
- [x] T002 [P] [US3] Crear utilidad compartida `mobile/src/core/utils/customer-duplicates.ts` para detectar clientes duplicados por cédula exacta, teléfono normalizado (últimos 10 dígitos) y similitud de nombre sin acentos (incluyendo clientes `INACTIVE`).
- [x] T003 [US1] Extender `desktop/src/main/java/com/cartera/loans/application/CreateLoanUseCase.java` con `simulatePlanFromFirstDueDate` y soporte de `nextDueDate` como fecha acordada de primera cuota en créditos `NUEVO` (manteniendo `startDate` como fecha de desembolso y validando rangos de Cobrador vs Admin).
- [x] T004 [P] [US1] Extender `desktop/src/main/java/com/cartera/renewals/application/RenewLoanUseCase.java` con `firstDueDate` opcional en `RenewLoanCommand` (manteniendo constructores previos compatibles) y anclando cuotas del crédito renovado a esa fecha acordada.

## Phase 2: Business Logic & Persistence (Mobile Store + Desktop UseCases + Supabase RPC)

- [x] T005 [US1][US2][US4] Actualizar `mobile/src/infrastructure/storage/local-store.ts`:
  - Soportar `firstDueDate` opcional en `createLoan()` y `recordRenewal()` (con validación de rango para `COBRADOR`: hoy..+45 días).
  - Implementar `editUnpaidLoan()` (solo Admin/Supervisor, 0 pagos aplicados, no renovación, no migración cobrada, jornada abierta; actualiza condiciones, reemplaza cuotas y ajusta `LOAN_DISBURSEMENT` al nuevo neto).
  - Implementar `rescheduleLoanDueDates()` (solo Admin/Supervisor; actualiza únicamente `dueDate` de cuotas con `pendingAmount > 0`, respetando frecuencia y exclusión de domingos, sin tocar pagos ni caja).
  - Implementar `reactivateCustomer()` (solo Admin/Supervisor; cambia `INACTIVE → ACTIVE` con auditoría).
  - En `mergeCloudPortfolio()`, respetar cuotas podadas cuando un préstamo sin pagos redujo su `installmentCount` (evitar resurrección de cuotas sobrantes #5..#30 tras editar 30 diarias → 4 semanales).
- [x] T006 [P] [US2] Crear migración SQL `supabase/migrations/20261223000000_replace_unpaid_loan_installments_rpc.sql` con RPC segura `public.replace_unpaid_loan_installments(p_loan_id, p_keep_installment_ids)` que elimina en servidor únicamente cuotas sobrantes de un crédito sin pagos aplicados (autorizado solo a `ADMIN`/`SUPER_ADMIN`/`SUPERVISOR` de la oficina activa).
- [x] T007 [US2] Conectar `replaceUnpaidLoanInstallments` en `mobile/src/infrastructure/sync/supabase-client.ts` y `mobile/src/infrastructure/sync/cloud-sync.ts`, y añadir poda segura de cuotas sobrantes en `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java`.
- [x] T008 [P] [US2] Crear `desktop/src/main/java/com/cartera/loans/application/EditUnpaidLoanUseCase.java` (transaccional, `BigDecimal`, autorizado `access.manager()`, jornada abierta, 0 pagos, actualiza `LoanEntity`, reemplaza `InstallmentEntity`, ajusta `CashMovementEntity` de desembolso y registra `AuditLogEntity`).
- [x] T009 [P] [US4] Crear `desktop/src/main/java/com/cartera/loans/application/RescheduleLoanDueDatesUseCase.java` (transaccional, autorizado `access.manager()`, actualiza únicamente `dueDate` de cuotas no pagadas y `loan.endDate`, registra `AuditLogEntity`).

## Phase 3: Mobile UI (Clean, Role-Segregated, Zero Clutter)

- [x] T010 [US1][US3] Actualizar `mobile/src/presentation/components/NewLoanModal.tsx`:
  - Añadir selector "Fecha de primera cuota (acordada)" + chips rápidos `Lun · Mar · Mié · Jue · Vie · Sáb` en Semanal (disponible para Admin y Cobrador, respetando exclusión de domingos y rango seguro de cobrador).
  - Integrar alerta en tiempo real de clientes duplicados (`findPotentialDuplicateCustomers`) con botón "Usar cliente existente" (o "Reactivar y usar" si Admin y cliente archivado).
  - Integrar confirmación previa al desembolso mostrando modalidad en grande, cuotas, 1ª cuota y aviso explícito si `baseAvailable - principal < 0`.
- [x] T011 [P] [US1][US3] Actualizar `mobile/src/presentation/components/RenewalModal.tsx` con selector de fecha acordada de primera cuota + chips `Lun–Sáb` en Semanal + aviso si el desembolso neto deja la Base negativa.
- [x] T012 [US2][US4] Crear `mobile/src/presentation/components/EditLoanModal.tsx` con dos modos limpios solo para Admin: (a) **Editar crédito sin abonos** (capital, tasa, modalidad, cuotas, 1ª cuota) y (b) **Reprogramar día de pago** (nueva fecha de próxima cuota pendiente + chips `Lun–Sáb`).
- [x] T013 [US2][US4] Integrar `EditLoanModal`, opciones rápidas en `CustomerOptionsModal.tsx`, `TodayCollectionsView.tsx` y filtro **Archivados + Reactivar Cliente** en `mobile/App.tsx` (estrictamente solo para Admin).

## Phase 4: Desktop JavaFX 21 Native UI

- [x] T014 [US1][US3] Actualizar `desktop/src/main/java/com/cartera/ui/views/CreateLoanDialog.java`:
  - Añadir selector de fecha acordada de primera cuota + chips rápidos `Lun–Sáb` para préstamos nuevos (no migración).
  - Añadir alerta en tiempo real de clientes duplicados en modo `+ Nuevo Cliente` (por cédula, teléfono o nombre sin tildes) con botón para seleccionar el existente.
  - Añadir diálogo de confirmación previa con modalidad destacada, 1ª cuota y advertencia cuando el desembolso dejará la Base en caja negativa.
- [x] T015 [P] [US1] Actualizar `desktop/src/main/java/com/cartera/ui/views/RenewLoanDialog.java` con selector de fecha acordada de primera cuota + chips rápidos `Lun–Sáb`.
- [x] T016 [US2][US4] Crear `desktop/src/main/java/com/cartera/ui/views/EditLoanDialog.java` (JavaFX nativo, modos Editar crédito sin abonos y Reprogramar día de pago) e integrarlo en `LoansView.java` y `MainWindow.java` (solo Admin/Supervisor).

## Phase 5: Automated Tests, Verification, Convergence & Deployment

- [x] T017 [US1][US2][US3][US4] Crear `mobile/src/infrastructure/storage/__tests__/loan-guardrails-and-editing.test.ts` y registrarlo en `mobile/scripts/test-finance.cjs`.
- [x] T018 [P] [US1][US2][US3][US4] Crear `desktop/src/test/java/com/cartera/loans/application/LoanGuardrailsAndSafeEditingTest.java`.
- [x] T019 Ejecutar `npm run test:finance` + `npm run typecheck` (Mobile) y `.\gradlew.bat test` (Desktop) verificando 100% verde.
- [x] T020 Aplicar migración SQL `20261223000000_replace_unpaid_loan_installments_rpc.sql` en Supabase `fmcotpmydstyrwcmqazb` (sin tocar datos de oficinas).
- [x] T021 Publicar Mobile Web (`web 1.2.42`), Android EAS OTA (`1.2.42` en `preview` y `production`) y Desktop OTA (`v1.2.17` en Supabase Storage `desktop-updates`), auditar convergencia 100% con `spec.md` y hacer commit + push en `origin/main`.
- [x] T022 Despliegue universal multi-oficina (`web/OTA 1.2.43`, Desktop OTA `v1.2.18`): habilitar Editar Crédito, Reprogramar Fechas y aviso de Base negativa en Desktop `CustomersView` + `Customer360Dialog` y Mobile `CustomerDetailView`; normalizar roles `COBRADOR`/`COLLECTOR` en `mobile/App.tsx`; activar comprobación periódica OTA cada 15 min en Desktop (`CarteraApplication`) y al volver a primer plano en Android (`appUpdates.ts`); auditar en solo lectura todas las oficinas activas en Supabase y republicar en todos los canales.
