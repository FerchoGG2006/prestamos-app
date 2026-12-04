# Contracts: Paridad de Motor Financiero y Jornada Operativa

**Feature**: `022-unified-mobile-desktop-engine-parity` | **Date**: 2026-12-04

## 1. `CashLedger.deduplicateMovements(...)`
- **Entrada**: `List<CashMovementEntity> rawMovements`, `Map<String, PaymentEntity> paymentIndex`.
- **Garantía**:
  - Conserva intactos movimientos sin `reference_id` (inyecciones, gastos, retiros a oficina, retiros papelería).
  - Para `ANULACION_PAGO` / `REVERSO_PAGO` / `PAYMENT_REVERSAL` con `reference_id`: permite como máximo `payment.getAmount()` acumulado por `reference_id`; cualquier movimiento excedente se excluye determinísticamente.
  - Para `PAGO_CUOTA` / `COBRO_CUOTA` / `COLLECTION` con `reference_id`: permite como máximo `payment.getAmount()` acumulado por `reference_id`.

## 2. `OperatingDateResolver`
- `resolveOperatingDate(String routeFilter, LocalDate calendarToday)`:
  - Determina todas las fechas liquidadas por ruta (`daily_settlement` + `collection_session`).
  - Si existe fecha sincronizada en `operating_date::<routeId>`: la toma como base y la avanza `+1` día mientras esté liquidada.
  - Si no existe fecha sincronizada: si hay pagos `APLICADO`/`REGISTRADO` de la ruta con fecha `D` posterior a `lastSettledDate`, `D <= calendarToday` y `D` no liquidada, retorna `max(D)`.
  - En otro caso: arranca en `calendarToday` y avanza `+1` día mientras esté liquidada.
- `recordRouteOperatingDate(String routeId, LocalDate date)` y `advanceAfterSettlement(String routeId, LocalDate settledDate)`:
  - Persiste `operating_date::<routeId>` y `operating_date_meta::<routeId>` en `system_setting`.

## 3. Guardia Anti-Doble-Reverso en Móvil (`local-store.ts`)
- `reversePayment(params)`:
  - Antes de mutar cuotas o `cashMovements`, valida:
    1. `payment.status !== 'REVERSED'`
    2. `!this.cashMovements.some(cm => cm.category === 'PAYMENT_REVERSAL' && cm.referenceId === payment.id)`
  - Si ya fue reversado, lanza error explícito sin agregar un segundo movimiento en `cashMovements`.
