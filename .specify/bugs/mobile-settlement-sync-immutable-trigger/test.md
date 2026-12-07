# Bug Verification: Mobile Settlements & Cash Movements Blocked by Immutable Settlement Trigger

- **Slug**: `mobile-settlement-sync-immutable-trigger`
- **Tested**: `2026-12-07`
- **Assessment**: `./assessment.md`
- **Fix**: `./fix.md`
- **Result**: `verified`

## Verification Matrix

| Check | Command / Target | Outcome | Evidence |
|---|---|---|---|
| Live Supabase Migration | SQL Editor on project `fmcotpmydstyrwcmqazb` (`20261207000000_idempotent_immutable_settlement_upsert.sql`) | **PASS** | DDL succeeded (`HTTP 201`); verification query returned `trigger_updated = true`, `fbv_settlements_count = 9`, `fbv_latest_settlement_date = 2026-11-30`. |
| Mobile TypeScript Check | `Set-Location mobile; npm run typecheck` | **PASS** | Exit code `0`, 0 TypeScript errors. |
| Mobile Finance & Sync Regression Suite | `Set-Location mobile; npm run test:finance` | **PASS** | Exit code `0`; `PASS cloud-sync-safety.test.ts (86/86 assertions)` including Tests #15–#18 verifying `ignoreDuplicates: true`, `42501` recovery, `COBRADOR` RLS bypass, stale `isSyncing` (>30s) auto-recovery, and `offices` UPDATE-only RLS; all other suites 100% PASS. |
| Desktop Full Build & Test Suite | `Set-Location desktop; .\gradlew.bat compileJava test --console=plain --no-daemon` | **PASS** | `BUILD SUCCESSFUL`; `31 / 31` suites, `145 / 145` tests passed (`0` failures, `0` errors), including `remoteSettledHydrationClosesExistingOpenSessionAndAdvancesOperatingDateToZero`. |

## Live Production Next Step for User

Because the Supabase trigger update is already live (`trigger_updated = true`), opening the mobile app (even on the currently cached web version) and triggering a sync immediately unblocks all queued December settlements and `cash_movements` to Supabase, after which clicking `↻ Actualizar` (or waiting ~4s) in Desktop reflects the closed Saturday settlement and resets the open operating day to `$0`.
