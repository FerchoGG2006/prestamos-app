# Bug Assessment: Error de Build Path `build/resources/launcher` y Advertencias `@Autowired` en Desktop

- **Slug**: `desktop-launcher-classpath-and-spring-warnings`
- **Created**: 2026-12-04
- **Source**: Captura de pantalla del panel Problemas del IDE (Antigravity IDE / Red Hat Java + Spring Boot Tools)
- **Verdict**: valid
- **Severity**: medium

## Report (verbatim or summarized)

Panel **Problemas (8)** en el workspace `prestamos-app-1`:
1. `desktop`: `The container 'Project and External Dependencies' references non existing library 'C:\Users\ASUS\prestamos-app-1\desktop\build\resources\launcher' Java(964) [Ln 1, Col 1]`
2. `desktop`: `The project cannot be built until build path errors are resolved Java(0) [Ln 1, Col 1]`
3. `FraudDetectionService.java` [Ln 51, Col 5]: `Unnecessary '@Autowired' annotation vscode-spring-boot(JAVA_AUTOWIRED_CONSTRUCTOR)`
4. `PortfolioAnalyticsService.java` [Ln 81, Col 5]: `Unnecessary '@Autowired' annotation vscode-spring-boot(JAVA_AUTOWIRED_CONSTRUCTOR)`
5. `SecurityKriService.java` [Ln 64, Col 5]: `Unnecessary '@Autowired' annotation vscode-spring-boot(JAVA_AUTOWIRED_CONSTRUCTOR)`
6. `ForensicEvidenceService.java` [Ln 77, Col 5]: `Unnecessary '@Autowired' annotation vscode-spring-boot(JAVA_AUTOWIRED_CONSTRUCTOR)`
7. `IncidentContainmentService.java` [Ln 54, Col 5]: `Unnecessary '@Autowired' annotation vscode-spring-boot(JAVA_AUTOWIRED_CONSTRUCTOR)`
8. `CreateLoanUseCase.java` [Ln 48, Col 5]: `Unnecessary '@Autowired' annotation vscode-spring-boot(JAVA_AUTOWIRED_CONSTRUCTOR)`

## Symptom

Aunque Gradle compila y ejecuta todas las pruebas correctamente desde CLI, el servidor de lenguaje Java (Eclipse JDT / Buildship) bloquea la compilación del proyecto `desktop` en el IDE con un error `Java(964)` por referenciar el directorio inexistente `desktop\build\resources\launcher`, y Spring Boot Tools reporta 6 advertencias de anotación `@Autowired` redundante en constructores únicos.

## Reproduction

1. Abrir el repositorio en VS Code / Antigravity IDE con soporte Java (Red Hat / Buildship) y Spring Boot Tools activos.
2. Ejecutar una compilación limpia en `desktop` (el sourceSet `launcher` no posee `src/launcher/resources`, por lo que `processLauncherResources` resulta `NO-SOURCE` y no crea `desktop/build/resources/launcher`).
3. Abrir el panel **Problemas**: aparecen los 2 errores en `desktop` (`Java(964)` / `Java(0)`) y las 6 advertencias `JAVA_AUTOWIRED_CONSTRUCTOR`.

## Suspected Code Paths

- `desktop/build.gradle:28-32,65,73` — `sourceSets.launcher` no vacía `resources` y `testImplementation sourceSets.launcher.output` expone el directorio de salida `build/resources/launcher` a Eclipse Buildship aunque no exista.
- `desktop/src/main/java/com/cartera/analytics/application/FraudDetectionService.java:51` — `@Autowired` redundante en constructor único.
- `desktop/src/main/java/com/cartera/analytics/application/PortfolioAnalyticsService.java:81` — `@Autowired` redundante en constructor único.
- `desktop/src/main/java/com/cartera/analytics/application/SecurityKriService.java:64` — `@Autowired` redundante en constructor único.
- `desktop/src/main/java/com/cartera/infrastructure/security/ForensicEvidenceService.java:77` — `@Autowired` redundante en constructor único.
- `desktop/src/main/java/com/cartera/infrastructure/security/IncidentContainmentService.java:54` — `@Autowired` redundante en constructor único.
- `desktop/src/main/java/com/cartera/loans/application/CreateLoanUseCase.java:17,48` — `@Autowired` redundante en constructor único e importación innecesaria.
- `desktop/src/test/java/com/cartera/fintech/CyberResilienceTest.java:30,76` — campo `@Autowired JdbcTemplate jdbcTemplate` sin usar.

