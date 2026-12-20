# Bug Assessment: Eliminación de cliente borra historial de créditos pagados y abre hueco negativo en Base en oficina

- **Slug**: customer-delete-wipes-paid-history-base
- **Created**: 2026-12-20
- **Source**: pasted text (reporte de producción — oficina `Inversiones FBV`, `off-fbv-001`)
- **Verdict**: valid
- **Severity**: critical

## Report (verbatim or summarized)

> En `Inversiones FBV`, el administrador desembolsó un crédito de `$400.000` a Isabella Bermúdez teniendo "ciento y pico" de base en oficina (`+$143.000` reales). Al notar que quedó en modalidad `DIARIO` en lugar de `SEMANAL`, eliminó el cliente y volvió a registrar el crédito de `$400.000` en `SEMANAL`. Tras eliminar el cliente, la Cartera en calle bajó normalmente pero la Base en oficina siguió negativa (`-$237.000`); al volver a meter el préstamo de `$400.000`, el saldo negativo aumentó hasta `-$615.000`.

## Symptom

Al eliminar un cliente en la app móvil (`localStore.deleteCustomer` + RPC `public.delete_customer_completely`) para corregir un crédito recién creado con error, si el cliente tenía créditos históricos ya pagados/migrados o abonos en jornadas cerradas, el sistema borra en cascada **todo** el historial financiero del cliente (préstamos antiguos pagados, abonos liquidados y movimientos de caja), arrancando ese dinero histórico de `Base en oficina` y `Patrimonio operativo`.

**Reconstrucción forense exacta en `Inversiones FBV` (`off-fbv-001`) verificada contra `public.financial_events`, `public.deleted_entities` y `daily_settlement` cerradas:**

1. Existían dos fichas de `Isabella Bermúdez`: `cust-1794516619569` (migrada el 12-nov) y `cust-1795280060156` (creada el 21-nov).
2. `cust-1794516619569` acumulaba **`+$380.000`** netos reales ya cobrados y liquidados en jornadas cerradas:
   - Crédito `#00108` (`loan-1794516619588`, `MIGRACION`, `$300.000` → `$360.000`, pagado 100%): `$180.000` en cartulina previa + `$90.000` (`2026-11-15`, liquidado) + `$90.000` (`2026-11-23`, liquidado) = **`+$360.000`**.
   - Crédito `#00128` (`loan-1795477858214`, `NUEVO`, `$100.000` → `$120.000`, pagado 100% el `2026-11-29`, liquidado): `-$100.000` desembolso + `$120.000` cobro = **`+$20.000`**.
3. Antes del crédito de hoy (`2026-12-19` / jornada `2026-12-13`), la base real era **`+$143.000`**.
4. A las 3:19 PM (`20:19:56Z`) se creó `#00153` (`loan-1797711590016-qz05`, `$400.000` `DAILY`) sobre `cust-1794516619569` → Base bajó a **`-$257.000`**.
5. A las 3:47 PM (`20:47:05Z`) el administrador pulsó **Eliminar Cliente** sobre `cust-1794516619569`. El borrado en cascada eliminó los 3 créditos (`#00108`, `#00128`, `#00153`) y los 3 pagos liquidados: devolvió `+$400.000` del crédito erróneo pero destruyó **`-$380.000`** del historial cobrado → Base quedó en **`-$237.000`** (en vez de volver a `+$143.000`), y los cierres del `15-nov`, `23-nov` y `29-nov` quedaron con diferencias de `$90.000`, `$90.000` y `$120.000` frente a `payment`.
6. A las 6:16 PM (`23:16:55Z`) se creó `#00151` (`loan-1797722215437-atpv`, `$400.000` `WEEKLY`) sobre `cust-1795280060156` → Base bajó a **`-$637.000`**, y tras dos cobros posteriores (`+$10.000` + `+$12.000`) cerró en **`-$615.000`** (cuando el saldo contable real es **`-$235.000`** = `+$143.000 + $22.000 - $400.000`, exactamente `$380.000` arriba).

## Reproduction

1. Tener un cliente con al menos 1 crédito previo `PAID` (o `MIGRACION` cobrado) que haya aportado efectivo a `Base en oficina` (ej. `+$380.000`).
2. Desembolsar un nuevo crédito de `$400.000` al mismo cliente (Base baja `$400.000`).
3. Ejecutar **Eliminar Cliente** en Mobile (`localStore.deleteCustomer` + `delete_customer_completely`).
4. Observar que `Cartera en calle` vuelve al valor anterior, pero `Base en oficina` y `Patrimonio operativo` pierden permanentemente los `$380.000` históricos ya cobrados del cliente.

## Suspected Code Paths

