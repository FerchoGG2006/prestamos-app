# Phase 0 Research: Paridad Total de Motor Financiero y Jornada Operativa

**Feature**: `022-unified-mobile-desktop-engine-parity` | **Date**: 2026-12-04

## Decision 1: Deduplicación centralizada de `cash_movement` en `CashLedger` (100% `BigDecimal`, cero regresiones)
- **Decision**: Centralizar en `CashLedger.deduplicateMovements(List<CashMovementEntity>, Map<String, PaymentEntity>)` la regla determinista de deduplicación de `PAGO_CUOTA` y `ANULACION_PAGO` por `reference_id` (tope máximo de reversos por `payment_id` = monto del pago original; ordenando cronológicamente por `createdAt` + `id` para conservar la primera fila legítima y descartar duplicados posteriores), y consumir esa única lista limpia en `TodayCollectionsService`, `CashMovementUseCase` (`availableBalance` + `listPhysicalMovements`) y `SettlementUseCase` (`computeAutomaticOpeningRouteBase`). Además, filtrar duplicados en `DesktopCloudSyncService` al bajar `cash_movements` de Supabase y blindar `reversePayment` en `mobile/src/infrastructure/storage/local-store.ts`.
- **Rationale**: Garantiza `$0` de diferencia frente a Móvil incluso ante reversos duplicados históricos en Supabase (como `pay-1796133742095-wk1kx` con `-$10.000` duplicado) sin romper los tests de escritorio que verifican saldos negativos explícitos (`DesktopParityTest`, `SettlementOpeningBaseTest`).

## Decision 2: Paridad exacta de Fondos Digitales (`collectedDigitalToday`) vs. Base Operativa
- **Decision**: En `TodayCollectionsService.getDailyMetricsForRoute(date, routeFilter)`, separar los cobros digitales netos **de la jornada operativa `date`** hacia `digitalBalance` (`Fondos digitales`) mientras los cobros digitales netos de jornadas **anteriores a `date`** se integran a `cashBalance` (`Base en caja` / `Base en oficina`), replicando exactamente `local-store.ts` (líneas 2957–2972):
  `Patrimonio = Cartera en calle + Base en efectivo + Digital de jornada activa`.
- **Rationale**: Mantiene 100% compatibilidad con todos los tests existentes (que evalúan pagos digitales del día en curso) y garantiza que en oficinas reales con pagos digitales históricos Desktop y Móvil muestren exactamente el mismo desglose `Base` vs `Digital` y el mismo `Patrimonio`.

## Decision 3: Resolvedor Determinista de Jornada Operativa Activa (`OperatingDateResolver`) + Sincronización en `offices.settings`
- **Decision**: Crear `OperatingDateResolver` (`@Service`) en `com.cartera.collections.application` y sincronizar `activeOperatingDateByRoute` + `activeOperatingDateMeta` dentro de `offices.settings` (tanto en `DesktopCloudSyncService` como en `mobile/src/infrastructure/sync/supabase-client.ts` + `cloud-sync.ts` + `local-store.ts`).
  - **Regla de resolución por ruta** (`resolveOperatingDate(routeId, calendarToday)`):
    1. Recopilar el conjunto de fechas ya cerradas/liquidadas (`daily_settlement` con estado `LIQUIDADA`/`SETTLED`/`CERRADA`, cruzado con `collection_session.session_date`).
    2. Determinar la fecha de la última liquidación cerrada (`lastSettledDate`).
    3. Revisar si existe `operating_date::<routeId>` sincronizado en `system_setting`: si existe y NO está liquidada, es candidata prioritaria; si ya está liquidada, avanzar día a día hasta la siguiente fecha no liquidada (idéntico a `reconcileActiveSessionWithSettlements` en Móvil).
    4. Si no existe `operating_date::<routeId>` sincronizado aún (retrocompatibilidad inmediata con oficinas ya activas como Inversiones FBV): buscar si existen pagos `APLICADO`/`REGISTRADO` de esa ruta con fecha `D` **posterior a `lastSettledDate`**, `D <= calendarToday` y `D` **no liquidada**. Si existen, la jornada abierta ES el `max(D)` (para Inversiones FBV: `lastSettledDate = 2026-11-30`, pagos abiertos en `2026-12-01` → resuelve automáticamente `2026-12-01`!).
    5. Si no hay pagos abiertos previos, iniciar en `calendarToday` y avanzar `+1` día mientras `isSettled(routeId, candidate)` (máx. 31 días).
  - **Vista consolidada (`ALL`)**: si todas las rutas comparten fecha o solo hay 1 ruta activa, retorna esa fecha; si hay varias rutas con fechas distintas, prioriza la jornada abierta más reciente que tenga actividad/pagos sin liquidar o la mínima jornada abierta.
  - **Al cerrar liquidación en Desktop (`SettlementUseCase.closeSettlement`)**: avanzar y persistir `operating_date::<routeId>` al siguiente día no liquidado (`settlementDate.plusDays(1)` saltando fechas ya cerradas) y marcar `settings_local_dirty` para sincronizar a Supabase.
- **Rationale**: Cero migraciones SQL destructivas, funciona incluso si un cobrador móvil no tiene permiso `UPDATE` sobre `offices` (RBAC Spec 020), y alinea de forma instantánea Desktop con el celular desde el primer segundo tras actualizar.

## Decision 4: Paridad de `Meta esperada`, `Cobrados X/Y` y `overdueCustomersCount`
- **Decision**:
  - En `TodayCollectionsService.getTodayCollectionItemsForRoute(date, routeFilter)`: distinguir `isPaidToday` (**exclusivamente** `loansPaidToday.contains(loan.getId())`, es decir, existe un pago real aplicado en la jornada `date`) de una cuota ya adelantada en un día previo (que se clasifica como `"AL DÍA"` / `"PRÓXIMA CUOTA"`, nunca `"PAGADO HOY"`).
  - En `DailyMetrics`: añadir campos `overdueCustomersCount` y `expectedDailyGoal` (`expectedTodayFromInstallments + overdueTotalAmount`, idéntico a `local-store.ts` líneas 2591–2624), preservando constructores sobrecargados retrocompatibles.
  - En `DashboardView`: mostrar `Jornada activa: <fecha>` (con etiqueta visual destacada si difiere de `LocalDate.now()`), usar `m.expectedDailyGoal()` y `m.overdueCustomersCount()` (ej. `5 cliente(s) en mora` en lugar de contar cuotas/alertas sueltas).
- **Rationale**: Elimina la contradicción `COBRADO HOY: COP 0` + `Cobrados: 1 / 11` y alinea `Meta`, `% avance`, `Mora` y `Clientes en mora` 1:1 con Móvil.
