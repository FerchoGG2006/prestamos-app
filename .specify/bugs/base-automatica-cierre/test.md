# Verificación de base automática al cierre
2027-01-01 · base-automatica-cierre · partial
[Evaluación](assessment.md) · [Corrección](fix.md)

## Comprobaciones
- Compilación y 27 pruebas aprobadas en la ejecución final. Se corrigió una prueba que confundía el recaudo con la base inicial.
- Comando ejecutado con Gradle en Windows

```
.\gradlew.bat :desktop:test --tests "com.cartera.settlement.*" --tests "*OfficialReceiptTest" --tests "*DesktopFullMobileParityTest" --tests "*UnifiedMobileDesktopParityTest" --console=plain
BUILD SUCCESSFUL in 39s
```

- La búsqueda en SettlementManagementView y SettlementUseCase confirma que se eliminaron el selector y el egreso adicional.
- Se verificaron el descuento único, el conteo de movimientos, el traslado del arqueo con diferencia, la base manual, los aportes posteriores y un retiro histórico.

## Riesgo residual
Falta inspección visual interactiva en JavaFX. La pantalla móvil de referencia no se modificó.

La suite completa de escritorio para la versión 1.2.25 pasó las 162 pruebas sin omisiones. Se verificó el SHA-256 del JAR descargado de Supabase.

Móvil y web 1.2.51 pasaron npm run typecheck y npm run test:finance, incluidos los retiros parciales y totales previos al cierre, base manual, faltante justificado, papelería y verificación del orden de hooks.
