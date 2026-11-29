# Bug Verification Report: `desktop-settlement-cash-parity`

- **Date**: 2026-11-29
- **Bug Slug**: `desktop-settlement-cash-parity`
- **Verdict**: `verified`

## Automated Verification
- **Command**:
  ```powershell
  .\gradlew.bat --no-daemon compileJava test --tests "com.cartera.settlement.application.SettlementOpeningBaseTest" --tests "com.cartera.settlement.application.Phase2FinancialRemediationTest" --tests "com.cartera.payments.application.DesktopFinancialJourneyTest" --tests "com.cartera.payments.application.DesktopParityTest" --tests "com.cartera.payments.application.AuditFixesTest" --tests "com.cartera.parity.DesktopFullMobileParityTest" --tests "com.cartera.sync.application.DesktopCloudSyncServiceTest" buildOtaPatch
  ```
- **Result**: **51/51 tests PASSED** across all 7 suites (`BUILD SUCCESSFUL`).
- **Key Regression Assertions (`SettlementOpeningBaseTest.settlementSubtractsTodayDisbursementsAndIgnoresOrphanMovementsForExactMobileParity`)**:
  - Opening base excludes orphan `COBRO_HISTORICO` (`+$530.000`) and orphan `DESEMBOLSO` (`-$500.000`) -> resolves to exact **`$656.000`**.
  - Daily settlement subtracts today's `$700.000` cash loan disbursements (`$52.000 + $656.000 - $0 - $700.000`) -> exact **`$8.000`**.
  - Panel Principal (`TodayCollectionsService.getDailyMetricsForRoute`) also excludes orphan `DESEMBOLSO` -> exact **`$8.000`**.
  - Closing settlement with `$8.000` delivered yields `$0` difference (`CUADRADO EXACTO`).

## Live Deployment Verification (`v1.2.9`)
- Added `CashMovementUseCase` parity assertions in `SettlementOpeningBaseTest` verifying `availableBalance(routeId) == $8.000` (fixing `-COP 492,000` in Caja de Ruta) and `listPhysicalMovements(routeId)` excluding orphan movements (`Entradas - Salidas = Base en Caja`).
- **Result**: 51/51 tests PASSED (`BUILD SUCCESSFUL`).
- `kredia-app-1.2.9.jar`: `1,392,909` bytes, SHA-256 `1ecbfef39591fe6a4df1c67dc80eb6240540d9d930c1598604e5e2d09861f021`.
- `latest.json`: `latest_version: "1.2.9"`, `min_shell_version: "1.2.0"`.
