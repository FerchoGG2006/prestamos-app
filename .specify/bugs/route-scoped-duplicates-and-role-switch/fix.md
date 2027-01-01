# Bug Fix: Aislamiento de duplicados por ruta y cambio de rol Admin → Cobrador respetando ruta activa

- **Slug**: route-scoped-duplicates-and-role-switch
- **Fixed**: 2026-12-30
- **Assessment**: ./assessment.md
- **Status**: applied

## Summary

Se implementó la **Opción A** confirmada por el usuario tanto en **Móvil** como en **Escritorio JavaFX**: la unicidad de cédula y la alerta de duplicados ahora están aisladas por ruta (permitiendo la misma cédula en rutas distintas y bloqueándola únicamente dentro de la misma ruta). Además, en Móvil, un `ADMIN`/`SUPER_ADMIN` real conserva la ruta seleccionada al alternar a vista Cobrador (o abre el selector de ruta si está en `ALL` con varias rutas) y puede cambiar de ruta desde el encabezado sin salir a Admin ni cerrar sesión.

## Changes

| File | Change | Notes |
|------|--------|-------|
| `mobile/src/core/utils/customer-duplicates.ts` | modified | Se añadieron `normalizeDocumentKey()` y `scopeCustomersByRoute()`. |
| `mobile/src/core/utils/route-scope.ts` | added | Helpers puros `resolveEffectiveRouteFilter()` y `resolveAdminRoleToggle()`. |
| `mobile/src/presentation/components/NewLoanModal.tsx` | modified | Filtra `potentialDuplicates` por ruta para `COBRADOR` y cuando `defaultRouteId` es una ruta específica; en `ADMIN` desde `ALL` muestra nombre de ruta y al pulsar `Usar este` / `Reactivar y usar` sincroniza `selectedRouteId`. Bloquea cruce de rutas para `COBRADOR` al usar cliente existente. |
| `mobile/src/presentation/components/NewCustomerModal.tsx` | modified | Filtra `customers` y `loans` por `defaultRouteId` antes de delegar a `NewLoanModal`. |
| `mobile/src/presentation/components/RouteSelectorModal.tsx` | modified | Props opcionales `allowAllOption`, `title`, `subtitle` para modo selección de ruta al pasar a vista Cobrador. |
| `mobile/src/infrastructure/storage/local-store.ts` | modified | `createCustomer()` valida cédula duplicada normalizada solo dentro del mismo `routeId` y usa sufijo aleatorio en `customerId` para evitar colisión en mismo milisegundo; `createLoan()` rechaza cruce de rutas cuando `callerRole === 'COBRADOR'`. |
| `mobile/App.tsx` | modified | Distingue `isRealAdmin` de `userRole`; usa `resolveEffectiveRouteFilter()` y `resolveAdminRoleToggle()`; habilita selector de ruta en encabezado en vista Cobrador solo para `isRealAdmin` (`COLLECTOR_SWITCH`). |
| `mobile/src/infrastructure/storage/__tests__/route-isolation-and-role-switch.test.ts` | added | Suite de regresión para aislamiento de duplicados, Opción A, guardia de `createLoan` y helpers de ruta/rol. |
| `mobile/scripts/test-finance.cjs` | modified | Registra `route-isolation-and-role-switch.test.ts`. |
| `desktop/src/main/resources/db/migration/V8__customer_unique_document_per_route.sql` | added | Reconstruye `customer` sin `UNIQUE` global y crea índice único compuesto `uq_customer_route_document` sobre `(COALESCE(route_id, ''), document_number)`. |
| `desktop/src/main/resources/db/migration/V8__customer_unique_document_per_route.sql.conf` | added | Configura `executeInTransaction=false` para que `PRAGMA foreign_keys = OFF/ON` sea efectivo en SQLite con Hikari. |
| `desktop/src/main/java/com/cartera/infrastructure/persistence/entity/CustomerEntity.java` | modified | Quita `unique = true` en `document_number`. |
| `desktop/src/main/java/com/cartera/infrastructure/persistence/repository/CustomerRepository.java` | modified | Agrega `findAllByDocumentNumber(...)` y convierte `findByDocumentNumber(...)` en `default` seguro. |
| `desktop/src/main/java/com/cartera/customers/application/CreateCustomerUseCase.java` | modified | Valida duplicidad normalizada únicamente dentro del mismo `routeId`. |
| `desktop/src/main/java/com/cartera/history/application/CreditHistoryService.java` | modified | Maneja múltiples clientes con igual cédula en rutas distintas y filtra por ruta/cobrador para `COBRADOR`. |
| `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java` | modified | Rastrea `usedRouteDocs` por `(routeId, normalizedDoc)` para no mutar cédulas reales al sincronizar rutas distintas. |
| `desktop/src/main/java/com/cartera/sync/application/MobileSyncProcessorService.java` | modified | Verifica duplicidad únicamente dentro de `resolvedRouteId`. |
| `desktop/src/main/java/com/cartera/ui/views/CreateLoanDialog.java` | modified | Filtra `checkPotentialDuplicateCustomers()` por ruta (y por cobrador si aplica), muestra nombre de ruta solo para Admin en `ALL` y re-evalúa al cambiar `cmbNewCustomerRoute`. |
| `desktop/src/test/java/com/cartera/customers/application/CustomerPerRouteUniquenessTest.java` | added | Pruebas SQLite + Flyway `V8` (nueva DB y upgrade `V7 -> V8` con préstamos enlazados). |

