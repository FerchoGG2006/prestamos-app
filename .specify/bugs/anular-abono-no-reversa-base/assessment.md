# Bug Assessment: Botón "Anular Abono" no reversa el cobro en la Base en Oficina y deja el abono resucitado en estado zombie

- **Slug**: anular-abono-no-reversa-base
- **Created**: 2026-12-27
- **Source**: pasted text ("revisa que hay un error en el botón de \"ANULAR ABONO\", no se reversa en la base")
- **Verdict**: valid
- **Severity**: critical

## Report (verbatim or summarized)

> "revisa que hay un error en el botón de \"ANULAR ABONO\", no se reversa en la base"

## Symptom

Al usar el botón **"Anular Abono"** en un crédito, el movimiento de caja `PAYMENT_REVERSAL` (`csm-rev-...`) sí se registra y sube a Supabase, pero el pago vuelve a quedar `COMPLETED`, la cuota vuelve a quedar `PAGADA` y la **Base en oficina** en Móvil **no descuenta el monto anulado** (ni se puede volver a anular porque el sistema bloquea con `"Este abono ya cuenta con un movimiento de reverso registrado"`). Además, cuando un préstamo regular posterior opera con efectivo ajustado (`runningBaselineCash < l.principal`), la fórmula de `cashAvailableInHand` en Móvil absorbe el reverso dentro de `fixedHistoricalCapitalDisbursed`, produciendo un cambio neto de `\$0` en la Base incluso sin error de sincronización.

## Live Evidence (Read-Only Audit — `off-fbv-001` / `Inversiones FBV`)

Auditoría estrictamente de solo lectura en Supabase (`fmcotpmydstyrwcmqazb`, 2026-12-27):

- **Único caso desincronizado en toda la base de datos (todas las oficinas)**:
  - Pago: `pay-1798328270638-vwv6s` (`\$10.000`, `CASH`, crédito **`#00149`** / `loan-1797275682454-8ld4`, `local_created_at = 2026-12-26`).
  - `public.cash_movements` contiene ambos movimientos:
    - `cm-1798328270640`: `INCOME / COLLECTION`, `\$10.000`, `reference_id = pay-1798328270638-vwv6s`, `2026-12-26 18:37:50`.
    - `csm-rev-1798328307513`: `EXPENSE / PAYMENT_REVERSAL`, `\$10.000`, `reference_id = pay-1798328270638-vwv6s`, `"Reverso auditado de abono (#00149): Error"`, `2026-12-26T18:38:27Z` (37 segundos después).
  - **Sin embargo**, en `public.payments` el registro `pay-1798328270638-vwv6s` sigue en **`status = 'COMPLETED'`** con **`notes = ''`** (sin la nota `[ANULADO por ADMIN: Error]`).
  - En `public.installments`, la cuota #9 (`loan-1797275682454-8ld4-cuota-9`) sigue **`status = 'PAGADA'`**, `paid_amount = 10000.00`, `pending_amount = 0.00`, `last_payment_date = '2026-12-26'`.
  - En `public.financial_events`, existe `evt-pay-pay-1798328270638-vwv6s` (`PAYMENT_RECEIVED`, `recorded_at = 2026-12-26T23:37:56Z`), pero **no existe `evt-rev-pay-1798328270638-vwv6s` (`PAYMENT_REVERSED`)**.
  - En `public.payments`, no existe ningún trigger `BEFORE UPDATE` que impida degradar `REVERSED -> COMPLETED`.
- **Impacto directo en los saldos de `Inversiones FBV`**:
  - **Móvil**: `cashAvailableInHand` (Base en oficina) calcula lo cobrado únicamente desde `totalCollectedFromLoans` (`totalAgreed - pendingAmount`) e ignora `PAYMENT_REVERSAL` → la Base quedó inflada en **`+\$10.000`**, el cliente `#00149` aparece con cuota #9 pagada (`-\$10.000` menos de deuda) y el abono queda bloqueado contra re-anulación.
  - **Desktop**: `TodayCollectionsService` sí resta `csm-rev-1798328307513` (`-\$10.000`) de la Base, pero `cuota-9` sigue `PAGADA` (`pending = 0`), provocando un descuadre de **`\$10.000`** entre Móvil y Desktop y reduciendo artificialmente el Patrimonio Administrativo en Desktop en `-\$10.000`.

