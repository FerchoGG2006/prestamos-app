# Contract: Hoja de Ruta PDF (2 Columnas) & Role/Order Parity

## 1. Page & Column Geometry (Desktop & Mobile 1:1)

- **Page**: Letter Portrait (`612 x 792 pt`).
- **Margins**: Left/Right `16 pt`, usable width `580 pt`.
- **Two Columns per Page**:
  - Left column: `x = 16 .. 301` (`285 pt`).
  - Center gutter: `10 pt` (`x = 301 .. 311`) with subtle vertical dashed guide at `x = 306`.
  - Right column: `x = 311 .. 596` (`285 pt`).
- **Rows per Page**:
  - Table starts at `topY = 58 pt`, header height `17 pt`, row height `24.5 pt`, footer line at `topY = 764 pt`.
  - `ROWS_PER_COLUMN = 27` -> **`54` clients per page** (`#01..#27` left column top-to-bottom, `#28..#54` right column top-to-bottom).
- **Sub-columns inside each `285 pt` column**:
  1. `#` (`16 pt`): sequential visit stop (`01`, `02`, ...).
  2. `CLIENTE / DIRECCIÓN` (`122 pt`): Line 1 `Nombre · Negocio`; Line 2 `Dirección · Barrio · Teléfono` (NEVER cédula).
  3. `CRÉDITO` (`47 pt`): Line 1 `principal_k x total_k` (e.g. `300 x 360`, `1.000 x 1.200`); Line 2 frequency (`Diario`, `Semanal`, `Quincenal`, `Mensual`, `Fecha Fija`).
  4. `CUOTA` (`46 pt`): Line 1 COP amount (`$ 12.000`); Line 2 `Cta X/Y`.
  5. `SALDO / EST.` (`54 pt`): Line 1 remaining balance (`$ 192.000`); Line 2 `Al día` (emerald), `MORA $80.000` (crimson + `2 pt` left bar + subtle rose row tint), or `PROM $60.000` (amber).

## 2. Forbidden Elements (Explicitly Excluded by User)

- NO KPI cards (`Paradas en ruta`, `Meta cuotas hoy`, `Mora acumulada`, `Cartera en ruta`).
- NO pen-entry columns (`OK`, `ABONO ($)`, `OBS.`).
- NO `Cuadre de campo al finalizar la jornada` box or signature lines.
- NO customer ID / cédula numbers.

## 3. Loan Pair Notation (`formatThousands`)

- Formula: `principal / 1000` + `" x "` + `totalAgreed / 1000` (exact `BigDecimal` in Desktop, integer/rounded precision in Mobile).
- Examples:
  - `300.000` / `360.000` -> `300 x 360`
  - `500.000` / `600.000` -> `500 x 600`
  - `1.000.000` / `1.200.000` -> `1.000 x 1.200`
  - `350.500` / `420.600` -> `350,5 x 420,6`

## 4. Ordering & Reordering Contract

- Within each route section, stops are sorted strictly by `orderIndex > 0` ascending, then `fullName` ascending.
- Moving stop at index `from` (e.g. last index `N-1`) to 1-based target position `targetPos` (e.g. `5`, clamped to `1..N`):
  - Removes item from `from` and inserts at `targetPos - 1`.
  - Reassigns contiguous `orderIndex = 1..N`, persists locally, and schedules cloud sync (`KEY_CUSTOMER_ORDER_DIRTY` in Desktop; `localStore.updateCustomerOrder` -> `notify()` -> `cloudSyncEngine.scheduleRealtimeSync` in Mobile).
- Printing immediately after reorder outputs the relocated customer at `#05` in the PDF.

## 5. Role Access & UI Placement Contract

- **Desktop**: Button **`Imprimir Hoja de Ruta`** in top action bar of **`Ruta y Cobros de Hoy`** (`TodayCollectionsView.java`), plus **`Mover a #`** next to `Subir` and `Bajar`.
- **Mobile**: Button **`PDF`** (accessible label `"Imprimir Hoja de Ruta PDF"`) in header action row (`routeHeaderActionsRow`) of section **`Ruta`** (`TodayCollectionsView.tsx` when `viewMode === 'ROUTE'`).
  - Gate rule: `canPrintRouteSheet === true` **ONLY** when `isAdminMode === true` AND `userRole` is `'ADMIN'` or `'SUPER_ADMIN'`.
  - For `'COBRADOR'`, `'SUPERVISOR'`, or Admin viewing `"Ver Cobrador"` (`isAdminMode === false`), `canPrintRouteSheet` MUST be `false` (hidden in UI and blocked in handler).
