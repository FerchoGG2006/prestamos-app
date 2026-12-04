# Quickstart Validation Guide: Paridad Total Móvil ↔ Escritorio

**Feature**: `022-unified-mobile-desktop-engine-parity` | **Date**: 2026-12-04

## Validación Automatizada
1. **Desktop (incluye `UnifiedMobileDesktopParityTest`)**:
   ```powershell
   cd desktop
   .\gradlew.bat compileJava test --console=plain --no-daemon
   ```
2. **Móvil (incluye prueba anti-doble-reverso y suite completa)**:
   ```powershell
   cd mobile
   npm run typecheck
   npm run test:finance
   ```
3. **Verificación de paridad sobre los datos reales (solo lectura)**:
   Confirmar que sobre el escenario espejo de Inversiones FBV (última liquidación `2026-11-30`, 10 pagos en `2026-12-01` por `$805.000`, reverso duplicado de `$10.000`, reloj en `2026-12-04`):
   - Jornada resuelta = `2026-12-01`
   - Cartera en calle = `$6.085.000`
   - Base en caja = `$376.000`
   - Fondos digitales = `$0`
   - Patrimonio = `$6.461.000`
   - Cobrado hoy = `$805.000`
   - Cartera en mora = `$355.000` (`5` clientes en mora)
