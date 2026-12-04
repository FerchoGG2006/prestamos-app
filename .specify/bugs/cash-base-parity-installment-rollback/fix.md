# Bug Fix: Paridad exacta Base en Caja / Cartera / Patrimonio ante sincronización atrasada (v1.2.13 + Web)

- **Slug**: `cash-base-parity-installment-rollback`
- **Fixed**: 2026-12-01
- **Assessment**: ./assessment.md
- **Status**: applied

## Summary

Se reemplazó la bandera permanente `loansWithRemoteReversal` por detección de reversos nuevos (`newlyReversedLoanIds`) y se implementó reconciliación determinista FIFO de cuotas contra pagos completados (`reconcileInstallmentsWithCompletedPayments`) en **Escritorio (`v1.2.13`)** y **Móvil/Web (`https://cartera-movil.expo.app`)**. Además se repararon en Supabase las 3 cuotas retrocedidas del crédito `#00116` (Roiner Diaz) para restablecer paridad exacta al peso (`Base \$107,000`, `Cartera \$6,923,000`, `Patrimonio \$7,030,000`).

## Changes

| File | Change | Notes |
|------|--------|-------|
| `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java` | modified | Reemplaza `loansWithRemoteReversal` permanente por `newlyReversedLoanIds` (solo pagos que pasan a `ANULADO` en esa sincronización) y añade `reconcileInstallmentsWithCompletedPayments(...)` al final de `hydrateOfficeFromCloud(...)`. |
| `desktop/src/main/java/com/cartera/infrastructure/version/AppVersion.java` | modified | Actualizada versión a `1.2.13` (`2026-12-01`). |
| `desktop/src/test/java/com/cartera/sync/application/DesktopCloudSyncServiceTest.java` | added test | Regresión `syncReconcilesRolledBackInstallmentsAgainstCompletedPaymentsDespiteHistoricalReversal` reproduciendo exactamente el caso `#00116` (`\$42k` cuotas vs `\$64k` pagos + reverso antiguo) y verificando push reparador a Supabase. |
| `mobile/src/infrastructure/storage/local-store.ts` | modified | Reemplaza `loansWithRemoteReversal` por `newlyReversedLoanIds` en `mergeCloudPortfolio` y añade `reconcileInstallmentsWithCompletedPayments()` ejecutado en `init()`, `applyLinkedOfficeBundle()` y `mergeCloudPortfolio()`. |
| `mobile/src/infrastructure/sync/__tests__/cloud-sync-safety.test.ts` | added test | Caso 14 (73/73 aserciones): valida reconciliación FIFO de cuotas retrocedidas a `\$64,000` / saldo `\$296,000` y paridad exacta `Base + Cartera = Administrativo`. |
| Supabase `public.installments` (`off-fbv-001`, `#00116`) | reconciled | Cuotas `#4` (`\$12,000 PAGADA`), `#5` (`\$12,000 PAGADA`) y `#6` (`\$4,000 PARCIAL / \$8,000 pend.`) reconciliadas contra los 6 pagos reales completados (`\$64,000`) sin tocar `daily_settlements`. |

## Diff Highlights

```java
// DesktopCloudSyncService.java — Solo permitir bajar paidAmount cuando un pago pasa a ANULADO en esta sync
if (newlyReversedLoanIds.contains(lid) || remotePaid.compareTo(localPaid) >= 0) {
    inst.setAmount(remoteAmt);
    inst.setPaidAmount(remotePaid);
    inst.setStatus(remoteInstStatus);
}
...
// Invariante canónica tras hidratar pagos y cuotas
reconcileInstallmentsWithCompletedPayments(validLoanIds, renewedPreviousLoanIds);
```

## Tests Added or Updated

- `DesktopCloudSyncServiceTest::syncReconcilesRolledBackInstallmentsAgainstCompletedPaymentsDespiteHistoricalReversal` — Confirma reconciliación FIFO de `\$42,000` → `\$64,000`, saldo `\$296,000` y detección de divergencia para push a Supabase.
- `mobile/src/infrastructure/sync/__tests__/cloud-sync-safety.test.ts` (Caso 14) — Confirma protección contra cuotas viejas en `applyLinkedOfficeBundle` y `mergeCloudPortfolio`, restaurando `Base = \$64,000`, `Cartera = \$296,000`, `Administrativo = \$360,000`.

## Local Verification

- `cd desktop && .\gradlew.bat test buildOtaPatch` → PASS (`kredia-app-1.2.13.jar` 1496 KB, SHA-256 `244c1b6a8c50e392c8cc26e02fac1911b634c44f46e1df0d38265ab80ebd1218`), instalado localmente en `~/.sistema-cartera/updates/`.
- `cd mobile && npm run typecheck && npm run test:finance && npx expo export -p web && npx eas-cli deploy --prod --non-interactive` → PASS (`73/73` en `cloud-sync-safety.test.ts`, promovido a `https://cartera-movil.expo.app`).
- Verificación en vivo sobre los 37 créditos de `off-fbv-001` en Supabase tras reconciliar `#00116`: `CARTERA EN CALLE = 6,923,000`, `BASE EN CAJA = 107,000` (Desktop == Mobile), `PATRIMONIO RUTA = 7,030,000` (Desktop == Mobile).

## Deviations from Assessment

Ninguna.

## Follow-ups

- El usuario reinicia Kredia Desktop (`v1.2.13`) y recarga la app en su iPhone (`https://cartera-movil.expo.app`) para ver idénticos `\$107,000` / `\$6,923,000` / `\$7,030,000`.
- Confirmar con el usuario si los pagos de Roiner Diaz del 25 Nov (`\$10,000`) y 28 Nov (`\$12,000`) fueron ambos recibidos en efectivo (en cuyo caso la base real en caja es `\$107,000`); si alguno se registró por error, anularlo desde la app mantiene la paridad exacta al bajar ambos lados juntos.
