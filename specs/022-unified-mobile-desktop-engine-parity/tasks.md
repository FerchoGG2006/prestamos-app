---

description: "Actionable tasks for 022-unified-mobile-desktop-engine-parity"
---

# Tasks: Paridad Total de Motor Financiero y Jornada Operativa (Móvil como Fuente Única de Verdad)

**Input**: Design documents from `/specs/022-unified-mobile-desktop-engine-parity/`
**Prerequisites**: `plan.md`, `spec.md`, `research.md`, `data-model.md`, `contracts/parity-engine-contract.md`, `quickstart.md`

## Phase 1: User Story 1 - Paridad Exacta de Base en Caja, Fondos Digitales y Deduplicación de Reversos (Priority: P1) 🎯 MVP

**Goal**: Eliminar definitivamente descuadres por reversos duplicados (`ANULACION_PAGO` / `PAYMENT_REVERSAL`) y alinear `Base en caja`, `Fondos digitales` y `Patrimonio` 1:1 con Móvil en todas las vistas y servicios de Escritorio.

- [X] T001 [P] [US1] Add deterministic `deduplicateMovements(List<CashMovementEntity>, Map<String, PaymentEntity>)` and `isDigitalOnDate(...)` helpers in `desktop/src/main/java/com/cartera/settlement/application/CashLedger.java`
- [X] T002 [US1] Apply `CashLedger.deduplicateMovements(...)` and Mobile-exact active-day digital rollover (`collectedDigitalToday` vs prior-day operational cash) in `desktop/src/main/java/com/cartera/collections/application/TodayCollectionsService.java`
- [X] T003 [US1] Apply `CashLedger.deduplicateMovements(...)` in `availableBalance()` and `listPhysicalMovements()` in `desktop/src/main/java/com/cartera/settlement/application/CashMovementUseCase.java`
- [X] T004 [US1] Apply `CashLedger.deduplicateMovements(...)` in `computeAutomaticOpeningRouteBase()` in `desktop/src/main/java/com/cartera/settlement/application/SettlementUseCase.java`
- [X] T005 [P] [US1] Guard `reversePayment` in Mobile against double-reversal of already `REVERSED` payments or existing `PAYMENT_REVERSAL` rows for the same `referenceId` in `mobile/src/infrastructure/storage/local-store.ts`

---

## Phase 2: User Story 2 - Jornada Operativa Activa Compartida y Determinista (Priority: P1)

**Goal**: Garantizar que Escritorio y Móvil operen siempre sobre la misma jornada operativa activa (tanto cuando viene sincronizada en `offices.settings` como por deducción determinista desde `daily_settlement` + `payment`), avanzando juntos al liquidar.

- [X] T006 [P] [US2] Implement `OperatingDateResolver` (`resolveOperatingDate`, `recordRouteOperatingDate`, `advanceAfterSettlement`, `KEY_OPERATING_DATE_PREFIX`, `KEY_OPERATING_DATE_META_PREFIX`) in `desktop/src/main/java/com/cartera/collections/application/OperatingDateResolver.java`
- [X] T007 [US2] Expose `resolveActiveOperatingDate(String routeFilter)` from `TodayCollectionsService` and call `advanceAfterSettlement` on `SettlementUseCase.closeSettlement(...)` in `desktop/src/main/java/com/cartera/collections/application/TodayCollectionsService.java` and `desktop/src/main/java/com/cartera/settlement/application/SettlementUseCase.java`
- [X] T008 [US2] Sync `activeOperatingDateByRoute` / `activeOperatingDateMeta` bidirectionally in `offices.settings` and deduplicate pulled `PAYMENT_REVERSAL` cash movements by `reference_id` in `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java`
- [X] T009 [P] [US2] Add `activeOperatingDateByRoute` and `activeOperatingDateMeta` to `OfficeCompanyConfig` in `mobile/src/core/domain/types.ts`, persist on session reconciliation/settlement in `mobile/src/infrastructure/storage/local-store.ts`, and merge bidirectionally in `mobile/src/infrastructure/sync/supabase-client.ts`

---

## Phase 3: User Story 3 - Paridad de Meta Esperada, Cobrados X/Y, Mora y Vistas Desktop (Priority: P2)

**Goal**: Usar la jornada operativa activa en `DashboardView`, `TodayCollectionsView` y `SettlementManagementView`, alinear `Meta esperada`, `Cobrados X/Y` (sin falsos positivos por cuotas adelantadas) y mostrar `Clientes en mora` idéntico a Móvil.

- [X] T010 [US3] Extend `TodayCollectionsService.DailyMetrics` with `overdueCustomersCount`, `expectedDailyGoal` (`expectedTodayFromInstallments + overdueTotalAmount`), and `operatingDate`; fix `isPaidToday` to count only loans with real payments on `date` in `desktop/src/main/java/com/cartera/collections/application/TodayCollectionsService.java`
- [X] T011 [US3] Update `DashboardView` to resolve active operating date, display clear operating date badge when open jornada differs from PC calendar date, and use `expectedDailyGoal`, `overdueCustomersCount` and exact `paidCount` in `desktop/src/main/java/com/cartera/ui/views/DashboardView.java`
- [X] T012 [P] [US3] Update `TodayCollectionsView` and `SettlementManagementView` to default to the active operating date resolved by `TodayCollectionsService` / `OperatingDateResolver` in `desktop/src/main/java/com/cartera/ui/views/TodayCollectionsView.java` and `desktop/src/main/java/com/cartera/ui/views/SettlementManagementView.java`

---

## Phase 4: User Story 4 - Pruebas Espejo ("Golden Mirror") y Convergencia (Priority: P2)

**Goal**: Bloquear futuras divergencias con pruebas automatizadas de paridad `$0` en Desktop y Móvil, y verificar la suite completa y la convergencia de Spec Kit.

- [X] T013 [P] [US4] Create `UnifiedMobileDesktopParityTest` covering duplicate `ANULACION_PAGO` (`$376.000` / `$6.461.000`), open operating date resolution (`2026-12-01` on `2026-12-04` PC clock -> `$805.000` cobrado / `$355.000` mora / `5` clientes), pre-paid installment not inflating `Cobrados hoy`, digital rollover, and settlement advance in `desktop/src/test/java/com/cartera/parity/UnifiedMobileDesktopParityTest.java`
- [X] T014 [P] [US4] Add double-reversal guard and active operating date sync assertions in `mobile/src/core/utils/__tests__/fintech-tier1-hardening.test.ts`
- [X] T015 Run full Desktop (`.\gradlew.bat compileJava test`) and Mobile (`npm run typecheck` + `npm run test:finance`) suites, run read-only verification against local `cartera.db` mirror math, and record `specs/022-unified-mobile-desktop-engine-parity/convergence.md`
