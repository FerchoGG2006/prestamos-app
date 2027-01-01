# Bug Assessment: Aislamiento de duplicados por ruta y cambio de rol Admin → Cobrador respetando ruta activa

- **Slug**: route-scoped-duplicates-and-role-switch
- **Created**: 2026-12-30
- **Source**: User report + mobile screenshot (`Admin ⇄`, modal `Originación de Crédito`, alerta `Posible cliente ya registrado (1)` de otra ruta)
- **Verdict**: valid
- **Severity**: high

## Report (verbatim or summarized)

1. Un cliente/oficina tiene dos rutas creadas. En la primera ruta ya tiene clientes registrados; al crear clientes nuevos en la segunda ruta e ingresar los datos de un cliente de la primera ruta, el sistema lo muestra como sugerencia ("Posible cliente ya registrado"). En la vista cobrador (y entre cobradores/rutas distintas) esto no debe ocurrir ni debe bloquear el registro.
2. En el rol Administrador, al alternar de `Admin` a `Ver Cobrador`, la aplicación siempre abre la primera ruta creada para la oficina en lugar de la vista cobrador de la ruta seleccionada actualmente. Para entrar en la vista cobrador de otra ruta, el usuario se ve obligado a cerrar sesión e iniciar sesión con otro usuario.

El usuario confirmó aplicar ambas correcciones (Móvil y Escritorio JavaFX) con la **Opción A**: permitir la misma cédula en rutas diferentes, validando duplicados únicamente dentro de la misma ruta.

## Symptom

1. Al registrar un cliente nuevo en la Ruta 2 (en Móvil o Escritorio), la alerta de posibles duplicados muestra coincidencias de la Ruta 1 y la creación falla si la cédula coincide con un cliente de otra ruta.
2. Cuando un `ADMIN`/`SUPER_ADMIN` selecciona una ruta específica (ej. Ruta 2) y alterna a vista Cobrador (`Admin ⇄`), siempre termina viendo la primera ruta de la oficina (`routes[0]`) y no puede cambiar de ruta sin volver a Admin o cerrar sesión.

## Reproduction

1. Crear dos rutas (`R1`, `R2`) en la misma oficina.
2. Registrar el cliente `Kevin Fuentes` con cédula `324 4659777` en `R1`.
3. Seleccionar `R2` (en modo Admin o Cobrador), abrir `Originación de Crédito` → `Nuevo Cliente` y escribir `324 4659777`.
   - Observado: aparece `Posible cliente ya registrado (1)` con `Kevin Fuentes` de `R1` y al guardar lanza error de cédula duplicada.
4. En Móvil como `ADMIN`, seleccionar `R2` y tocar el botón `Admin ⇄` para pasar a vista Cobrador.
   - Observado: abre `R1` (primera ruta) en vez de `R2`.

## Suspected Code Paths

- `mobile/src/presentation/components/NewLoanModal.tsx:252-260` — `potentialDuplicates` consulta `localStore.getCustomers()` completo sin filtrar por ruta ni rol.
- `mobile/src/presentation/components/NewLoanModal.tsx:520-568,1006-1090` — `Usar este` no sincroniza `selectedRouteId` y `createLoan` en modo `EXISTING` no valida cruce de rutas para cobradores.
- `mobile/src/presentation/components/NewCustomerModal.tsx:26-28` — pasa `localStore.getCustomers()` y `localStore.getLoans()` sin filtrar por `defaultRouteId`.
- `mobile/src/infrastructure/storage/local-store.ts:4039-4044` — `createCustomer()` valida cédula duplicada a nivel de toda la oficina en vez de por `(routeId, documentNumber)`.
- `mobile/src/infrastructure/storage/local-store.ts:4577` — `createLoan()` usa `params.routeId || customer.routeId` sin bloquear cruce de rutas en modo `COBRADOR`.
- `mobile/App.tsx:1022-1029` — `effectiveRouteFilter` ignora `selectedRouteId` siempre que `userRole === 'COBRADOR'`, incluso para un `ADMIN`/`SUPER_ADMIN` previsualizando como cobrador.
- `mobile/App.tsx:1125-1149` — `handleToggleRole()` descarta `selectedRouteId` al pasar de `ADMIN` a `COBRADOR` y fuerza la ruta asignada o `routes[0]`.
- `mobile/App.tsx:1264-1269,2636-2643` — encabezado deshabilita el selector de ruta fuera de `ADMIN` y `RouteSelectorModal` no ofrece modo sin `"Todas las Rutas"`.
- `desktop/src/main/resources/db/migration/V1__initial_financial_schema.sql:6` — `document_number TEXT NOT NULL UNIQUE` global en SQLite.
- `desktop/src/main/java/com/cartera/infrastructure/persistence/entity/CustomerEntity.java:18` — `@Column(name = "document_number", nullable = false, unique = true)`.
- `desktop/src/main/java/com/cartera/infrastructure/persistence/repository/CustomerRepository.java:9` — `Optional<CustomerEntity> findByDocumentNumber(...)` falla si existen 2 clientes con igual cédula en rutas distintas.
- `desktop/src/main/java/com/cartera/customers/application/CreateCustomerUseCase.java:75-78` — valida cédula única global.
- `desktop/src/main/java/com/cartera/history/application/CreditHistoryService.java:117` — llama `findByDocumentNumber(...)` sin tolerar múltiples resultados.
- `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java:1091-1102` — deduplica `usedDocs` globalmente mutando la cédula con sufijo `-xxxx`.
- `desktop/src/main/java/com/cartera/sync/application/MobileSyncProcessorService.java:345` — valida `findByDocumentNumber(doc).isEmpty()` globalmente.
- `desktop/src/main/java/com/cartera/ui/views/CreateLoanDialog.java:664-728` — `checkPotentialDuplicateCustomers()` recorre `customerRepository.findAll()` sin filtrar por ruta ni rol.

