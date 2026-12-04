# Bug Fix: Error de Build Path `build/resources/launcher` y Advertencias `@Autowired` en Desktop

- **Slug**: `desktop-launcher-classpath-and-spring-warnings`
- **Fixed**: 2026-12-04
- **Assessment**: ./assessment.md
- **Status**: applied

## Summary

Se eliminó la referencia al directorio inexistente `desktop/build/resources/launcher` del classpath de pruebas y del modelo Eclipse/Gradle en `desktop/build.gradle`, y se removieron las 6 anotaciones `@Autowired` redundantes en constructores únicos de servicios Spring Boot (más el campo `jdbcTemplate` sin usar en `CyberResilienceTest.java`).

## Changes

| File | Change | Notes |
|------|--------|-------|
| `desktop/build.gradle` | modified | Vacía `sourceSets.launcher.resources`, cambia `sourceSets.launcher.output` → `sourceSets.launcher.output.classesDirs` en `testImplementation` y `launcherJar`, y filtra cualquier `build/resources/launcher` en `eclipse.classpath.file.whenMerged`. |
| `desktop/src/main/java/com/cartera/analytics/application/FraudDetectionService.java` | modified | Remueve `@Autowired` redundante sobre constructor único (mantiene `@Autowired(required = false)` en parámetro opcional). |
| `desktop/src/main/java/com/cartera/analytics/application/PortfolioAnalyticsService.java` | modified | Remueve `@Autowired` redundante sobre constructor único (mantiene `@Autowired(required = false)` en parámetro opcional). |
| `desktop/src/main/java/com/cartera/analytics/application/SecurityKriService.java` | modified | Remueve `@Autowired` redundante sobre constructor único (mantiene `@Autowired(required = false)` en parámetros opcionales). |
| `desktop/src/main/java/com/cartera/infrastructure/security/ForensicEvidenceService.java` | modified | Remueve `@Autowired` redundante sobre constructor único (mantiene `@Autowired(required = false)` en parámetros opcionales). |
| `desktop/src/main/java/com/cartera/infrastructure/security/IncidentContainmentService.java` | modified | Remueve `@Autowired` redundante sobre constructor único (mantiene `@Autowired(required = false)` en parámetros opcionales). |
| `desktop/src/main/java/com/cartera/loans/application/CreateLoanUseCase.java` | modified | Remueve `@Autowired` redundante sobre constructor único y el `import` sobrante. |
| `desktop/src/test/java/com/cartera/fintech/CyberResilienceTest.java` | modified | Remueve campo `@Autowired JdbcTemplate jdbcTemplate` e `import` sin usar. |

## Diff Highlights

- En `desktop/build.gradle`:
  ```groovy
  sourceSets {
      launcher {
          java.srcDir 'src/launcher/java'
          resources.setSrcDirs([])
      }
  }
  ...
  testImplementation sourceSets.launcher.output.classesDirs
  ```

## Tests Added or Updated

- Verificación automatizada de `testCompileClasspath` comprobando que `LAUNCHER_CP_ENTRIES` contiene únicamente `desktop/build/classes/java/launcher` (sin `build/resources/launcher`).
- Ejecución completa de `launcherJar`, `compileJava`, `compileTestJava` y suite JUnit 5 (133 pruebas, incluyendo `FintechTier1HardeningTest`, `CyberResilienceTest` y pruebas de `CreateLoanUseCase`).

## Local Verification

- Commands run: `.\gradlew.bat verifyNoMissingLauncherResources launcherJar compileJava test --console=plain --no-daemon` → `BUILD SUCCESSFUL` (`LAUNCHER_CP_ENTRIES=[C:/Users/ASUS/prestamos-app-1/desktop/build/classes/java/launcher]`).

## Deviations from Assessment

Ninguna.

## Follow-ups

- En Antigravity IDE / VS Code, ejecutar **Java: Reload Projects** (`Ctrl+Shift+P` → `Java: Reload Projects` o `Gradle: Refresh Gradle Project`) si el servidor Java aún conserva en caché el contenedor `Project and External Dependencies` previo a la edición de `desktop/build.gradle`.
