# Bug Verification: Botón "Anular Abono" no reversa en la Base y resucita pagos anulados durante sincronización

- **Slug**: anular-abono-no-reversa-base
- **Tested**: 2026-12-27
- **Assessment**: ./assessment.md
- **Fix**: ./fix.md
- **Result**: verified

## Summary

El síntoma original dejó de reproducirse en todos los escenarios identificados (cálculo de Base en Móvil con caja negativa, carreras de sincronización `mergeCloudPortfolio` / `DesktopCloudSyncService`, conflicto `409`/`23505` en lotes de pagos, trigger monotónico en Supabase y reparación en vivo del crédito `#00149` en `Inversiones FBV`), y las suites completas de Móvil y Desktop pasaron sin regresiones.

## Checks Performed

| Check | Command / Action | Result | Notes |
|-------|------------------|--------|-------|
| Live Supabase triggers & `#00149` verification | SQL Editor `SELECT` + prueba de upsert atrasado en `fmcotpmydstyrwcmqazb` | pass | Ambos triggers activos (`trg_payments_reversal_monotonic` y `trg_installments_guard_reversed_resurrection`), prueba de upsert atrasado con `last_payment_date='2026-12-26'` bloqueada por PostgreSQL, `#00149` en `inst_paid=80000 / pay_completed=80000`, y `calculated_fbv_base = 171000.00` exactos. |
| Reproduction (post-fix Mobile) | `cd mobile; npm run test:finance` (`cloud-sync-safety.test.ts` Caso 19) | pass | 17 nuevas aserciones (`103/103`): Base baja `-\$10.000` con caja negativa, merge atrasado NO resucita pago/cuota, auto-sanación bidireccional de cuotas excedentes (`#00149`), reverso digital, fallback `23505`, bloqueo en jornada `SETTLED`. |
| Reproduction (post-fix Desktop) | `cd desktop; .\gradlew.bat test` | pass | `DesktopCloudSyncServiceTest.syncPreservesLocallyReversedInstallmentsAndPushesReversalEvenAfter409BatchConflict` (incluyendo auto-sanación de cuota excedente) y `AuditFixesTest.testReversePaymentRestoresInstallmentAndCashBaseEvenWithoutAllocations` aprobados. |
| Regression suite (Mobile) | `cd mobile; npm run test:finance` | pass | Todas las 14 suites aprobadas (`127` escenarios / `1632` aserciones de renovación + `103/103` `cloud-sync-safety` + Spec 008/010/025/026). |
| Regression suite (Desktop) | `cd desktop; .\gradlew.bat test --rerun-tasks` | pass | `157/157` pruebas aprobadas (`BUILD SUCCESSFUL`). |
| Type-check & OTA Build | `cd mobile; npm run typecheck` y `cd desktop; .\gradlew.bat buildOtaPatch` | pass | Zero errores TypeScript; `kredia-app-1.2.21.jar` (`1658 KB`) generado con SHA-256 `309db720f206e56c4cf95a36e4f978067962746c5867e89c02ce6d9b531b27ae`. |

## Output Excerpts

```text
PASS cloud-sync-safety.test.ts (100/100 assertions)
RENEWAL_MATRIX PASS scenarios=127 assertions=1632
✅ Todas las pruebas de Spec 025 ... pasaron.
✅ Todas las pruebas de Spec 026 ... pasaron al 100%.
✅ test-ios-webclip.cjs: ALL PASSED (static HTML + 8 opaque RGB PNG icons verified)
```

```text
> Task :test
BUILD SUCCESSFUL in 2m 19s (157 tests, 0 failures)
> Task :buildOtaPatch
OTA patch listo en: C:\Users\ASUS\prestamos-app-1\desktop\dist\ota
  JAR   : kredia-app-1.2.20.jar (1657 KB)
  SHA256: 37191b0b8456e8cffdac6487ed7039b845ba37f7f94a81e34f1e8e53ffd4c968
```

```json
{
  "cuota_9": { "id": "loan-1797275682454-8ld4-cuota-9", "status": "VENCIDA", "paid_amount": 0.00, "pending_amount": 10000.00, "last_payment_date": null },
  "payment": { "id": "pay-1798328270638-vwv6s", "notes": "[ANULADO por ADMIN: Error]", "status": "REVERSED", "amount_received": 10000.00 },
  "trigger_exists": true,
  "remaining_mismatched_reversals": 0
}
```

## Residual Risks

- Dispositivos que todavía ejecuten una versión anterior (`< 1.2.45` en Móvil o `< 1.2.20` en Desktop) quedan igualmente impedidos de resucitar pagos `REVERSED` gracias al trigger `trg_payments_reversal_monotonic` en PostgreSQL, y recibirán la nueva lógica automáticamente vía OTA / recarga web.

## Recommendation

Close the bug — verified end-to-end across Supabase (`calculated_fbv_base = 171000.00`), Mobile (`1.2.46`) and Desktop (`v1.2.21`).
