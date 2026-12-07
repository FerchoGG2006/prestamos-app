# Tasks: Hoja de Ruta Imprimible en PDF (2 Columnas)

**Input**: Design documents from `/specs/024-printable-route-sheet-pdf/`  
**Prerequisites**: [spec.md](file:///c:/Users/ASUS/prestamos-app-1/specs/024-printable-route-sheet-pdf/spec.md), [plan.md](file:///c:/Users/ASUS/prestamos-app-1/specs/024-printable-route-sheet-pdf/plan.md), [route-sheet-pdf-contract.md](file:///c:/Users/ASUS/prestamos-app-1/specs/024-printable-route-sheet-pdf/contracts/route-sheet-pdf-contract.md)

## Phase 1: Desktop PDF Engine & Direct Reordering (US1 & US3)

- [x] **T001** [US1] Create pure-Java multi-page 2-column PDF generator in `desktop/src/main/java/com/cartera/ui/util/RouteSheetPdfGenerator.java` (54 stops/page, `300 x 360` format via `BigDecimal`, multi-route page breaks, Kredia logo, zero external dependencies).
- [x] **T002** [US3] Add `CollectionItem.withOrderIndex(int)` and `reorderCustomerIdsToPosition(List<String>, String, int)` helper in `desktop/src/main/java/com/cartera/collections/application/TodayCollectionsService.java`.
- [x] **T003** [US1][US3] Wire **`Imprimir Hoja de Ruta`** button (top bar) and **`Mover a #`** button (next to `Subir`/`Bajar`) in `desktop/src/main/java/com/cartera/ui/views/TodayCollectionsView.java`, ensuring `persistCurrentRouteOrder()` refreshes in-memory `orderIndex` immediately and PDF builds strictly in live `orderIndex` order grouped by route.

## Phase 2: Mobile Admin-Only PDF Engine & Direct Reordering (US2 & US3)

- [x] **T004** [US2][US3] Create pure-TypeScript multi-page 2-column PDF generator and pure helpers (`formatLoanPairThousands`, `canRolePrintRouteSheet`, `moveItemToPosition`, `generateRouteSheetPdfBytes`, `openOrShareRouteSheetPdf`) in `mobile/src/core/utils/route-sheet-pdf.ts`.
- [x] **T005** [US2] Pass `currentUserRole` to `TodayCollectionsView` in `mobile/App.tsx`.
- [x] **T006** [US2][US3] Add Admin-only **`PDF`** print button to the **`Ruta`** section header (`routeHeaderActionsRow`) and tappable `#N` direct-position jump modal inside **`Ordenar`** mode in `mobile/src/presentation/views/collector/TodayCollectionsView.tsx`.

## Phase 3: Automated Verification & Spec Convergence

- [x] **T007** [US1][US3] Add comprehensive JUnit 5 tests in `desktop/src/test/java/com/cartera/ui/RouteSheetPdfGeneratorTest.java` covering `300 x 360` formatting, 2-column 54/page pagination, forbidden sections absence, multi-route grouping, and moving last customer to position `5`.
- [x] **T008** [US2][US3] Add TypeScript unit tests in `mobile/src/core/utils/__tests__/route-sheet-pdf.test.ts` covering role gating (`ADMIN`/`SUPER_ADMIN` allowed; `COBRADOR`/`SUPERVISOR`/collector preview blocked), `300 x 360` parity, moving last customer to position `5`, and valid multi-page PDF output; wired into `mobile/scripts/test-finance.cjs`.
- [x] **T009** Run full verification: Desktop `.\gradlew.bat compileJava test --console=plain --no-daemon` (`150/150 PASS`) and Mobile `npm run typecheck` (`0 errors`) + `npm run test:finance` (`100% PASS`, `33/33` in `route-sheet-pdf.test.ts`).
- [x] **T010** Record final convergence audit in `specs/024-printable-route-sheet-pdf/convergence.md` and mark all tasks complete.