## Reproduction

1. Registrar un abono en efectivo de `\$10.000` en Móvil sobre un crédito activo y esperar a que sincronice con Supabase (`status = 'COMPLETED'`, cuota `PAGADA`).
2. Pulsar **"Anular Abono"** en `CustomerDetailView` con un motivo válido (≥ 5 caracteres).
3. Ocurre cualquiera de estas condiciones en producción:
   - **(a) Carrera de `pullOnlyFromCloud()` / `pollSyncCursor()` (cada 4 s) durante el debounce de 500 ms**: `mergeCloudPortfolio()` sobrescribe el pago local `REVERSED` con el `COMPLETED` remoto y la cuota local `paidAmount = 0` con `paidAmount = 10000`, mientras conserva el `cashMovement` `PAYMENT_REVERSAL` local; el push siguiente sube `COMPLETED` + `PAGADA` + `csm-rev-...` sin emitir `PAYMENT_REVERSED`.
   - **(b) Conflicto `23505`/`409` en el lote de 50 pagos durante `pushFullPortfolio()`**: el fallback usa `upsert(..., { onConflict: 'id', ignoreDuplicates: true })` (`DO NOTHING`), descartando silenciosamente `status = 'REVERSED'`; luego el pull inmediato ejecuta `reconcileInstallmentsWithCompletedPayments()` y vuelve a pagar la cuota.
   - **(c) Otro dispositivo móvil/web abierto con caché previa**: su temporizador de 45 s (`cloud-sync.ts:316`) ejecuta `syncBidirectional()` (PUSH incondicional incluso sin cambios locales) y sobrescribe en Supabase `REVERSED -> COMPLETED` y `paid_amount = 0 -> 10000`.
   - **(d) Reverso ejecutado en Desktop**: en el primer pull-before-push de `DesktopCloudSyncService.java:1319`, `remotePaid >= localPaid` sobrescribe la cuota revertida a `PAGADA` porque `newlyReversedLoanIds` solo revisa reversos remotos y no locales.
   - **(e) Cálculo local de Base en Móvil (`local-store.ts:3295`)**: si existe un préstamo regular el mismo día o posterior donde `runningBaselineCash < l.principal`, reducir el pago en `sortedInAppCashPayments` reduce en igual monto `fixedHistoricalCapitalDisbursed`, anulando el efecto del reverso en `cashAvailableInHand` (`ΔBase = \$0`).

## Suspected Code Paths

