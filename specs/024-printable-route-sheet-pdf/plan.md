# Implementation Plan: Hoja de Ruta Imprimible en PDF (2 Columnas)

**Branch**: `024-printable-route-sheet-pdf` | **Date**: 2026-12-07 | **Spec**: [spec.md](file:///c:/Users/ASUS/prestamos-app-1/specs/024-printable-route-sheet-pdf/spec.md)

## Summary

Implementar generación nativa multipágina de **Hoja de Ruta PDF a 2 columnas** (54 clientes/página Carta, formato `300 x 360` en columna `CRÉDITO`, sin tarjetas KPI ni columnas de lapicero ni cuadre de campo) con paridad exacta entre **Kredia Desktop (JavaFX 21)** y **Kredia Móvil (React Native / PWA)**, incorporando control de acceso estricto (solo Administrador en Móvil) y reordenamiento ágil con salto directo a posición (`Mover a #` en Desktop y salto tocando `#N` en modo `Ordenar` en Móvil) reflejado inmediatamente en el PDF y sincronizado vía `order_index`.

## Technical Context

- **Desktop Stack**: Java 21, JavaFX 21, Spring Boot 3.4, SQLite/JPA, Gradle (`buildOtaPatch` sin librerías externas adicionales).
- **Mobile Stack**: Expo / React Native Web (PWA + Android/iOS), TypeScript, `localStore` + `cloudSyncEngine` (`supabase-client.ts`).
- **PDF Engine**: Generador PDF 1.4 multipágina puro sin dependencias externas en ambas plataformas (`RouteSheetPdfGenerator.java` + `route-sheet-pdf.ts`), incrustando el logo real de Kredia (`kredia-logo.jpg` / `KREDIA_LOGO_JPEG_BASE64`).
- **Storage / Schema**: Sin migraciones SQL nuevas; reutiliza `customer.order_index` / `Customer.orderIndex` y `loan.principal` / `loan.total_agreed` / `loan.installment_count`.

## Constitution Check

- **I. UI Nativa JavaFX 21 (Desktop)**: PASS — Botón `Imprimir Hoja de Ruta` y diálogo `Mover a #` implementados 100% en JavaFX nativo dentro de `TodayCollectionsView.java`.
- **II. Exactitud Financiera (`BigDecimal`)**: PASS — Todos los montos (`principalAmount`, `totalAgreed`, `installmentAmount`, `overdueTotal`, `loanBalance`, `promiseAmount`) operados con `BigDecimal` en Desktop (`formatThousands` usa `BigDecimal.divide(1000, ...)`).
- **III. Transaccionalidad y Auditoría**: PASS — `saveCustomerRouteOrder` es `@Transactional` y marca `KEY_CUSTOMER_ORDER_DIRTY` para sincronización nube.
- **IV. Seguridad y Roles**: PASS — Sin cédulas en la hoja impresa; botón e invocación PDF en Móvil estrictamente restringidos a `ADMIN`/`SUPER_ADMIN` en modo administrador (bloqueado para `COBRADOR`).
- **V. Verificación Automatizada**: PASS — Pruebas unitarias en JUnit 5 (`RouteSheetPdfGeneratorTest`) y Node/TS (`route-sheet-pdf.test.ts` + `cloud-sync-safety.test.ts`).

## Project Structure (Files to Create / Update)

### Desktop (JavaFX 21)
- **NEW** `desktop/src/main/java/com/cartera/ui/util/RouteSheetPdfGenerator.java`: Generador PDF 1.4 multipágina a 2 columnas con soporte multi-ruta (salto de página por ruta), `formatThousands(...)` (`300 x 360`), logo Kredia y sin dependencias externas.
- **UPDATE** `desktop/src/main/java/com/cartera/collections/application/TodayCollectionsService.java`: Agregar `CollectionItem.withOrderIndex(int)` y helper puro `reorderCustomerIdsToPosition(List<String>, String, int)` para mover cualquier cliente directo a la posición `1..N`.
- **UPDATE** `desktop/src/main/java/com/cartera/ui/views/TodayCollectionsView.java`:
  - Botón **`Imprimir Hoja de Ruta`** en la barra superior (`buildHeader()`, junto a `Gasto de Ruta` y `Actualizar`).
  - Botón **`Mover a #`** junto a `Subir` y `Bajar` en la barra de herramientas de ruta (`buildContentArea()`), que mueve el cliente seleccionado directamente a la posición deseada (ej. del último al `#5`).
  - Actualizar `persistCurrentRouteOrder()` para refrescar inmediatamente `orderIndex` (`1..N`) en `masterData` en memoria (evitando badges `#N` obsoletos) y disparar `onDataUpdated`.
  - Construcción de secciones `RouteSheetSection` enriquecidas con `LoanEntity.getPrincipal()`, `LoanEntity.getInstallmentCount()`, promesas vigentes del día, nombre de ruta y cobrador, respetando el orden vivo y agrupando con salto de página cuando está seleccionada `"Todas las Rutas"`.
- **NEW** `desktop/src/test/java/com/cartera/ui/RouteSheetPdfGeneratorTest.java`: Pruebas unitarias de `formatThousands`, 2 columnas (54 clientes/hoja, multipágina), ausencia de KPIs/Cuadre/OK/Abono/Obs, agrupación multi-ruta y reordenamiento directo a posición `5`.

### Mobile (React Native / PWA)
- **NEW** `mobile/src/core/utils/route-sheet-pdf.ts`: Generador PDF 1.4 multipágina puro en TypeScript con paridad 1:1 respecto a Desktop (`RouteSheetSection`, `RouteSheetStop`, `formatLoanPairThousands`, `canRolePrintRouteSheet`, `generateRouteSheetPdfBytes`, `openOrShareRouteSheetPdf`, `moveItemToPosition`).
- **UPDATE** `mobile/App.tsx`: Pasar `currentUserRole={currentUser?.role}`, `routes`, `users` y `selectedRouteId` en `collectionsViewProps` hacia `TodayCollectionsView`.
- **UPDATE** `mobile/src/presentation/views/collector/TodayCollectionsView.tsx`:
  - Mostrar el botón **`Imprimir PDF`** en el encabezado de la sección **`Ruta`** (`routeHeaderActionsRow`, junto a `+ Crédito` y `Ordenar`) **únicamente** cuando `canRolePrintRouteSheet(isAdminMode, currentUserRole)` sea `true` (y oculto mientras `isEditingRoute` está activo).
  - En modo **`Ordenar`** (`isEditingRoute`), permitir tocar la insignia `#N` de cualquier cliente para abrir un modal rápido **`Mover cliente a posición #`** (ej. del último lugar al `5`), manteniendo además `↑`, `↓` y arrastre táctil.
  - Al pulsar `Imprimir PDF`, ordenar paradas por ruta y estrictamente por `orderIndex` ascendente, generar el PDF 2-columnas y abrirlo/compartirlo (Web/iOS Safari visor PDF + descarga; Android/iOS nativo visor/Share).
- **NEW** `mobile/src/core/utils/__tests__/route-sheet-pdf.test.ts`: Pruebas automatizadas en TypeScript de `formatLoanPairThousands`, `canRolePrintRouteSheet` (bloqueo estricto a `COBRADOR` y `SUPERVISOR`, permitido a `ADMIN`/`SUPER_ADMIN`), `moveItemToPosition` (último → posición 5), paginación a 2 columnas (54/hoja) y agrupación multi-ruta.
- **UPDATE** `mobile/package.json`: Incluir `route-sheet-pdf.test.ts` dentro de `npm run test:finance` para ejecución continua.