- `mobile/src/infrastructure/storage/local-store.ts:3377-3487` — `deleteCustomer()` elimina incondicionalmente todos los `loans`, `installments`, `payments`, `renewals` y `cashMovements` del cliente, aunque tenga créditos `PAID`/`RENEWED`/`MIGRACION` o pagos `COMPLETED` en jornadas cerradas.
- `supabase/migrations/20261128000000_customer_deletion_tombstones.sql:77-262` — RPC `public.delete_customer_completely()` ejecuta `DELETE` en cascada de todo el historial financiero del cliente sin verificar si tiene historial cerrado/pagado; además `public.cash_movements` carece de trigger `BEFORE INSERT` anti-resurrección (causando la resurrección del huérfano `cm-1795628103974`).
- `mobile/src/presentation/components/ConfirmDeleteCustomerModal.tsx:106-108` — El aviso afirma que el crédito "se archivará como cancelado", ocultando que el borrado destruye pagos históricos.
- `mobile/src/presentation/components/CustomerOptionsModal.tsx:404-448` y `mobile/App.tsx:773-811` — No existe una acción segura **Anular Crédito (sin abonos)** en Mobile (a diferencia de `CancelLoanUseCase` en Desktop), obligando al administrador a eliminar clientes enteros para corregir modalidad/monto de un crédito nuevo.
- `mobile/App.tsx:981-983` y `mobile/src/presentation/components/NewLoanModal.tsx` — No filtran clientes con `status === 'INACTIVE'` fuera de las listas operativas activas (ruta, directorio y selector de préstamo nuevo).
- `mobile/src/infrastructure/storage/local-store.ts:3594` — `loanNumber = #00${101 + this.loans.length}` reutiliza números de crédito tras borrados (generando dos `#00151`).
- `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java:3071-3083` — `mapCashCategoryToDesktop` debe mapear explícitamente `LOAN_CANCELLATION` → `ANULACION_CREDITO` para paridad total con `CancelLoanUseCase` y `SettlementUseCase`.

## Root Cause Hypothesis

**Confianza: alta (100% verificado contra ledger inmutable y código fuente).**
El flujo de eliminación de clientes en Mobile y Supabase realizaba un borrado físico destructivo (`HARD DELETE`) sobre todo el historial de préstamos y pagos del cliente, violando el principio contable de inmutabilidad de cierres históricos (mientras Desktop ya aplicaba baja lógica `INACTIVO` + anulación exclusiva de créditos activos sin abonos). Al no existir además un botón de "Anular Crédito Reciente" en Mobile, corregir un crédito equivocado en un cliente recurrente disparaba el borrado de todo su historial ya cobrado y restaba esos fondos de `Base en oficina`.

## Proposed Remediation

**Preferred**:
1. **Proteger el historial financiero en `deleteCustomer()` (Mobile) y `delete_customer_completely()` (Supabase SQL)**:
   - Determinar si el cliente tiene historial financiero consolidado: cualquier crédito `PAID`/`RENEWED`, cualquier crédito `MIGRACION` con cobros previos, o cualquier pago `COMPLETED` (o renovación asociada).
   - **Si tiene historial consolidado**: NUNCA borrar físicamente al cliente ni sus créditos/pagos históricos. Validar que ningún crédito `ACTIVE` tenga abonos `COMPLETED` (si tiene, bloquear indicando reversar el abono primero); anular limpiamente (`status = 'CANCELLED'` + movimiento compensatorio `INCOME / LOAN_CANCELLATION` por `netDisbursed`) únicamente los créditos activos sin abonos; y archivar el cliente como `status = 'INACTIVE'` (ocultándolo de Ruta, Directorio y selector de Nuevo Crédito sin tocar jamás sus créditos pagados ni su aporte a `Base en oficina`).
   - **Si NO tiene historial consolidado** (cliente recién creado por error con 0 abonos): permitir el borrado físico completo + lápidas (`deleted_entities`), restaurando `Base en oficina` al peso exacto.
2. **Añadir acción segura "Anular Crédito" (Admin, solo créditos `ACTIVE` sin abonos y fuera de jornada cerrada) en Mobile**:
   - Nuevo método `localStore.cancelLoan(loanId, reason, callerRole)` que valida rol Admin, estado `ACTIVE`, cero abonos completados (y cero cuotas pagadas en papel si es migración), marca el crédito `CANCELLED`, emite movimiento `INCOME / LOAN_CANCELLATION` por el desembolso neto (paridad exacta Mobile ↔ Desktop), registra auditoría inmutable y sincroniza inmediatamente con la nube.
   - Exponer el botón en `CustomerOptionsModal` (tanto desde `Ruta` como desde `Clientes`) con modal de confirmación claro, para que corregir `Diario → Semanal` jamás requiera borrar al cliente.
