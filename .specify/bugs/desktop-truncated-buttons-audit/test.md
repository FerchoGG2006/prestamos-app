# Bug Verification: Botones y etiquetas truncados con "..." en Kredia Desktop

- **Slug**: desktop-truncated-buttons-audit
- **Tested**: 2026-11-29
- **Assessment**: ./assessment.md
- **Fix**: ./fix.md
- **Result**: verified

## Summary

La corrección elimina la causa raíz del truncamiento de botones en todas las vistas y diálogos de Kredia Desktop sin introducir regresiones financieras, contables ni de sincronización. Las 26 pruebas automatizadas (incluyendo pruebas reales con el toolkit de JavaFX y auditoría estructural de las 24 pantallas y columnas de acciones) pasaron al 100%, y el paquete OTA `v1.2.10` compiló limpiamente.

## Checks Performed

| Check | Command / Action | Result | Notes |
|-------|------------------|--------|-------|
| Reproduction (post-fix) | Revisión de código y verificación JavaFX real de `UiLabels.ensureReadableButtons` / `actionFlow` + anchos mínimos de `colAction` y encabezados de 2 filas en `SettlementManagementView`, `CashManagementView`, `CustomersView`, `LoansView`, `ReportsView`, `TodayCollectionsView`, `ConfigurationView` | pass | Todos los controles previamente truncados (`+ R...`, `...`, `Restaur...`, `4. (-) Gastos Operativos R...`, `BASE OPERATIVA E...`, `PAPELERÍA DISPON...`) quedaron en `FlowPane`/2 filas con `Region.USE_PREF_SIZE` y `wrapText=true` |
| New / updated tests | `.\gradlew.bat --no-daemon test --tests "com.cartera.ui.UiButtonReadabilityTest"` | pass | 2/2 tests ejecutados con JavaFX activo, 0 fallos, 0 omitidos |
| Regression suite | `.\gradlew.bat --no-daemon test --tests "com.cartera.settlement.application.SettlementOpeningBaseTest" --tests "com.cartera.payments.application.DesktopFinancialJourneyTest" --tests "com.cartera.parity.DesktopFullMobileParityTest" --tests "com.cartera.sync.application.DesktopCloudSyncServiceTest"` | pass | 24/24 tests financieros, de paridad y sincronización aprobados |
| Packaging / OTA build | `.\gradlew.bat --no-daemon buildOtaPatch` | pass | `kredia-app-1.2.10.jar` (1,398,357 bytes) y `latest.json` (`min_shell_version: 1.2.0`) |

## Output Excerpts

```text
TEST-com.cartera.ui.UiButtonReadabilityTest: tests=2 failures=0 errors=0 skipped=0
TEST-com.cartera.parity.DesktopFullMobileParityTest: tests=3 failures=0 errors=0 skipped=0
TEST-com.cartera.payments.application.DesktopFinancialJourneyTest: tests=10 failures=0 errors=0 skipped=0
TEST-com.cartera.settlement.application.SettlementOpeningBaseTest: tests=5 failures=0 errors=0 skipped=0
TEST-com.cartera.sync.application.DesktopCloudSyncServiceTest: tests=6 failures=0 errors=0 skipped=0
> Task :buildOtaPatch
OTA patch listo en: C:\Users\ASUS\prestamos-app-1\desktop\dist\ota
  JAR   : kredia-app-1.2.10.jar (1366 KB)
  SHA256: 33418276881a4e007ac1d5adda1de6082d5adfbd2629040f825e6129dcc0cbe5
  JSON  : latest.json (v1.2.10, min_shell=1.2.0)
BUILD SUCCESSFUL in 1m 2s
```

## Residual Risks

- Si la ventana se reduce manualmente por debajo de ~920 px de ancho en pantallas con tablas de 6+ columnas (`TodayCollectionsView`, `LoansView`), la columna de acciones mantendrá legibles todos los botones y aparecerá desplazamiento horizontal estándar en la tabla (comportamiento deseable frente a truncar botones a `...`).

## Recommendation

Close the bug — verified end-to-end y listo para despliegue OTA `v1.2.10`.