- `mobile/src/infrastructure/storage/local-store.ts:1863-1980` (`mergeCloudPortfolio`) — `this.payments = mergeById(this.payments, remote.payments)` sobrescribe pagos locales `REVERSED` con `COMPLETED` remoto; la fusión de `installments` (L1936-1948) sobrescribe cuotas revertidas localmente (`localPaid < remotePaid`) porque no protege `locallyReversedLoanIds` ni pagos que ya tienen un movimiento `PAYMENT_REVERSAL`.
- `mobile/src/infrastructure/storage/local-store.ts:2086,2123-2182` (`reconcileInstallmentsWithCompletedPayments`) — al resucitar un pago a `COMPLETED`, vuelve a marcar la cuota como `PAGADA`.
- `mobile/src/infrastructure/storage/local-store.ts:3156-3330` (`getDailyRouteMetrics` / `cashAvailableInHand`) — el tope `deducted = Math.min(Math.max(0, runningBaselineCash), l.principal)` en L3295 absorbe reversos de abonos cuando hubo desembolsos regulares posteriores con caja justa; además `sortedInAppCashPayments` asigna `T00:00:00` a pagos con fecha sin hora (`YYYY-MM-DD`), colocándolos antes de préstamos del mismo día.
- `mobile/src/infrastructure/storage/local-store.ts:6269-6443` (`reversePayment`) — no bloquea reversos sobre créditos `RENEWED` ni sobre jornadas ya `SETTLED`; no limpia/recalcula `lastPaymentDate` en cuotas revertidas (afectando el fallback de Meta Spec 026); guarda `reversalMovement.createdAt` con `'Z'` literal sobre hora local Colombia (`-5 h` de desfase UTC); no sincroniza inmediatamente.
- `mobile/src/infrastructure/sync/supabase-client.ts:771-787` (`pushFullPortfolio`) — ante cualquier `23505`/`409` en el lote de 50 pagos, el fallback usa `ignoreDuplicates: true`, descartando silenciosamente las actualizaciones `status = 'REVERSED'` y `notes`.
- `mobile/src/infrastructure/sync/cloud-sync.ts:314-319` (`initializeAutoSync` 45 s timer) — ejecuta `syncNowIfAutoEnabled()` (con PUSH completo) cada 45 segundos incluso con `hasLocalDirtyChanges === false`, permitiendo que un dispositivo inactivo con caché vieja sobrescriba reversos recientes en Supabase.
- `mobile/src/presentation/views/collector/CustomerDetailView.tsx:349-382` (`handleConfirmAuditAction`) — no invoca `cloudSyncEngine.scheduleRealtimeSync(150)` tras `reversePayment` / `cancelLoan`.
- `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java:1256-1325,2111-2126` — en pull-before-push no protege `locallyReversedLoanIds` (sobrescribe cuotas revertidas localmente cuando `remotePaid >= localPaid`); en push de pagos cae al mismo fallback `ignoreDuplicates = true` ante un `409`.
- `desktop/src/main/java/com/cartera/payments/application/ReversePaymentUseCase.java:104-134` y `desktop/src/main/java/com/cartera/ui/views/CustomersView.java:1400` — si un pago sincronizado no tiene filas en `payment_allocation`, `restoredCount = 0` sin fallback determinista; `CustomersView` omite `OfficialReceiptService.voidReceiptAsync(...)`.
- `supabase/migrations/` (ausencia de trigger en `public.payments`) — no existe protección en PostgreSQL contra degradar `payments.status` de `REVERSED` a `COMPLETED`, permitiendo resurrección desde clientes desactualizados.

## Root Cause Hypothesis

**Confianza: alta (100% verificada en código y en datos reales de producción de `off-fbv-001`).**

El error es causado por una cadena compuesta de defectos de sincronización monotónica y cálculo de Base:
1. **`payments.status = 'REVERSED'` no es tratado como estado terminal monotónico** ni en `localStore.mergeCloudPortfolio()`, ni en el fallback de `upsert` de pagos (Móvil y Desktop), ni en el temporizador de 45 s de Móvil (que hace PUSH sin cambios locales), ni en un trigger de PostgreSQL. Cuando `pullOnlyFromCloud()` o un segundo dispositivo se cruza con la anulación (o cuando el lote de 50 pagos cae en `ignoreDuplicates: true`), el pago vuelve a `COMPLETED` y la cuota vuelve a `PAGADA`, mientras el movimiento `csm-rev-...` (`PAYMENT_REVERSAL`) queda persistido de forma huérfana, bloqueando cualquier reintento y dejando la Base de Móvil sin reversar (`+\$10.000`).
2. **En Desktop**, `DesktopCloudSyncService` protege `payment.status = 'ANULADO'` pero olvida proteger las cuotas de créditos con reverso local pendiente durante el pull-before-push (`remotePaid >= localPaid`).
3. **En Móvil (`getDailyRouteMetrics`)**, el tope `Math.min(Math.max(0, runningBaselineCash), l.principal)` hace que, cuando existan desembolsos regulares posteriores con caja justa/negativa, la anulación de un abono reduzca tanto `totalCollectedFromLoans` como `totalCapitalOut` en el mismo monto, impidiendo que la Base baje incluso en operación 100% offline.

## Proposed Remediation

**Preferred**:
1. **Inmutabilidad monotónica en Supabase (nueva migración SQL)**:
   - Trigger `BEFORE UPDATE ON public.payments` que impida degradar `OLD.status IN ('REVERSED', 'ANNULLED')` de regreso a `'COMPLETED'` (si llega un upsert atrasado con `COMPLETED`, preserva `OLD.status`, `OLD.notes` y evita resucitar el pago; nunca falla el sync del cliente atrasado).
   - Opcional (previa aprobación explícita del usuario): reparar únicamente el registro atascado `pay-1798328270638-vwv6s` (`Inversiones FBV`, `#00149`, `\$10.000`) marcando `payments.status = 'REVERSED'`, `notes = '[ANULADO por ADMIN: Error]'`, restaurando `loan-1797275682454-8ld4-cuota-9` (`paid_amount = 0, pending_amount = 10000, status = 'VENCIDA', last_payment_date = NULL`) e insertando el evento inmutable `evt-rev-pay-1798328270638-vwv6s` (`PAYMENT_REVERSED`, idempotente).