3. **Endurecimiento en Supabase (`supabase/migrations/20261220000000_protect_customer_history_and_cash_tombstones.sql`)**:
   - Actualizar `public.delete_customer_completely()` con la misma regla de preservación de historial (`ARCHIVED_HISTORY_PRESERVED` vs `HARD_DELETED`).
   - Añadir trigger `BEFORE INSERT` anti-resurrección sobre `public.cash_movements` (`trg_prevent_deleted_cash_movement_resurrection`) para impedir que movimientos de clientes/créditos borrados resuciten desde dispositivos viejos.
   - En `DesktopCloudSyncService.mapCashCategoryToDesktop`, mapear `LOAN_CANCELLATION` → `ANULACION_CREDITO`.
4. **Numeración monotónica de créditos**: calcular `loanNumber` como `max(número existente) + 1` en `local-store.ts` para evitar duplicados `#00151`.
5. **Restitución contable auditada en `Inversiones FBV` (`off-fbv-001`)**:
   - Registrar movimiento idempotente y auditable `csm-recup-isabella-2026-12-19` (`INCOME / CAPITAL_INJECTION`, `+$380.000`, `local_created_at = '2026-11-29 23:59:59'`) + evento en `public.financial_events`, y purgar el huérfano resucitado `cm-1795628103974` (`#00130`), restaurando `Base en oficina` de `-$615.000` → `-$235.000` y `Patrimonio operativo` de `$6.672.000` → `$7.052.000` con paridad exacta Mobile ↔ Desktop y sin tocar `Inversiones el plancha`.

**Files likely to change**:
- `mobile/src/infrastructure/storage/local-store.ts`
- `mobile/src/infrastructure/sync/supabase-client.ts`
- `mobile/src/infrastructure/sync/cloud-sync.ts`
- `mobile/src/presentation/components/CustomerOptionsModal.tsx`
- `mobile/src/presentation/components/ConfirmDeleteCustomerModal.tsx`
- `mobile/src/presentation/components/NewLoanModal.tsx`
- `mobile/src/presentation/views/collector/TodayCollectionsView.tsx`
- `mobile/App.tsx`
- `mobile/src/infrastructure/storage/__tests__/customer-delete-history-protection.test.ts`
- `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java`
- `desktop/src/test/java/com/cartera/collections/application/TodayCollectionsServiceTest.java` (o test unitario dedicado de paridad `LOAN_CANCELLATION`)
- `supabase/migrations/20261220000000_protect_customer_history_and_cash_tombstones.sql`

**Tests to add or update**:
- Reproducción exacta del escenario Isabella Bermúdez en Mobile: cliente con `#00108` migrado (`+$360k`) + `#00128` pagado (`+$20k`) + nuevo `#00153` (`$400k`):
  - `cancelLoan()` anula solo `#00153` y devuelve `Base en oficina`, `Cartera en calle` y `Patrimonio operativo` al peso exacto previo (`+$143.000`).
  - `deleteCustomer()` sobre un cliente con historial pagado archiva el cliente (`INACTIVE`), anula el crédito activo sin abonos y preserva intactos los `+$380.000` históricos en `Base en oficina`.
  - `deleteCustomer()` sobre un cliente nuevo sin historial pagado sí elimina el cliente y devuelve el 100% del desembolso a `Base en oficina`.
  - `cancelLoan()` rechaza anular un crédito con pagos completados o en jornada cerrada.
  - Numeración de créditos monotónica (sin duplicar `#00151`).
- Paridad Desktop: `DesktopCloudSyncService.mapCashCategoryToDesktop("LOAN_CANCELLATION", ...)` mapea a `ANULACION_CREDITO`, y `TodayCollectionsService` con crédito `ANULADO` + movimiento `ANULACION_CREDITO` netea a `$0` (tanto con papelería `$0` como con papelería `> $0`).

## Risks & Considerations

- **Multi-dispositivo / Offline-first**: un cliente archivado (`status = 'INACTIVE'`) debe propagarse vía `customers` upsert y NO entrar en `pendingDeletedCustomerIds` / `deleted_entities`, para que sus créditos históricos sigan sincronizando intactos; en `mergeCloudPortfolio`, proteger que `INACTIVE` no vuelva a `ACTIVE` accidentalmente con cachés viejas (comparando `updatedAt`).
- **Aislamiento multi-tenant**: la migración SQL y la restitución de `Inversiones FBV` están estrictamente filtradas por `office_id = 'off-fbv-001'` y jamás tocan otros clientes (`Inversiones el plancha`).
- **Despliegue**: los cambios en Mobile requieren actualización OTA (Web + Android `preview` y `production`) y la migración SQL debe aplicarse en Supabase `fmcotpmydstyrwcmqazb`.

## Open Questions

- Ninguna ambigüedad técnica pendiente; la reconstrucción forense cuadra al peso exacto (`$0` de diferencia frente a los 21 cierres históricos).
