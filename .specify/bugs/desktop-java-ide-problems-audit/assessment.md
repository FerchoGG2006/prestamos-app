# Bug Assessment: Diagnóstico y limpieza de problemas/warnings en archivos Java del IDE

- **Slug**: desktop-java-ide-problems-audit
- **Created**: 2026-11-29
- **Source**: pasted text ("hay varios problemas en diferentes archivos java, en total, veo 11, revisalos dime que no hacen funcionar y solucionalos")
- **Verdict**: valid
- **Severity**: low

## Report (verbatim or summarized)

> "hay varios problemas en diferentes archivos java, en total, veo 11, revisalos dime que no hacen funcionar y solucionalos"

## Symptom

El panel de Problemas del IDE muestra 11 avisos/problemas repartidos en archivos `.java` del proyecto Desktop (imports sin usar, advertencia de varargs genéricos sin comprobar, variable local sin usar y omisión de `src/launcher/java` en el `.classpath` generado por Gradle/Eclipse). Aunque la aplicación compila y funciona correctamente con Gradle (`compileJava`, `compileLauncherJava`, `compileTestJava` terminan en `BUILD SUCCESSFUL`), estos problemas ensucian el panel del IDE y pueden hacer que el editor marque falsos rojos en `DesktopOtaUpdaterTest.java` sobre `KrediaLauncher`.

## Reproduction

1. Abrir el repositorio en Antigravity IDE / VS Code con soporte Java (Eclipse JDTLS + Buildship).
2. Ejecutar compilación limpia con `-Xlint:all` y revisar imports/variables no usados más `desktop/.classpath`.
3. Observar los 11 imports sin usar en `desktop/`, la variable local sin usar `day2Str`, el aviso `[unchecked]` en `VendorLicensingDialog.java:375` y la ausencia de `src/launcher/java` en `desktop/.classpath`.

## Suspected Code Paths

- `desktop/src/main/java/com/cartera/infrastructure/security/RememberedLoginStore.java:13` — import sin usar `java.nio.charset.StandardCharsets`.
- `desktop/src/main/java/com/cartera/ui/views/CreateLoanDialog.java:8` — import sin usar `com.cartera.infrastructure.persistence.entity.InstallmentEntity`.
- `desktop/src/main/java/com/cartera/ui/views/Customer360Dialog.java:46` — import sin usar `java.util.stream.Collectors`.
- `desktop/src/main/java/com/cartera/ui/views/CustomersView.java:29,30,37` — imports sin usar `LocalDateTime`, `DateTimeFormatter`, `UUID`.
- `desktop/src/main/java/com/cartera/ui/views/PaymentDialog.java:27,28` — imports sin usar `LocalDateTime`, `DateTimeFormatter`.
- `desktop/src/main/java/com/cartera/ui/views/TreasuryManagementView.java:11,12` — imports sin usar `Priority`, `Region`.
- `desktop/src/test/java/com/cartera/sync/application/Phase1AuditRemediationTest.java:23` — import sin usar `java.math.BigDecimal`.
- `desktop/src/test/java/com/cartera/settlement/application/SettlementOpeningBaseTest.java:227` — variable local sin usar `day2Str`.
- `desktop/src/main/java/com/cartera/ui/views/VendorLicensingDialog.java:375` — aviso `[unchecked]` en `table.getColumns().setAll(...)` con varargs genéricos.
- `desktop/build.gradle` & `desktop/.classpath` — el sourceSet `launcher` (`src/launcher/java`) no estaba incluido en `eclipse.classpath`, provocando falsos errores de símbolo no resuelto en el IDE sobre `KrediaLauncher` dentro de `DesktopOtaUpdaterTest.java`.
- `desktop-javafx/src/main/java/co/kredia/desktop/domain/FinancialModels.java:4` y `KrediaDesktopApp.java:164` — import sin usar `java.util.List` y varargs sin comprobar en prototipo legacy.

## Root Cause Hypothesis

Alta confianza (`high`):
- Ninguno de los problemas rompe el funcionamiento en ejecución ni la compilación de Gradle (`BUILD SUCCESSFUL`).
- Los 11 avisos de `desktop/` corresponden a imports residuales tras refactorizaciones previas, una variable de prueba sobrante (`day2Str`), una llamada varargs genérica en `VendorLicensingDialog` y la omisión del sourceSet `launcher` en la configuración Eclipse/JDTLS de `desktop/build.gradle`.

## Proposed Remediation

**Preferred**:
1. Eliminar los 11 imports no utilizados en `desktop/` (y el import sobrante en `desktop-javafx/FinancialModels.java`).
2. Eliminar la variable local no utilizada `day2Str` en `SettlementOpeningBaseTest.java`.
3. Reemplazar `table.getColumns().setAll(colId, ...)` en `VendorLicensingDialog.java:375` por `table.getColumns().setAll(List.of(colId, ...))` (y lo equivalente en `desktop-javafx/KrediaDesktopApp.java:164`) para eliminar el aviso `[unchecked]` sin suprimir advertencias.
4. Configurar `eclipse.classpath.file.whenMerged` en `desktop/build.gradle` para incluir `src/launcher/java` en `desktop/.classpath` y regenerar `.classpath` con `.\gradlew.bat eclipseClasspath`.
5. Recompilar todo (`compileJava`, `compileLauncherJava`, `compileTestJava` con `-Xlint:unchecked`) y ejecutar todas las suites de pruebas.

**Files likely to change**:
- `desktop/build.gradle`
- `desktop/.classpath`
- `desktop/src/main/java/com/cartera/infrastructure/security/RememberedLoginStore.java`
- `desktop/src/main/java/com/cartera/ui/views/CreateLoanDialog.java`
- `desktop/src/main/java/com/cartera/ui/views/Customer360Dialog.java`
- `desktop/src/main/java/com/cartera/ui/views/CustomersView.java`
- `desktop/src/main/java/com/cartera/ui/views/PaymentDialog.java`
- `desktop/src/main/java/com/cartera/ui/views/TreasuryManagementView.java`
- `desktop/src/main/java/com/cartera/ui/views/VendorLicensingDialog.java`
- `desktop/src/test/java/com/cartera/sync/application/Phase1AuditRemediationTest.java`
- `desktop/src/test/java/com/cartera/settlement/application/SettlementOpeningBaseTest.java`
- `desktop-javafx/src/main/java/co/kredia/desktop/domain/FinancialModels.java`
- `desktop-javafx/src/main/java/co/kredia/desktop/ui/KrediaDesktopApp.java`

**Tests to add or update**:
- Ejecutar compilación limpia con `-Xlint:unchecked` verificando 0 advertencias de `unchecked`, re-ejecutar el escáner de imports/variables sin usar verificando 0 hallazgos, y ejecutar las suites JUnit de `desktop/`.

## Risks & Considerations

- Riesgo prácticamente nulo: son limpiezas de imports muertos, conversión de varargs a `List.of(...)` y sincronización del `.classpath` del IDE; no se altera ninguna lógica financiera ni de interfaz.

## Open Questions

Ninguna.
