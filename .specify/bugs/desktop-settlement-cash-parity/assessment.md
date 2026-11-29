# Bug Assessment: `desktop-settlement-cash-parity`

- **Date**: 2026-11-28
- **Severity**: High (Financial reconciliation mismatch in Daily Settlement)
- **Status**: Assessed (awaiting fix approval)

## Reported Symptom
On 2026-11-28 for Inversiones FBV (`Galeria` / `route-1`), Desktop **Liquidación y Arqueo Diario de Rutas** (`v1.2.7`) displays **`COP 738,000`** as *Efectivo Neto a Rendir a Oficina*, while Mobile **Mi Cuadre del Día** displays **`$8.000`** (`$730.000` discrepancy):

| Line Item | Mobile (`Mi Cuadre del Día`) | Desktop (`Liquidación y Arqueo`) | Delta |
|---|---:|---:|---:|
| Cobrado en Efectivo Hoy | `+$52.000` | `+$52.000` | `$0` |
| (+) Base de Inicio (Ruta) | `+$656.000` | `+$686.000` | `+$30.000` |
| (-) Gastos de Ruta | `-$0` | `-$0` | `$0` |
| (-) Salidas / Desembolsos en Efectivo | `-$700.000` | *(omitted)* | `+$700.000` |
| **(=) Efectivo Neto a Rendir** | **`$8.000`** | **`$738.000`** | **`+$730.000`** |

## Verified Root Causes

### Root Cause 1 (`+$700.000` — Missing daily disbursements & office withdrawals in Desktop Settlement)
- **Files**:
  - `desktop/src/main/java/com/cartera/settlement/application/SettlementUseCase.java` (`buildDaySummary` L484-489, `closeSettlement` L759-764)
  - `desktop/src/main/java/com/cartera/ui/views/SettlementManagementView.java` (`buildMetrics` L207-270)
- **Evidence**: On `2026-11-28`, two cash loans were disbursed on `route-1`:
  - `#00134` Joel Mercado: `$200.000` (`cm-1795891464979`)
  - `#00135` Michandriz Vivanco: `$500.000` (`cm-1795901349017`)
- Desktop computes `netExpectedCash = collectedCash + openingBase - routeExpenses` and never subtracts today's `DESEMBOLSO` / `DESEMBOLSO_RENOVACION` (minus `ANULACION_CREDITO`) or `RECAUDO_OFICINA` / `RETIRO_OFICINA` outflows, unlike Mobile's canonical `calculateDailyCashReconciliation`.

### Root Cause 2 (`+$30.000` — Orphan `cash_movement` rows skewing Desktop `computeAutomaticOpeningRouteBase` and `TodayCollectionsService`)
- **Files**:
  - `desktop/src/main/java/com/cartera/settlement/application/SettlementUseCase.java` (`computeAutomaticOpeningRouteBase` L343-384)
  - `desktop/src/main/java/com/cartera/collections/application/TodayCollectionsService.java` (`getDailyMetricsForRoute` L312-355)
- **Evidence in `C:\Users\ASUS\.sistema-cartera\cartera.db`**:
  1. `SettlementUseCase.computeAutomaticOpeningRouteBase` did **not** exclude `COBRO_HISTORICO` / `REVERSO_HISTORICO` (`+$530.000` net from deleted Nov 11-12 payments), whereas `TodayCollectionsService.java:322` already skips them.
  2. `cash_movement` still holds one orphan `DESEMBOLSO` row (`cm-1795628103974`, `-$500.000`, `2026-11-25`, `#00130` Michandriz Vivanco) whose parent loan (`loan-1795628103974`) was deleted prior to the tombstone/cascade fix. Neither `SettlementUseCase` nor `TodayCollectionsService` skips orphan `DESEMBOLSO` rows whose `reference_id` no longer exists in `loan`.
  3. Net delta in Desktop Opening Base: `+$530.000 - $500.000 = +$30.000` (`$686.000` vs true physical base `$656.000`).

## Proposed Remediation
1. **Desktop `SettlementUseCase.java`**:
   - Exclude `COBRO_HISTORICO`, `REVERSO_HISTORICO`, and orphan `DESEMBOLSO` (where `referenceId` is non-blank and missing from `loanRepository`) in `computeAutomaticOpeningRouteBase` (plus include `route.initialCashBase` for full parity).
   - Compute `disbursedToday` (`DESEMBOLSO` + `DESEMBOLSO_RENOVACION` minus `ANULACION_CREDITO` for the route/date, excluding orphan `DESEMBOLSO`) and `withdrawnToOfficeToday` (`RECAUDO_OFICINA` / `RETIRO_OFICINA` prior to settlement close) in BOTH `buildDaySummary` and `closeSettlement`.
   - Apply canonical formula: `signedNetCashFlow = collectedCash + openingBase - routeExpenses - disbursedToday - withdrawnToOfficeToday`; `netExpectedCash = max(0, signedNetCashFlow)`.
   - Extend `DaySettlementSummary` (preserving backward-compatible constructors) with `disbursedToday` and `withdrawnToOfficeToday`.
2. **Desktop `TodayCollectionsService.java`**:
   - Also skip orphan `DESEMBOLSO` rows whose `referenceId` does not exist in `allLoans` so Panel Principal (`Base en Caja`) matches Mobile (`$8.000`) to the exact peso.
3. **Desktop `SettlementManagementView.java`**:
   - Display `(-) Salidas / Desembolsos en Efectivo` (and `(-) Avances a Oficina` when > 0) cleanly in the settlement summary cards and WhatsApp report, and update subtitle of `Efectivo Neto a Rendir`.
4. **Tests & Release**:
   - Add JUnit parity test verifying exact match (`$52k + $656k - $0 - $700k = $8k`) and orphan movement exclusion; verify all Desktop tests pass; publish Desktop OTA `v1.2.8`.
