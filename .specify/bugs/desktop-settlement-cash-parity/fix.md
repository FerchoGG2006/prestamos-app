# Bug Fix Report: `desktop-settlement-cash-parity`

- **Date**: 2026-11-29
- **Bug Slug**: `desktop-settlement-cash-parity`
- **Target Version**: Desktop OTA `v1.2.8` → `v1.2.9` (extended to `Caja de Ruta` / `CashMovementUseCase`)

## Summary of Changes

1. **`desktop/src/main/java/com/cartera/settlement/application/SettlementUseCase.java`**:
   - Excluded `COBRO_HISTORICO`, `REVERSO_HISTORICO`, and orphan `DESEMBOLSO` rows (whose `referenceId` is non-blank and missing from `loanRepository`) in `computeAutomaticOpeningRouteBase`, and added `route.initialCashBase` parity.
   - Added `computeDailyRouteOutflows(...)` calculating `disbursedToday` (`DESEMBOLSO` + `DESEMBOLSO_RENOVACION` minus `ANULACION_CREDITO`, ignoring orphan `DESEMBOLSO`) and `withdrawnToOfficeToday` (`RECAUDO_OFICINA` / `RETIRO_OFICINA`, excluding the closing settlement withdrawal itself).
   - Applied the canonical daily cash reconciliation formula (`signedNetCashFlow = collectedCash + openingBase - routeExpenses - disbursedToday - withdrawnToOfficeToday; netExpectedCash = max(0, signedNetCashFlow)`) in both `buildDaySummary` and `closeSettlement`.
   - Extended `DaySettlementSummary` (with full backward-compatible constructors) to expose `disbursedToday`, `withdrawnToOfficeToday`, and `signedNetCashFlow`.

2. **`desktop/src/main/java/com/cartera/collections/application/TodayCollectionsService.java`**:
   - Excluded orphan `DESEMBOLSO` cash movements whose non-blank `referenceId` is absent from `loanRepository` in `getDailyMetricsForRoute`, matching Mobile's cash balance to the exact peso.

3. **`desktop/src/main/java/com/cartera/ui/views/SettlementManagementView.java` & `WhatsAppReceiptUtil.java`**:
   - Added Card **5. (-) Salidas / Desembolsos** (purple highlight, plus office advances note when > 0) and updated Card **6. (=) Efectivo Neto a Rendir a Oficina** with live formula & deficit-covered-by-base indicator.
   - Updated WhatsApp daily settlement report overload to include `Salidas / Desembolsos` and `Avances a oficina`.

4. **`desktop/src/main/java/com/cartera/infrastructure/version/AppVersion.java`**:
   - Bumped `CURRENT` to `"1.2.8"`.

5. **Tests Updated / Added**:
   - `SettlementOpeningBaseTest.settlementSubtractsTodayDisbursementsAndIgnoresOrphanMovementsForExactMobileParity()`: reproduces exact FBV `2026-11-28` data (`$656k` base + `$52k` cash - `$700k` disbursements = `$8k`, with `+$530k` orphan `COBRO_HISTORICO` and `-$500k` orphan `DESEMBOLSO` ignored in both `SettlementUseCase` and `TodayCollectionsService`).
   - Updated `DesktopFinancialJourneyTest` and `DesktopFullMobileParityTest` to align with canonical disbursement deduction and `patchOfficeProfileAndSettings`.
   - **Result**: 51/51 tests across all 7 suites PASS (`BUILD SUCCESSFUL`).