2. **Móvil — Protección de reversos en `mergeCloudPortfolio`, `reversePayment`, `supabase-client`, `cloud-sync` y `CustomerDetailView`**:
   - **`local-store.ts` (`mergeCloudPortfolio`)**:
     - Proteger estado terminal `REVERSED`/`ANNULLED` en `payments` (nunca dejar que un `COMPLETED` remoto sobrescriba un `REVERSED` local) y derivar `locallyReversedLoanIds` (más cualquier pago cuyo `id` ya tenga `PAYMENT_REVERSAL` en `cashMovements`).
     - En la fusión de `installments`, si el crédito está en `locallyReversedLoanIds`, preservar las cuotas revertidas localmente (`localInst`) hasta que el servidor confirme el reverso.
     - En `reversePayment`: bloquear reverso sobre créditos `RENEWED` y sobre jornadas ya cerradas (`SETTLED`); limpiar/recalcular `lastPaymentDate` en cuotas revertidas; guardar `reversalMovement.createdAt` en formato local Colombia (`YYYY-MM-DD HH:mm:ss` sin `'Z'` errónea).
     - Revisar la fórmula de `cashAvailableInHand` (`local-store.ts:3251-3330`) para que la anulación de un abono SIEMPRE reduzca exactamente el monto anulado en `cashAvailableInHand` (o `collectedDigitalToday` si es pago digital del día), sin ser absorbido por el tope histórico de préstamos regulares (preservando 100% de compatibilidad con las suites existentes de migraciones y renovaciones).
   - **`supabase-client.ts` (`pushFullPortfolio`)**:
     - En el fallback individual de `payments` ante `23505`/`409`, usar `upsert(row, { onConflict: 'id', ignoreDuplicates: false })` primero y solo si esa fila específica falla por `idempotency_key`, hacer `UPDATE` explícito de `status` y `notes` cuando `row.status === 'REVERSED'`, para que jamás se descarte un reverso.
   - **`cloud-sync.ts`**:
     - En el temporizador de respaldo de 45 s, ejecutar `pollSyncCursor()` / `pullOnlyFromCloud()` cuando `!this.hasLocalDirtyChanges` (en lugar de `pushFullPortfolio()` incondicional), evitando que dispositivos inactivos sobrescriban reversos hechos desde otro equipo.
     - Si `pullOnlyFromCloud()` detecta que `hasLocalDirtyChanges` se activó mientras el pull estaba en vuelo, aún respetar las guardas monotónicas de `mergeCloudPortfolio` y disparar push inmediato.
   - **`CustomerDetailView.tsx`**:
     - Llamar a `cloudSyncEngine.scheduleRealtimeSync(150)` inmediatamente tras `reversePayment` y `cancelLoan`.
3. **Desktop — Protección de reversos locales y paridad completa**:
   - **`DesktopCloudSyncService.java`**:
     - En `hydrateOfficeFromCloud`, detectar `locallyReversedLoanIds` (pagos `ANULADO` locales cuyo par remoto aún es `COMPLETED`) y proteger sus cuotas contra sobrescritura por `remotePaid >= localPaid`.
     - En `pushLocalChangesToCloud`, al caer en conflicto `409` en `payments`, reintentar cada fila con `ignoreDuplicates = false` (o `PATCH` explícito de `status=REVERSED`) para que las anulaciones nunca se omitan.
   - **`ReversePaymentUseCase.java` y `CustomersView.java`**:
     - Agregar fallback seguro en `ReversePaymentUseCase` cuando `allocations.isEmpty()` (mismo criterio determinista sobre últimas cuotas pagadas, preservando error si no hay cuotas pagadas) y limpiar `lastPaymentDate` si existiera.
     - Llamar `OfficialReceiptService.voidReceiptAsync("PAYMENT", finalPayId, "REVERSED")` en `CustomersView.java` igual que en `Customer360Dialog.java`.

