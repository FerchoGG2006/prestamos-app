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

## Live Deployment Verification (`v1.2.8`)
- `kredia-app-1.2.8.jar`: `1,392,098` bytes, SHA-256 `cf767b975be0a1be698356691c9a23fbecc19337781f8e250960deee2515685a`.
- `latest.json`: `846` bytes, `latest_version: "1.2.8"`, `min_shell_version: "1.2.0"`.