## Root Cause Hypothesis

Confianza: **high**.
1. La detección de duplicados y la restricción de cédula única se diseñaron a nivel de oficina completa (`localStore.getCustomers()`, `customerRepository.findAll()`, `UNIQUE(document_number)` en SQLite), mientras que `pullFullPortfolio` descarga todos los clientes de la oficina en el dispositivo. Por ello, tanto la UI como el guardado cruzan y bloquean clientes entre rutas independientes.
2. En `mobile/App.tsx`, la misma variable `userRole` gobierna tanto permisos reales como modo de vista previa del Admin, por lo que `effectiveRouteFilter` y `handleToggleRole` tratan al Admin en vista previa como si fuera un cobrador sin ruta asignada y caen en `routes[0]`.

## Proposed Remediation

**Preferred (Opción A confirmada por el usuario)**:
- **Móvil**:
  - Añadir utilidades puras en `mobile/src/core/utils/customer-duplicates.ts` (`scopeCustomersByRoute`) y `mobile/src/core/utils/route-scope.ts` (`resolveEffectiveRouteFilter`, `resolveAdminRoleToggle`).
  - Filtrar sugerencias de duplicados por ruta en `NewLoanModal.tsx` (estrictamente por ruta para `COBRADOR` o cuando `defaultRouteId` es una ruta específica; en `ADMIN` desde `ALL` mostrar coincidencia con etiqueta de su ruta y ajustar `selectedRouteId` al pulsar `"Usar este"` / `"Reactivar y usar"`).
  - Filtrar `customers` y `loans` por `defaultRouteId` en `NewCustomerModal.tsx`.
  - Cambiar `localStore.createCustomer()` para validar unicidad de cédula (normalizada sin espacios) únicamente dentro del mismo `routeId`.
  - Bloquear en `localStore.createLoan()` cuando un `COBRADOR` intenta crear crédito sobre un cliente de otra ruta.
  - En `RouteSelectorModal.tsx`, agregar `allowAllOption`, `title` y `subtitle` opcionales.
  - En `mobile/App.tsx`, distinguir `isRealAdmin` de `userRole`: si un Admin tiene una ruta seleccionada y alterna a `Ver Cobrador`, conserva esa ruta; si está en `ALL` con varias rutas, abre `RouteSelectorModal` en modo `COLLECTOR_SWITCH` (sin `"Todas las Rutas"`). Permitir también cambiar de ruta desde el encabezado estando en vista Cobrador (solo para `isRealAdmin`). Al volver a `Admin`, conservar la ruta inspeccionada.