## Root Cause Hypothesis

Confidence: **high**.
1. `sourceSets.launcher` únicamente contiene `src/launcher/java/com/cartera/launcher/KrediaLauncher.java` (cero recursos), pero `sourceSets.launcher.output` incluye tanto `classesDirs` como `resourcesDir` (`build/resources/launcher`). Gradle omite crear el directorio de recursos al ser `NO-SOURCE`, pero Buildship añade ambos directorios al contenedor `Project and External Dependencies`, disparando `Java(964)` en Eclipse JDT.
2. En Spring Framework 4.3+ / Spring Boot 3, una clase `@Service` con un único constructor inyecta sus dependencias automáticamente sin necesidad de `@Autowired` sobre el constructor; mantenerlo genera la advertencia `vscode-spring-boot(JAVA_AUTOWIRED_CONSTRUCTOR)` (mientras que `@Autowired(required = false)` sobre parámetros opcionales individuales sigue siendo válido y necesario).

## Proposed Remediation

**Preferred**:
1. En `desktop/build.gradle`:
   - Configurar `resources.srcDirs = []` en `sourceSets.launcher`.
   - Cambiar `testImplementation sourceSets.launcher.output` por `testImplementation sourceSets.launcher.output.classesDirs` y `launcherJar` de `from sourceSets.launcher.output` a `from sourceSets.launcher.output.classesDirs`, de modo que ni Gradle ni Eclipse Buildship referencien nunca `build/resources/launcher`.
   - En `eclipse.classpath.file.whenMerged`, filtrar cualquier entrada de librería apuntando a `build/resources/launcher` como salvaguarda adicional.
2. Eliminar la anotación `@Autowired` a nivel de constructor en las 6 clases `@Service` de constructor único (`FraudDetectionService`, `PortfolioAnalyticsService`, `SecurityKriService`, `ForensicEvidenceService`, `IncidentContainmentService` y `CreateLoanUseCase`), conservando `@Autowired(required = false)` en los parámetros opcionales donde corresponda y eliminando el `import` sobrante en `CreateLoanUseCase` y el campo no usado `jdbcTemplate` en `CyberResilienceTest`.

**Files likely to change**:
- `desktop/build.gradle`
- `desktop/src/main/java/com/cartera/analytics/application/FraudDetectionService.java`
- `desktop/src/main/java/com/cartera/analytics/application/PortfolioAnalyticsService.java`
- `desktop/src/main/java/com/cartera/analytics/application/SecurityKriService.java`
- `desktop/src/main/java/com/cartera/infrastructure/security/ForensicEvidenceService.java`
- `desktop/src/main/java/com/cartera/infrastructure/security/IncidentContainmentService.java`
- `desktop/src/main/java/com/cartera/loans/application/CreateLoanUseCase.java`
- `desktop/src/test/java/com/cartera/fintech/CyberResilienceTest.java`

**Tests to add or update**:
- Verificar mediante inspección de `testCompileClasspath` que `build/resources/launcher` ya no forma parte del classpath de pruebas.
- Ejecutar `.\gradlew.bat compileJava launcherJar test --console=plain --no-daemon` confirmando 133/133 pruebas en verde (incluyendo inyección Spring Boot de todos los `@Service` modificados).

## Risks & Considerations

- **Inyección Spring de parámetros opcionales**: Mantener `@Autowired(required = false)` en los parámetros opcionales garantiza que Spring Boot siga inyectando `null` cuando algún bean opcional no esté presente en pruebas unitarias/contextos parciales.
- **Refresco de caché del IDE**: Aunque `build.gradle` elimina definitivamente la referencia a `build/resources/launcher`, Eclipse Buildship / Red Hat Java LS puede requerir recargar el proyecto Gradle (`Java: Clean Java Language Server Workspace` o `Refresh Gradle Project`) para limpiar el contenedor ya cacheado en memoria.

## Open Questions

- Ninguna; los 8 mensajes del panel Problemas están completamente identificados.
