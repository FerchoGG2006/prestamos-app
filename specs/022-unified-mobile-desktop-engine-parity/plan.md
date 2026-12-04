# Implementation Plan: Paridad Total de Motor Financiero y Jornada Operativa (Móvil como Fuente Única de Verdad)

**Branch**: `022-unified-mobile-desktop-engine-parity` | **Date**: 2026-12-04 | **Spec**: [spec.md](./spec.md)

## Summary

Unificar el motor financiero y el manejo de jornada operativa entre **Kredia Desktop** (Java 21 / JavaFX 21 / Spring Boot 3.4 / SQLite) y **Kredia Móvil** (TypeScript / Expo), adoptando las reglas de Móvil como única fuente de verdad en `BigDecimal`:
1. Deduplicación centralizada de `ANULACION_PAGO` / `PAGO_CUOTA` por `payment_id` en `CashLedger` (usada en `TodayCollectionsService`, `CashMovementUseCase`, `SettlementUseCase` y `DesktopCloudSyncService`) + guardia anti-doble-reverso en `mobile/src/infrastructure/storage/local-store.ts`.
2. Paridad exacta de `Fondos digitales` (solo jornada activa) y `Base en caja` / `Patrimonio`.
3. `OperatingDateResolver` determinista en Desktop + sincronización bidireccional `activeOperatingDateByRoute` / `activeOperatingDateMeta` en `offices.settings` (Desktop + Móvil) + avance automático al liquidar.
4. Uso de la jornada operativa activa en `DashboardView`, `TodayCollectionsView` y `SettlementManagementView`, junto con paridad en `Meta esperada`, `% avance`, `Cobrados hoy` y `Clientes en mora`.
5. Pruebas automatizadas *Golden Mirror* en Desktop y Móvil validando `$0` de diferencia.

## Technical Context

**Language/Version**: Java 21 LTS (Desktop), TypeScript / Node.js 22 (Mobile)
**Primary Dependencies**: JavaFX 21.0.6, Spring Boot 3.4.13, SQLite JDBC, Flyway, Jackson, React Native / Expo
**Storage**: SQLite (`cartera.db`, `system_setting`), Supabase (`offices.settings`, `daily_settlements`, `cash_movements`, `payments`), AsyncStorage/localStorage en Móvil
**Testing**: JUnit 5 (`desktop\gradlew.bat compileJava test`), TypeScript + Node finance suite (`mobile`: `npm run typecheck`, `npm run test:finance`)
**Target Platform**: Windows Desktop (JavaFX nativo) + Mobile Web/iOS/Android
**Constraints**: 100% `BigDecimal` en Desktop, 100% JavaFX nativo, cero migraciones SQL destructivas, 100% compatibilidad con pruebas existentes y oficinas ya desplegadas

## Constitution Check

- [x] **Principio I (JavaFX 21 Nativo)**: Todos los ajustes de UI son en JavaFX nativo (`DashboardView`, `TodayCollectionsView`, `SettlementManagementView`).
- [x] **Principio II (`BigDecimal` / Separación Payment-Allocation / Sin mora inventada)**: Toda aritmética nueva usa `BigDecimal`; no modifica `PaymentAllocation` ni introduce recargos de mora.
- [x] **Principio III (Transaccionalidad, Inmutabilidad, Auditoría)**: No altera ni borra liquidaciones cerradas; la deduplicación es determinista en cálculo/sincronización y el avance de jornada solo ocurre tras cierre válido.
- [x] **Principio IV (Seguridad Criptográfica)**: No relaja RBAC, RLS ni criptografía; `OperatingDateResolver` funciona incluso cuando un cobrador no puede hacer `UPDATE` sobre `offices`.
- [x] **Principio V (Gradle + Pruebas Automatizadas)**: Se verificará con `.\gradlew.bat compileJava test`, `npm run typecheck` y `npm run test:finance`.

## Project Structure

```text
desktop/src/main/java/com/cartera/
├── collections/application/
│   ├── OperatingDateResolver.java         # [NEW] Resolución determinista + persistencia de jornada activa
│   └── TodayCollectionsService.java       # [MOD] Deduplicación, digital de jornada, meta/mora/isPaidToday
├── settlement/application/
│   ├── CashLedger.java                    # [MOD] Deduplicación centralizada PAGO_CUOTA/ANULACION_PAGO por payment_id
│   ├── CashMovementUseCase.java           # [MOD] availableBalance y listPhysicalMovements deduplicados
│   └── SettlementUseCase.java             # [MOD] Base automática deduplicada + avance de jornada al liquidar
├── sync/application/
│   └── DesktopCloudSyncService.java       # [MOD] Sync activeOperatingDateByRoute + dedupe reversals al bajar
└── ui/views/
    ├── DashboardView.java                 # [MOD] Usa jornada activa + meta/mora/clientes en mora exactos
    ├── TodayCollectionsView.java          # [MOD] Usa jornada activa y la muestra en encabezado
    └── SettlementManagementView.java      # [MOD] Abre por defecto en jornada activa

mobile/src/
├── core/domain/types.ts                   # [MOD] activeOperatingDateByRoute & Meta en OfficeCompanyConfig
└── infrastructure/
    ├── storage/local-store.ts             # [MOD] Guardia anti-doble-reverso + sincronizar activeOperatingDateByRoute
    └── sync/supabase-client.ts            # [MOD] Merge LWW de activeOperatingDateByRoute en offices.settings

desktop/src/test/java/com/cartera/parity/
└── UnifiedMobileDesktopParityTest.java    # [NEW] Golden Mirror Test ($0 diferencia en todas las cifras)
mobile/src/core/utils/__tests__/
└── fintech-tier1-hardening.test.ts        # [MOD] Test de guardia anti-doble-reverso en móvil
```

## Complexity Tracking

*Sin violaciones a la Constitución.*
