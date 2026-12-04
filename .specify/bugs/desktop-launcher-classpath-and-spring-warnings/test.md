# Bug Verification: Error de Build Path `build/resources/launcher` y Advertencias `@Autowired` en Desktop

- **Slug**: `desktop-launcher-classpath-and-spring-warnings`
- **Tested**: 2026-12-04
- **Assessment**: ./assessment.md
- **Fix**: ./fix.md
- **Result**: verified

## Summary

El classpath de pruebas de `desktop` ya no referencia el directorio inexistente `build/resources/launcher` (solo expone `build/classes/java/launcher`), las 6 anotaciones `@Autowired` redundantes en constructores únicos fueron eliminadas sin afectar la inyección de dependencias Spring Boot y toda la suite Gradle (`launcherJar`, `compileJava`, `test`) aprobó al 100%.

## Checks Performed

| Check | Command / Action | Result | Notes |
|-------|------------------|--------|-------|
| Reproduction (post-fix: ausencia de `build/resources/launcher` en classpath) | `.\gradlew.bat verifyNoMissingLauncherResources --console=plain --no-daemon` | pass | `LAUNCHER_CP_ENTRIES=[C:/Users/ASUS/prestamos-app-1/desktop/build/classes/java/launcher]` |
| Empaquetado Launcher OTA | `.\gradlew.bat launcherJar --console=plain --no-daemon` | pass | `compileLauncherJava` y `launcherJar` completados sin errores |
| Regression suite (Desktop JUnit 5 + Spring Boot) | `.\gradlew.bat compileJava test --console=plain --no-daemon` | pass | `BUILD SUCCESSFUL in 1m 44s` (todas las pruebas incluyendo inyección Spring de los 6 servicios modificados) |
| Auditoría `@Autowired` remanentes | `Select-String "^\s*@Autowired\s*$"` en `desktop/src/main/java` | pass | Solo permanecen en clases con múltiples constructores donde Spring lo requiere |

## Output Excerpts

```text
> Task :verifyNoMissingLauncherResources
LAUNCHER_CP_ENTRIES=[C:/Users/ASUS/prestamos-app-1/desktop/build/classes/java/launcher]

> Task :compileLauncherJava
> Task :launcherJar
> Task :compileJava
> Task :compileTestJava
> Task :test

BUILD SUCCESSFUL in 1m 44s
```

## Residual Risks

- El servidor de lenguaje Java en el IDE (Eclipse JDT / Buildship) cachea el contenedor `Project and External Dependencies` hasta recargar Gradle; tras ejecutar `Java: Reload Projects` en el IDE el panel Problemas debe quedar en `0` errores y `0` advertencias.

## Recommendation

Close the bug — verified end-to-end.