- **Escritorio JavaFX**:
  - Migración Flyway `V8__customer_unique_document_per_route.sql` (+ `.sql.conf` con `executeInTransaction=false`) reconstruyendo `customer` sin `UNIQUE` global y creando índice único compuesto `uq_customer_route_document` sobre `(COALESCE(route_id, ''), document_number)`.
  - Quitar `unique = true` en `CustomerEntity.java`.
  - En `CustomerRepository.java`, agregar `findAllByDocumentNumber` y `findAllByRouteId` (o método `default` compatible para `findByDocumentNumber` evitando `IncorrectResultSizeDataAccessException`).
  - En `CreateCustomerUseCase.java`, validar duplicado por `(routeId, normalizedDocumentNumber)` únicamente.
  - En `CreditHistoryService.java`, manejar múltiples clientes con igual cédula de forma segura.
  - En `DesktopCloudSyncService.java`, rastrear `usedDocsByRoute` por `(routeId, normalizedDoc)` para preservar cédulas reales en distintas rutas.
  - En `MobileSyncProcessorService.java`, validar duplicado únicamente dentro de la misma ruta.
  - En `CreateLoanDialog.java`, filtrar sugerencias por ruta para `COBRADOR` o cuando hay ruta específica; cuando Admin está en `ALL`, etiquetar cada coincidencia con su ruta; re-evaluar duplicados al cambiar `cmbNewCustomerRoute` y asegurar que `"Usar este"` seleccione correctamente la ficha.

**Files likely to change**:
- `mobile/src/core/utils/customer-duplicates.ts`
- `mobile/src/core/utils/route-scope.ts` (nuevo)
- `mobile/src/presentation/components/NewLoanModal.tsx`
- `mobile/src/presentation/components/NewCustomerModal.tsx`
- `mobile/src/presentation/components/RouteSelectorModal.tsx`
- `mobile/src/infrastructure/storage/local-store.ts`
- `mobile/App.tsx`
- `mobile/src/infrastructure/storage/__tests__/route-isolation-and-role-switch.test.ts` (nuevo)
- `mobile/scripts/test-finance.cjs`
- `desktop/src/main/resources/db/migration/V8__customer_unique_document_per_route.sql` (nuevo)
- `desktop/src/main/resources/db/migration/V8__customer_unique_document_per_route.sql.conf` (nuevo)
- `desktop/src/main/java/com/cartera/infrastructure/persistence/entity/CustomerEntity.java`
- `desktop/src/main/java/com/cartera/infrastructure/persistence/repository/CustomerRepository.java`
- `desktop/src/main/java/com/cartera/customers/application/CreateCustomerUseCase.java`
- `desktop/src/main/java/com/cartera/history/application/CreditHistoryService.java`
- `desktop/src/main/java/com/cartera/sync/application/DesktopCloudSyncService.java`
- `desktop/src/main/java/com/cartera/sync/application/MobileSyncProcessorService.java`
- `desktop/src/main/java/com/cartera/ui/views/CreateLoanDialog.java`
- `desktop/src/test/java/com/cartera/customers/application/CustomerPerRouteUniquenessTest.java` (nuevo)

**Tests to add or update**:
- Móvil: pruebas de aislamiento de duplicados por ruta, creación de misma cédula en rutas distintas (permitida), duplicado en misma ruta (rechazado), bloqueo en `createLoan` para cobrador entre rutas, `resolveEffectiveRouteFilter` (Admin preview vs Cobrador real) y `resolveAdminRoleToggle` (`ALL` vs ruta específica).
- Escritorio: prueba de integración SQLite + Flyway `V8` verificando migración, `PRAGMA foreign_key_check`, misma cédula permitida en dos rutas, misma cédula rechazada en la misma ruta, ausencia de `IncorrectResultSizeDataAccessException` en `CreditHistoryService` / `findAllByDocumentNumber` y paridad en `DesktopCloudSyncService`.

## Risks & Considerations

- **SQLite Flyway V8**: `PRAGMA foreign_keys = ON` se configura en Hikari; `V8` debe usar `executeInTransaction=false` para desactivar y reactivar FKs de forma efectiva y validar con `PRAGMA foreign_key_check`.
- **Supabase**: `public.customers` no tiene `UNIQUE(document_number)`, por lo que la Opción A ya es compatible con la nube sin migración remota destructiva.
- **Seguridad de Cobrador real**: los usuarios con rol real `COBRADOR`/`COLLECTOR` nunca deben recibir privilegios de `isRealAdmin` para cambiar de ruta ni alternar roles.
- **Compatibilidad de búsquedas por cédula**: al permitir igual cédula en distintas rutas, `CreditHistoryService.getReportByDocument` y `CustomerRepository.findByDocumentNumber` deben evitar fallos por múltiples filas.

## Open Questions

- Ninguna. El usuario confirmó la Opción A y el alcance completo (Móvil + Escritorio).
