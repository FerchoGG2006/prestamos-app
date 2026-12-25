# Feature Specification: Accurate Daily Meta (Zero Prepaid Inflation) & Self-Healing Operating Calendar

**Feature Branch**: `main` (Spec `026-accurate-daily-meta-and-calendar-sync`)  
**Created**: 2026-12-25  
**Status**: Active  
**Scope**: Mobile (Web/iPhone PWA + Android APK OTA) and Desktop (JavaFX 21 + Spring Boot) across 100% of offices.

## Problem Statement

1. **Daily Target ("Meta") Inflated by Prior Prepayments**: When a customer pays an installment in advance on an earlier operating date (`ADELANTADA` / `lastPaymentDate < todayStr`), both Mobile (`local-store.ts`) and Desktop (`TodayCollectionsService.java`) still add that installment's full `expectedAmount` to today's `expectedDailyGoal` on the installment's due date. Furthermore, daily loans without an installment on `todayStr` (e.g., Sundays, rescheduled dates, or loans already prepaid into the future) fall back to adding `nextPending.expectedAmount`, inflating today's Meta and marking prepaid customers as due today.
2. **Operating Calendar Drift & False "Adelantada" Flags**: When an office skips a non-working day (Sundays when `excludeSundays = true`, holidays, or quiet days) or settles a past day late, `renewCollectionDayAfterSettlement` / `OperatingDateResolver.advanceAfterSettlement` blindly increments by `+1 day` without skipping Sundays or catching up empty past dates to the real calendar date (`America/Bogota`). Once trapped behind real time (e.g., 9 days behind), every subsequent payment and loan is stamped with a stale past date, falsely flagging punctual or late payments as `ADELANTADA` across receipt and installment history.

## User Stories & Acceptance Criteria

### US1 — Daily Meta Excludes Installments Prepaid on Earlier Days (Priority: P1)
- **Given** a customer paid today's installment (`dueDate == todayStr`) in full on an earlier day (`lastPaymentDate < todayStr`, `pendingAmount == 0`), **then** its contribution to today's `expectedDailyGoal` MUST be `$0` on Mobile (Collector + Admin) and Desktop (Dashboard + Route).
- **Given** a customer partially prepaid today's installment on an earlier day (e.g., `$4.000` of `$10.000` yesterday), **then** today's `expectedDailyGoal` includes only the remaining balance owed at start of today (`$6.000`), whether still unpaid or paid during today's session.
- **Given** a customer pays today's installment **during today's operating date** (`paidTodayOnInst > 0`), **then** that amount remains part of today's `expectedDailyGoal` so progress rises accurately from `0%` to `100%` without shrinking the goal mid-day.
- **Given** a `DAILY` loan whose next pending installment is strictly in the future (`dueDate > todayStr`, e.g., customer prepaid ahead or today is Sunday), **then** it contributes `$0` to today's Meta and is NOT flagged as due today in Mobile or Desktop route lists.
- **Given** an overdue installment (`dueDate < todayStr`) paid today, **then** today's `expectedDailyGoal` preserves `overduePending + paidTodayOnOverdue` so collecting overdue debt increases progress toward 100% rather than collapsing the denominator.

### US2 — Self-Healing Operating Calendar Without Sunday or Idle-Day Drift (Priority: P1)
- **Given** `excludeSundays = true` and a route closes Saturday's settlement, **then** the next operating date skips Sunday and opens Monday (both Mobile and Desktop).
- **Given** a route's active operating date is in the past (`candidateDate < calendarToday`) and has **zero** unsettled activity (no completed payments, no loan/renewal disbursements, no expenses/cash movements on `candidateDate`), **then** startup, cloud sync hydration, and route selection automatically advance the operating date past empty past days to the earliest open past day WITH unsettled activity, or directly to `calendarToday` (syncing the fresh date & timestamp to `offices.settings.activeOperatingDateByRoute`).
- **Given** a route closes a past day late and intermediate past days have zero unsettled activity, **then** settlement advances directly to `calendarToday` (skipping settled days and Sundays when `excludeSundays = true`).
- **Given** a past operating date **DOES** have unsettled payments or cash movements, **then** the system MUST keep that past operating date open (preserving immutability and ensuring zero unliquidated cash is lost or hidden) AND display a clear amber warning banner on Mobile and Desktop prompting the operator to liquidate that pending day before recording new day's collections.

## Success Criteria
- **SC-001**: 100% parity between Mobile (`localStore.getDailyRouteMetrics` / `TodayCollectionsView`) and Desktop (`TodayCollectionsService` / `DashboardView` / `TodayCollectionsView`) on `expectedDailyGoal`, prepaid customer status, and resolved operating date.
- **SC-002**: Zero modification of immutable closed `daily_settlements` or historical tenant records; empty past operating date `2026-12-16` in `Inversiones FBV` self-heals automatically to `calendarToday` upon opening updated Mobile/Desktop builds.
- **SC-003**: Dedicated unit and integration regression tests pass 100% on both Mobile (`npm run test:finance` + `npm run typecheck`) and Desktop (`.\gradlew.bat test`).
