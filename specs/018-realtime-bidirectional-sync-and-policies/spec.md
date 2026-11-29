# Feature Specification: Real-Time Bidirectional Sync & Live Policy Enforcement (Desktop <-> Mobile)

**Feature Branch**: `018-realtime-bidirectional-sync-and-policies`  
**Created**: 2026-11-28  
**Status**: Approved by User (`procede`)  
**Scope**: Supabase (PostgreSQL), Mobile/Web (`mobile/`), Desktop JavaFX (`desktop/`).

---

## Problem Statement
1. **Incomplete Bidirectional Policy Sync**: Mobile `upsertOffice()` and `mergeCloudPortfolio()` omitted route permissions (`allowRouteNewLoans`, `allowCollectorExpenses`, `allowRouteReorder`, `allowPartialPayments`, `maxNewLoanLimit`), financial defaults (`defaultInterestRate`, `defaultInstallmentsCount`, `graceDays`), and company profile fields (`companyName`, `taxId`, `city`, `address`, `supportPhone`, `receiptFooterMessage`).
2. **Stale Overwrites by Collectors / Idle Phones**: Mobile blindly called `upsertOffice()` before pulling on every sync, allowing an idle phone or collector device to overwrite policy changes just saved by the Admin on Desktop.
3. **Unenforced Permissions on Mobile**: `allowRouteNewLoans`, `maxNewLoanLimit`, and `allowRouteReorder` were not enforced on collector actions in Mobile UI/store.
4. **High Sync Latency**: Desktop waited 15s after edits instead of pushing immediately, and Mobile waited 45s to detect changes from Desktop.

---

## Functional Requirements
- **FR-1 (Lightweight Real-Time Sync Cursor)**: `public.offices.sync_version` auto-increments via statement-level PostgreSQL triggers on any operational or settings change; `public.get_office_sync_version()` returns the ~40-byte version cursor. Both Mobile (when foregrounded) and Desktop poll the cursor every ~4 seconds and immediately pull only when `sync_version` advances (zero ping-pong, zero bandwidth waste when idle).
- **FR-2 (Immediate Write-Through in Both Directions)**: Desktop triggers debounced (~400 ms) `requestImmediateSync()` on every mutation (settings/permissions, routes, users, customers, loans, payments, renewals, cash, settlements) matching Mobile's 800 ms real-time push.
- **FR-3 (Full Bidirectional Settings/Policies with LWW & Role Protection)**: Sync all office policies and company details (`allowRouteNewLoans`, `allowCollectorExpenses`, `allowRouteReorder`, `allowPartialPayments`, `maxNewLoanLimit`, `defaultInterestRate`, `defaultInstallmentsCount`, `defaultFrequency`, `paperworkFeeEnabled`, `paperworkRate`, `excludeSundays`, `graceDays`, `receiptFooterMessage`, `companyName`, `taxId`, `city`, `address`, `supportPhone`) using `settingsUpdatedAt` ISO timestamps + `settingsLocalDirty` flags. Collector devices NEVER overwrite `offices.settings` policies.
- **FR-4 (Live Policy Enforcement on Mobile)**: Immediately reflect and enforce `allowRouteNewLoans`, `maxNewLoanLimit`, `allowCollectorExpenses`, `allowRouteReorder`, and `allowPartialPayments` for `COBRADOR` role across `App.tsx`, `TodayCollectionsView.tsx`, `NewLoanModal.tsx`, `PaymentModal.tsx`, and `local-store.ts`.

---

## Safety Invariants
- Zero data loss or session disruption for active offices (`off-fbv-001`, `off-c995615df9`).
- Pull-only fast path when triggered by remote `sync_version` advance and no local mutations are pending -> mathematically impossible to cause sync ping-pong loops.
- Pure JavaFX 21 + `BigDecimal` maintained in Desktop.
