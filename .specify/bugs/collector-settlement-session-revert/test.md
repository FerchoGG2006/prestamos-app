# Bug Verification: Collector Settlement Session Revert & Duplicate Closes (`collector-settlement-session-revert`)

- **Slug**: `collector-settlement-session-revert`
- **Tested**: 2026-11-29
- **Assessment**: `./assessment.md`
- **Fix**: `./fix.md`
- **Result**: `verified`

## Verification Matrix

| Check | Command / Source | Outcome | Key Evidence |
|-------|------------------|---------|--------------|
| Mobile TypeScript strict check | `cd mobile && npm run typecheck` | PASS (exit 0) | 0 type errors across `App.tsx`, `local-store.ts`, `CollectorCuadreModal.tsx`, `SettlementModal.tsx`, `supabase-client.ts`, and test suites. |
| Mobile financial & sync regression suite | `cd mobile && npm run test:finance` | PASS (exit 0) | `RENEWAL_MATRIX PASS scenarios=127 assertions=1632`; `Test Spec 008 + Spec 010 + Regresión Cierre Inmutable/Recarga superado al 100%` (verifies cold-start reload race, duplicate close rejection, Opción A `KEEP_IN_ROUTE`, cloud deduplication/reconciliation, and multi-route isolation); `PASS cloud-sync-safety.test.ts (68/68 assertions)`; `migration-and-renewal-fixed.test.ts`; `official-receipts.test.ts` (6/6); `vendor-support.test.ts`. |
| Production PostgreSQL migration & deduplication | Supabase `fmcotpmydstyrwcmqazb` (`20261129000000_unique_daily_settlement_per_route_date.sql`) | PASS (HTTP 201) | `duplicate_groups: []`, `total_settlements: 11` (removed 4 duplicates for `off-c995615df9` `2026-11-29` + 1 duplicate for `off-fbv-001` `2026-11-24`), `plancha_nov29` has exactly 1 canonical row (`set-1796005314845`), `unique_index_exists: true` (`uq_daily_settlements_office_route_date`), `trigger_exists: true` (`trg_prevent_duplicate_daily_settlement`). |
| Mobile Web production deployment | `npx expo export --platform web && npx eas-cli deploy --prod` + live fetch `https://cartera-movil.expo.app` | PASS (exit 0) | Live bundle verified: `/_expo/static/js/web/index-c7b08dae4fe5b1b2541a190a0c580a09.js` (`web 1.2.37 (2026-11-29)`). |
| Android OTA production patch | `npx eas-cli update --branch preview --environment preview --platform android` | PASS (exit 0) | Runtime `1.2.2`, Update group `f3b7cb35-b5ae-488a-888c-ff295d23d9df`, Android update ID `01a22ace-5ca2-7f53-851e-c4ce6b20e4e2`. |

## Conclusion

All root causes identified in `./assessment.md` are resolved and verified across Mobile Web, Android OTA, automated unit/regression tests, and live PostgreSQL constraints.
