# Data Model: Paridad Total de Motor Financiero y Jornada Operativa

**Feature**: `022-unified-mobile-desktop-engine-parity` | **Date**: 2026-12-04

## 1. Claves en `system_setting` (Desktop) y `offices.settings` (Supabase / Móvil)

| Clave Local (`system_setting`) | Campo JSON (`offices.settings`) | Formato | Reglas |
|---|---|---|---|
| `operating_date::<routeId>` | `activeOperatingDateByRoute["<routeId>"]` | `YYYY-MM-DD` | Fecha de jornada operativa abierta para esa ruta. Nunca retrocede a una fecha que ya tenga liquidación `LIQUIDADA`/`SETTLED`. |
| `operating_date_meta::<routeId>` | `activeOperatingDateMeta["<routeId>"]` | ISO-8601 (`updatedAt`) / `{ date, updatedAt }` | Resolución de conflictos LWW (timestamp más reciente) con regla adicional: una fecha liquidada siempre cede frente a una abierta posterior. |

## 2. Reglas de Deduplicación en `CashLedger`

- **Pagos (`PAGO_CUOTA` / `COBRO_CUOTA` / `COLLECTION`) con `reference_id` no vacío**:
  - Se acumula por `reference_id` un máximo igual a `payment.getAmount()` (o la primera entrada si no existe en índice). Filas duplicadas excedentes se descartan de cálculo y listado físico.
- **Reversos (`ANULACION_PAGO` / `REVERSO_PAGO` / `PAYMENT_REVERSAL`) con `reference_id` no vacío**:
  - Se acumula por `reference_id` un máximo igual a `payment.getAmount()` (o primera salida válida). Cualquier fila duplicada adicional (como un segundo `csm-rev-*` para el mismo `payment.id`) se descarta de cálculo de caja, base automática y listado físico de Caja de Ruta.

## 3. Extensión de `TodayCollectionsService.DailyMetrics`

Campos adicionales (conservando constructores sobrecargados existentes):
- `int overdueCustomersCount` — cantidad de créditos `ACTIVO` con al menos 1 cuota pendiente con `due_date < operatingDate`.
- `BigDecimal expectedDailyGoal` — `expectedTodayFromInstallments + overdueAmount` (idéntico a `local-store.ts`).
- `LocalDate operatingDate` — fecha de jornada operativa con la cual se calcularon todas las métricas.