**Files likely to change**:
- `supabase/migrations/20261227000000_immutable_payment_reversal_guard.sql`
- `mobile/src/infrastructure/storage/local-store.ts`
- `mobile/src/infrastructure/sync/supabase-client.ts`
- `mobile/src/infrastructure/sync/cloud-sync.ts`
- `mobile/src/presentation/views/collector/CustomerDetailView.tsx`
- `mobile/src/infrastructure/sync/__tests__/cloud-sync-safety.test.ts`
- `mobile/src/core/utils/__tests__/fintech-tier1-hardening.test.ts`
- `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java`
- `desktop/src/main/java/com/cartera/payments/application/ReversePaymentUseCase.java`
- `desktop/src/main/java/com/cartera/ui/views/CustomersView.java`
- `desktop/src/test/java/com/cartera/sync/application/DesktopCloudSyncServiceTest.java`
- `desktop/src/test/java/com/cartera/payments/application/ReversePaymentUseCaseTest.java`

**Tests to add or update**:
- Móvil: anular abono en efectivo con y sin préstamos regulares posteriores con caja negativa → verificar que `cashAvailableInHand` baja exactamente el monto anulado, `activeCapitalInStreet` sube el mismo monto y `totalAdministrativeCapital` permanece idéntico (`Δ = 0`).
- Móvil: anular abono digital del día → `collectedDigitalToday` baja el monto anulado y `cashAvailableInHand` queda intacto.
- Móvil: carrera `reversePayment()` + `mergeCloudPortfolio()` con snapshot remoto atrasado (`COMPLETED` + cuota `PAGADA`) → el pago sigue `REVERSED`, la cuota sigue pendiente y el push siguiente sube `REVERSED` sin resucitar.
- Móvil: conflicto `409`/`23505` en otro pago del mismo lote de 50 pagos → el pago `REVERSED` sí actualiza su estado en Supabase.
- Móvil: dispositivo inactivo (`hasLocalDirtyChanges = false`) en ciclo periódico de 45 s → no ejecuta `pushFullPortfolio()`.
- Desktop: `ReversePaymentUseCase` local seguido de `DesktopCloudSyncService` pull-before-push con pago aún `COMPLETED` en nube → cuotas revertidas no se sobrescriben y el push sube `REVERSED` + cuotas restauradas + `ANULACION_PAGO`.
- Regresión completa: 127 pruebas de renovaciones, migraciones (`backup-and-newloan.test.ts`), papelería (`paperwork-and-settlement.test.ts`), eliminación segura (`customer-delete-history-protection.test.ts`) y Meta Spec 026.

## Risks & Considerations

- **Fórmula de Base histórica (`local-store.ts:3251-3330`)**: las oficinas migradas de cartulina física (como `Inversiones FBV`, donde `initialCashBase = 0`) dependen del cálculo de `initialCollected` y `fixedHistoricalCapitalDisbursed`. Cualquier ajuste debe validarse contra la totalidad de suites existentes (`backup-and-newloan.test.ts`, `paperwork-and-settlement.test.ts`, `customer-delete-history-protection.test.ts`, `renewal-matrix`) para garantizar cero regresiones de paridad entre Móvil y Desktop.
- **Datos en producción (`off-fbv-001`)**: no se ha modificado ningún registro en Supabase durante este diagnóstico. La reparación puntual del registro atascado `pay-1798328270638-vwv6s` (`#00149`, `\$10.000`) solo debe ejecutarse con autorización explícita del usuario.
- **Versionado y despliegue**: tras aplicar y verificar la corrección, publicar nueva versión en todos los canales (Mobile Web/PWA `1.2.45`, Android/iOS EAS OTA `preview` y `production`, y Desktop OTA `v1.2.20`).

## Open Questions

- Confirmar si, además de aplicar la corrección permanente en Móvil, Desktop y Supabase, autorizas corregir en Supabase el único pago que quedó atascado ayer en **Inversiones FBV** (`#00149`, abono `\$10.000` del `2026-12-26` con motivo `"Error"`, pasando el pago a `REVERSED` y reabriendo la cuota #9 para que Teléfono y Desktop cuadren al peso exacto).
