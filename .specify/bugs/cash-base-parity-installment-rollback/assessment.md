# Bug Assessment: Descuadre de $22.000 entre Base en Caja / Patrimonio de Escritorio vs Teléfono (retroceso de cuotas por bandera permanente `loansWithRemoteReversal`)

- **Slug**: `cash-base-parity-installment-rollback`
- **Created**: 2026-12-01
- **Source**: Reporte directo del usuario con captura de Kredia Desktop v1.2.12 (`Inversiones FBV`): Escritorio muestra Base en Caja `COP 107,000` y Patrimonio `COP 7,052,000`, mientras el teléfono muestra Base `COP 85,000` y Administrativo `COP 7,030,000` (diferencia exacta de `COP 22,000`).
- **Verdict**: valid
- **Severity**: critical

## Report (verbatim)

> "¿Por qué el sistema muestra esa base si en el teléfono es totalmente diferente? En el teléfono tengo una base de 85.000 pesos, ¿por qué hay una diferencia de 20.000? La cartera en calle está bien, y el administrativo, el patrimonio de la ruta también está mal. Entonces, ¿por qué? En el administrativo del teléfono tengo 7.030.000 y aquí en desktop 7.052.000, ¿por qué? No entiendo por qué. Así que, por favor, soluciónalo. Te lo agradezco. Gracias. Un montón de cosas raras y demás, ¿por qué? Es que no entiendo, carajo."

## Symptom

Para la oficina **Inversiones FBV (`off-fbv-001`)**, el 1 de diciembre de 2026:
- **Escritorio (`v1.2.12`)**: Base en Caja `\$107,000`, Cartera en Calle `\$6,945,000`, Patrimonio de Ruta `\$7,052,000`.
- **Teléfono (Web/Móvil)**: Base en Caja `\$85,000`, Cartera en Calle `\$6,945,000`, Administrativo `\$7,030,000`.
- Diferencia exacta: **`\$22,000`** en Base en Caja y en Patrimonio de Ruta.

## Reproduction

1. Auditar todos los registros de `cash_movements` (130), `payments` (87), `loans` (37), `renewals` (5) e `installments` entre SQLite local y Supabase para `off-fbv-001`:
   - Los 130 `cash_movements` y los 87 `payments` coinciden al 100% entre Escritorio y Supabase.
   - Aportes (`\$260,000`), cobros migrados (`\$1,466,000`), desembolsos regulares (`-\$3,100,000`), renovaciones (`-\$1,085,000`) y retiros a oficina (`-\$955,000`) son idénticos al peso en ambos.
