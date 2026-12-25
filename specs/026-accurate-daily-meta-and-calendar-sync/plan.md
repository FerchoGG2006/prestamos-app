# Technical Implementation Plan — Spec 026

## Architecture & Parity Design

### 1. Accurate Daily Meta Engine
- **Mobile (`mobile/src/infrastructure/storage/local-store.ts`)**:
  - In `getDailyRouteMetrics(todayStr, routeIdFilter)`:
    - Compute `todayPayments` first (completed payments on `todayStr` / active session for `todayStr`, scoped to route).
    - Build `paidTodayByInstId: Map<string, number>` from `todayPayments[].installmentsBreakdown` and `loansPaidToday: Set<string>`.
    - For each active loan's installments:
      - If `inst.dueDate === todayStr`: compute `paidTodayOnInst = paidTodayByInstId.get(inst.id) || 0` (with legacy fallback: if `0 && inst.pendingAmount === 0 && inst.lastPaymentDate === todayStr && loansPaidToday.has(loan.id)` -> `inst.expectedAmount`). Add `Math.min(inst.expectedAmount, inst.pendingAmount + paidTodayOnInst)` to `expectedTodayFromInstallments`.
      - If `inst.dueDate < todayStr`: keep `overdueTotalAmount += inst.pendingAmount` (current factual overdue balance) AND track `paidTodayOnOverdue += Math.min(inst.expectedAmount - inst.pendingAmount, paidTodayByInstId.get(inst.id) || 0)` so `expectedDailyGoal = expectedTodayFromInstallments + overdueTotalAmount + paidTodayOnOverdue`.
    - Remove the buggy `else if (loan.frequency === 'DAILY' && loan.startDate !== todayStr)` fallback that added future/Sunday/double-counted overdue installments.
    - Remove `Math.max(activeSession.expectedCollection, ...)` so `expectedDailyGoal` is always live and accurate.
- **Mobile UI (`mobile/src/presentation/views/collector/TodayCollectionsView.tsx`)**:
  - Distinguish `isPrepaidForToday` (`!hasPaymentRecordToday && todayInstallment?.pendingAmount === 0`) from `isPaidToday` (`hasPaymentRecordToday`), keeping both out of `COBRAR_HOY` while labeling prior prepayments honestly (`Adelantada · Al día`).
  - Gate `DAILY` `isDueToday` check on `nextPendingInstallment.dueDate <= todayStr` (never marking future installments due today).
  - Fix card `expectedToday`: when `todayInstallment` is already paid (`pendingAmount === 0`) and `overdueAmount === 0`, return `0`.
- **Desktop (`desktop/src/main/java/com/cartera/collections/application/TodayCollectionsService.java`)**:
  - Inject optional `PaymentAllocationRepository` (backward-compatible constructor overload).
  - Build `paidTodayByInstId` from today's applied payments' `PaymentAllocationEntity` records (plus fallback if no allocations exist for today's payment on that loan and `!"ADELANTADA".equalsIgnoreCase(inst.getStatus())`).
  - Apply the exact same `BigDecimal` formula:
    - `dueTodayInst`: `pending.add(paidTodayOnInst).min(amount)`.
    - `overdue`: `overdueTotal` (current pending) + `paidTodayOnOverdue` (bounded by `paidAmount`).
    - Remove the buggy `else if (DIARIO)` `firstPendingInst` fallback.
- **Desktop UI (`DashboardView.java` & `TodayCollectionsView.java`)**:
  - Trust `m.expectedDailyGoal()` directly (even when `0`, e.g., Sunday or all clients prepaid) instead of replacing `0` with a raw `fallbackTarget` sum.

### 2. Self-Healing Operating Calendar
- **Mobile (`mobile/src/infrastructure/storage/local-store.ts`)**:
  - Add `hasUnsettledActivityOnDate(dateStr, routeId?)` checking completed payments and active cash movements (`LOAN_DISBURSEMENT`, `RENEWAL_DISBURSEMENT`, `EXPENSE`, `RECAUDO_OFICINA`, `CAPITAL_INJECTION`, `RETIRO_PAPELERIA`, `COLLECTION`) on `dateStr`.
  - Add `computeNextOperatingDateAfterSettlement(settledDate, routeId, calendarToday)` skipping Sundays when `excludeSundays = true`, skipping already-settled dates, and jumping empty past dates directly to the earliest open past date with unsettled activity or `calendarToday`.
  - Upgrade `reconcileActiveSessionWithSettlements`: whenever `candidateDate < calendarToday` and `!hasUnsettledActivityOnDate(candidateDate, scopeRoute)`, advance past empty past days to earliest active past day or `calendarToday` (updating `activeOperatingDateByRoute` & `activeOperatingDateMeta` with fresh timestamp).
  - Update `closeDailySettlement` to use `computeNextOperatingDateAfterSettlement`.
- **Desktop (`desktop/src/main/java/com/cartera/collections/application/OperatingDateResolver.java` + `DesktopCloudSyncService.java`)**:
  - Inject optional `CashMovementRepository` (backward-compatible constructor) to detect unsettled activity on a date (applied payments OR cash movements).
  - Read `exclude_sundays` from `settingRepository` (default `true`).
  - Implement identical `advanceAfterSettlement(routeId, settledDate, calendarToday)` and `resolveForSingleRoute(...)`: skip Sundays on post-settlement advance when `excludeSundays = true`, auto-advance empty past persisted operating dates to earliest open active past date or `calendarToday`, and persist the healed operating date + fresh `updatedAt` when healed so `DesktopCloudSyncService` pushes it cleanly to Supabase.
- **Overdue Open-Session Warning Banner**:
  - Mobile (`TodayCollectionsView.tsx`): render amber banner when `todayStr < getLocalTodayStr()` (i.e. genuinely unliquidated past session with real movements) with 1-tap shortcut to Liquidar / Mi Cuadre.
  - Desktop (`TodayCollectionsView.java` + `DashboardView.java`): render amber warning banner when `activeOperatingDate.isBefore(LocalDate.now())` reminding admin to liquidate that pending session.

### 3. Testing & Release
- Mobile: add `mobile/src/infrastructure/storage/__tests__/meta-and-calendar-sync.test.ts` wired into `mobile/scripts/test-finance.cjs`, fix Saturday-aware next-day check in `paperwork-and-settlement.test.ts`, run `npm run test:finance` + `npm run typecheck`.
- Desktop: add Spec 026 tests in `UnifiedMobileDesktopParityTest.java` (and update `closingSettlementAdvancesOperatingDateAndSyncsBidirectionallyWithCloudSettings` for same-day vs late-close behavior), run `.\gradlew.bat test buildOtaPatch`.
- Bump Mobile `OTA_PATCH_VERSION = '1.2.44'` and Desktop `AppVersion.CURRENT = "1.2.19"`, deploy Web + EAS OTA (`preview` & `production`) + Desktop OTA (`desktop-updates`), commit and push to `origin/main`.