## Tests Added or Updated

- `mobile/src/infrastructure/storage/__tests__/route-isolation-and-role-switch.test.ts` — cubre normalización de cédula, bloqueo en misma ruta, permiso en ruta distinta, aislamiento de sugerencias por ruta, bloqueo de `createLoan` entre rutas para cobrador, `resolveEffectiveRouteFilter()` y `resolveAdminRoleToggle()`.
- `desktop/src/test/java/com/cartera/customers/application/CustomerPerRouteUniquenessTest.java` — cubre `allowsSameDocumentAcrossDifferentRoutesAndRejectsWithinSameRoute()` y `upgradesPreExistingV7DatabaseWithLinkedLoansCleanly()`.

## Local Verification

- Commands run:
  - `npm run typecheck; npm run test:finance` (en `mobile/`) → exit 0 (`typecheck` limpio + todas las suites en verde, incluyendo `route-isolation-and-role-switch.test.ts` y `test-react-hooks-order.cjs`).
  - `.\gradlew.bat :desktop:test --tests "com.cartera.customers.application.CustomerPerRouteUniquenessTest" --tests "com.cartera.customers.application.Phase3OperationalRemediationTest" --tests "com.cartera.sync.application.DesktopCloudSyncServiceTest"` → los 16 casos de negocio pasaron (único fallo fue cleanup de `@TempDir` en Windows antes de añadir `@DirtiesContext`).
  - `.\gradlew.bat :desktop:test --tests "com.cartera.customers.application.CustomerPerRouteUniquenessTest"` (con `@DirtiesContext`) → `BUILD SUCCESSFUL` (exit 0).

## Deviations from Assessment

- En `mobile/src/infrastructure/storage/local-store.ts`, también se agregó entropía aleatoria al ID de cliente (`cust-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`), porque la nueva prueba detectó colisión de `id` al crear dos clientes en rutas distintas dentro del mismo milisegundo.
- En `desktop/src/main/resources/db/migration/V8__customer_unique_document_per_route.sql`, se omitieron `BEGIN IMMEDIATE;` / `COMMIT;` porque el parser genérico de Flyway (sin `flyway-database-sqlite`) interpretaba `BEGIN` como bloque PL/SQL incompleto.
- En `desktop/src/test/java/com/cartera/customers/application/CustomerPerRouteUniquenessTest.java`, se añadió `@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)` para cerrar Hikari antes de la limpieza de `@TempDir` en Windows.

## Follow-ups

- Realizar prueba visual rápida en dispositivo móvil real (2 rutas) verificando: (1) alta en Ruta 2 con cédula existente en Ruta 1 sin alerta ni error, (2) cambio `Admin ⇄` desde Ruta 2 abriendo vista Cobrador de Ruta 2, y (3) cambio `Admin ⇄` desde `Todas las Rutas` abriendo el selector de ruta.