2. Comparar `SUM(payments WHERE status='COMPLETED')` contra `SUM(installments.paid_amount)` en los 37 créditos:
   - Existe exactamente **1 anomalía** en toda la oficina: el crédito **`#00116` (Roiner Diaz, `loan-1794631016299`, total pactado `\$360,000`)**.
   - Tiene **6 pagos COMPLETADOS en efectivo** en días distintos:
     - `2026-11-14`: `\$10,000` (`pay-1794696171810-1cl22`)
     - `2026-11-18`: `\$12,000` (`pay-1795045109793-5qa3s`)
     - `2026-11-21`: `\$10,000` (`pay-1795295745857-5kfh4`)
     - `2026-11-25`: `\$10,000` (`pay-1795649456252-kajyd`, aplicado en Escritorio a cuota #3 `\$4k` + cuota #4 `\$6k`)
     - `2026-11-28`: `\$12,000` (`pay-1795897590280-caggu`, aplicado en Escritorio a cuota #4 `\$6k` + cuota #5 `\$6k`)
     - `2026-11-29`: `\$10,000` (`pay-1796080841897-podap`, aplicado en Móvil con caché desactualizada sobre cuota #3 `\$4k` + cuota #4 `\$6k`)
   - Total pagos completados = **`\$64,000`**, pero `SUM(installments.paid_amount)` retrocedió a **`\$42,000`** (`pending = \$318,000` en vez de `\$296,000`), perdiendo exactamente **`\$22,000`** de amortización.
3. Inspeccionar la fusión de cuotas durante sincronización en `mobile/src/infrastructure/storage/local-store.ts:1594-1635` y `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java:857-860,1219-1223`:
   - Como el crédito `#00116` tuvo un pago anulado el **14 de noviembre** (`pay-1794696116520-07yvz`), `loansWithRemoteReversal` quedó `true` de forma **permanente** para ese crédito.
   - Al desactivarse el guard monotónico para siempre, cuando Móvil sincronizó el 29 Nov con cuotas viejas (`\$42,000`), sobrescribió las cuotas #4 y #5 en Supabase y luego Escritorio también sobrescribió sus cuotas locales (`\$54,000` → `\$42,000`).
4. Efecto contable resultante:
   - **Móvil** calcula `totalCollectedFromLoans` desde `totalAgreed - pendingAmount` (`\$42,000` en vez de `\$64,000`), subestimando la Base en Caja en `-\$22,000` (`\$85,000`) y sobreestimando la Cartera en Calle en `+\$22,000` (`\$6,945,000`), con Patrimonio `\$7,030,000`.
   - **Escritorio** calcula Base en Caja desde `cash_movements` reales (`\$107,000`) pero suma la Cartera inflada de cuotas (`\$6,945,000`), duplicando los `\$22,000` en el Patrimonio (`\$7,052,000`).

## Suspected Code Paths

- `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java:857-860,1218-1228` — Bandera permanente `loansWithRemoteReversal` y ausencia de reconciliación determinista de cuotas contra pagos `APLICADO`/`REGISTRADO` tras fusionar desde la nube.
- `mobile/src/infrastructure/storage/local-store.ts:1594-1635` — Misma bandera permanente `loansWithRemoteReversal` y ausencia de reconciliación determinista de cuotas contra pagos `COMPLETED` tras `mergeCloudSnapshot` y carga inicial.

## Root Cause Hypothesis

**Confianza: 100% (verificada al peso en datos reales de producción).**
1. La guarda monotónica de cuotas en ambos clientes (`DesktopCloudSyncService` y `local-store.ts`) usaba `loansWithRemoteReversal` (cualquier reverso histórico del crédito) en lugar de detectar solo **nuevos reversos** recibidos en esa sincronización.
2. Ninguno de los dos motores validaba la invariante fundamental `SUM(installments.paid_amount) >= SUM(completed_payments)` al hidratar/fusionar datos desde Supabase o al cargar desde caché local.

## Proposed Remediation

**Preferred**:
1. **Desktop (`DesktopCloudSyncService.java`)**:
   - Reemplazar la desactivación permanente `loansWithRemoteReversal` por `newlyReversedLoanIds` (solo créditos donde un pago pasa a `ANULADO` en esta sincronización, o donde `remotePaidSum` es consistente con los pagos activos).
   - Añadir `reconcileInstallmentsWithCompletedPayments()` al final del bloque transaccional de `hydrateOfficeFromCloud(...)`: para todo crédito activo/en mora donde `SUM(inst.paidAmount) < SUM(pagos APLICADO/REGISTRADO)`, aplicar determinísticamente el déficit en orden FIFO por `installmentNumber ASC`, actualizando `paidAmount` y `status` (`PAGADA`/`PARCIAL`) — y si todas las cuotas llegan a 0 pendiente, marcar el crédito `PAGADO`.
   - Al corregir cuotas en memoria local, `hasLocalDivergenceToPush(pullCtx)` subirá automáticamente las cuotas saneadas a Supabase.
2. **Mobile (`mobile/src/infrastructure/storage/local-store.ts`)**:
   - Aplicar exactamente la misma regla: reemplazar la bandera permanente `loansWithRemoteReversal` por `newlyReversedLoanIds` (solo pagos que realmente cambiaron de estado no-`REVERSED` a `REVERSED` durante el merge).
   - Añadir `reconcileInstallmentsWithCompletedPayments()` llamado tanto al final de `mergeCloudSnapshot(...)` como al hidratar desde almacenamiento local (`loadFromStorage`), garantizando que Móvil y Escritorio converjan al mismo peso exacto incluso antes de la siguiente sincronización.
3. **Reparación verificada en datos reales de `#00116` (Roiner Diaz)**:
   - Al ejecutar la reconciliación determinista sobre los 6 pagos reales (`\$64,000`), las cuotas #4, #5 y #6 de `#00116` quedan exactas (`#4 PAGADA \$12k`, `#5 PAGADA \$12k`, `#6 PARCIAL \$4k / pend \$8k`, saldo real `\$296,000`), logrando paridad 100% exacta en ambos lados:
     - **Base en Caja**: `\$107,000` (Escritorio == Teléfono)
     - **Cartera en Calle**: `\$6,923,000` (Escritorio == Teléfono)
     - **Patrimonio / Administrativo**: `\$7,030,000` (Escritorio == Teléfono)
4. **Tests de regresión**:
   - Test en Desktop (`DesktopCloudSyncServiceTest.java`) reproduciendo exactamente un crédito con reverso histórico antiguo + cobros posteriores sobrescritos por cuotas desactualizadas desde la nube → verifica reconciliación FIFO exacta y push correctivo.
   - Test en Mobile (`mobile/src/core/utils/__tests__/cloud-sync-safety.test.ts` o suite `test-finance.cjs`) reproduciendo el mismo escenario en `mergeCloudSnapshot` → verifica paridad exacta de `cashAvailableInHand`, `activeCapitalInStreet` y `totalAdministrativeCapital`.
5. **Despliegue inmediato**:
   - Re-exportar y desplegar Mobile/Web a `https://cartera-movil.expo.app`.
   - Compilar Kredia Desktop `v1.2.13` y dejarlo instalado en `~/.sistema-cartera/updates/`.

**Files likely to change**:
- `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java`
- `desktop/src/main/java/com/cartera/infrastructure/version/AppVersion.java`
- `desktop/src/test/java/com/cartera/sync/application/DesktopCloudSyncServiceTest.java`
- `mobile/src/infrastructure/storage/local-store.ts`
- `mobile/src/core/utils/__tests__/cloud-sync-safety.test.ts`

## Risks & Considerations

- **Créditos migrados de cartulina física (`MIGRACION`)**: tienen cuotas pagadas previas al uso de la app, por lo que `SUM(inst.paidAmount) > SUM(completed_payments)`. El reconciliador SOLO actúa cuando `SUM(inst.paidAmount) < SUM(completed_payments)`, por lo que nunca toca ni reduce cuotas migradas.
- **Reversos legítimos**: cuando un pago se anula, su estado pasa a `REVERSED`/`ANULADO`, reduciendo `SUM(completed_payments)` en ese monto exacto, por lo que la reconciliación nunca resucita un pago anulado.
- **Cierres diarios inmutables**: no se modifica ni edita ningún registro en `daily_settlements` (cumpliendo la regla constitucional de inmutabilidad de cierres).
