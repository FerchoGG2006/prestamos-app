# Feature Specification: Resiliencia Cibernética, Evidencia Forense, Continuidad 3-2-1 y Preparación del Repositorio GitHub

**Feature Branch**: `021-cyber-resilience-and-repo-readiness`

**Created**: 2026-12-04

**Status**: Approved

**Input**: User description: "perfecto, aplica todo el punto 3 con spec kit y crea toda la documentacion operativa necesaria, y preparate para un buen proyecto/repo a github, con todo los juguetes" — cerrar las 4 brechas operativas y técnicas identificadas al contrastar la Acción de Formación AF8 (UT1–UT5) contra Kredia: (1) Respaldos 3-2-1 cifrados con defensa anti-ransomware y simulacro verificable de restauración, (2) Exportación de paquetes de evidencia forense con integridad comprobable, (3) Contención rápida de incidentes por usuario/dispositivo y bloqueo automático por inactividad en escritorio, (4) Tablero ejecutivo de Indicadores Clave de Riesgo (KRI) de seguridad y escaneo automatizado de vulnerabilidades en integración continua, (5) Documentación operativa de seguridad, continuidad y respuesta ante incidentes en Colombia, y (6) Preparación integral del repositorio para publicación profesional en GitHub.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Respaldos 3-2-1 Cifrados y Simulacro de Restauración (Priority: P1)

Como Administrador de oficina, necesito poder exportar respaldos completos protegidos con contraseña (cifrados y autenticados contra alteraciones), configurar un segundo destino automático de copias de seguridad fuera de la carpeta principal (como una unidad USB o carpeta sincronizada) y ejecutar un simulacro de verificación sobre cualquier respaldo sin tocar ni interrumpir la oficina activa.

**Why this priority**: Si un ransomware infecta el computador principal o se extravía una memoria USB con copias de seguridad sin cifrar, la oficina pierde la operación diaria o expone datos personales protegidos por la Ley 1581 de 2012.

**Independent Test**: Se puede probar exportando un paquete completo protegido con clave, intentando abrirlo con una clave incorrecta o alterando un byte (debe fallar de forma determinista), replicando un respaldo hacia una carpeta secundaria configurada y ejecutando un simulacro de restauración que reporte el estado de integridad y conteos reales sin modificar la base activa.

**Acceptance Scenarios**:

1. **Given** una oficina con clientes, préstamos, pagos y adjuntos, **When** el administrador exporta un respaldo completo definiendo una contraseña de protección, **Then** el sistema genera un paquete cifrado cuyo contenido no es legible como archivo sin cifrar y que se restaura íntegro únicamente con la contraseña correcta.
2. **Given** un paquete de respaldo cifrado, **When** se altera al menos un byte del archivo o se suministra una contraseña incorrecta durante la verificación o recuperación, **Then** el sistema rechaza el paquete de forma determinista indicando que la contraseña es incorrecta o el archivo fue alterado.
3. **Given** una carpeta secundaria de respaldo (regla 3-2-1) configurada por el administrador, **When** se crea una copia de seguridad automática o manual, **Then** el sistema replica la copia en el destino secundario, registra la fecha y hora del último respaldo externo y advierte visualmente si el destino no está disponible o está desactualizado.
4. **Given** un respaldo existente (cifrado o legado sin cifrar), **When** el administrador ejecuta un simulacro de verificación de restauración, **Then** el sistema valida la integridad completa del respaldo, muestra el conteo de clientes, créditos, pagos y liquidaciones recuperables, registra el simulacro en auditoría y deja la base activa intacta.

---

### User Story 2 - Exportación de Paquete de Evidencia Forense Verificable (Priority: P1)

Como Administrador o Auditor, necesito generar en un solo clic un paquete de evidencia forense de un rango de fechas que consolide la bitácora de auditoría, el dictamen de integridad del libro mayor, las alertas de anomalías detectadas y el resumen de salud de seguridad, acompañado de un manifiesto criptográfico que permita demostrar posteriormente que la evidencia no fue manipulada.

**Why this priority**: Ante fraude interno, reclamos de clientes o incidentes de seguridad reportables en Colombia (Ley 1273 de 2009 / Ley 1581 de 2012), la oficina requiere evidencia consolidada, legible e íntegra con cadena de custodia verificable.

**Independent Test**: Se puede probar registrando eventos de auditoría y movimientos financieros, generando el paquete de evidencia para un rango de fechas y verificando que contiene todos los archivos esperados, el dictamen del libro mayor, las alertas antifraude y un manifiesto de integridad cuyas huellas coinciden al 100% con cada archivo del paquete y fallan si se altera alguno.

**Acceptance Scenarios**:

1. **Given** una oficina con historial de auditoría, libro mayor y alertas operativas, **When** el administrador solicita exportar un paquete de evidencia indicando el motivo del incidente o auditoría y el rango de fechas, **Then** el sistema genera un paquete verificable con bitácora de auditoría, reporte de integridad del libro mayor, alertas antifraude, resumen de indicadores de seguridad y un manifiesto con huellas digitales de cada archivo.
2. **Given** un paquete de evidencia generado, **When** se valida el manifiesto de integridad contra los archivos contenidos, **Then** todas las huellas coinciden al 100% y el evento de exportación queda registrado en la bitácora de auditoría con actor y motivo.
3. **Given** un usuario con rol no administrativo (cobrador), **When** intenta generar un paquete de evidencia forense, **Then** el sistema deniega la operación por falta de privilegios administrativos.

---

### User Story 3 - Contención Rápida de Incidentes y Bloqueo por Inactividad (Priority: P2)

Como Administrador de oficina, necesito poder contener un incidente de cuenta o dispositivo comprometido (por ejemplo, robo del celular de un cobrador) en un solo flujo que desactive al usuario, revoque sus sesiones activas locales y en la nube, y permita rotar su contraseña de forma inmediata; además necesito que la aplicación de escritorio bloquee o cierre la sesión automáticamente tras un período configurable de inactividad.

**Why this priority**: Reduce el tiempo de exposición cuando un equipo queda desatendido en la oficina o se pierde un teléfono en ruta de cobro, materializando controles prácticos de Confianza Cero y respuesta a incidentes.

**Independent Test**: Se puede probar ejecutando la contención rápida sobre un usuario cobrador (verificando desactivación, revocación de sesión/emparejamientos, registro auditable y rotación opcional de contraseña sin permitir desactivar al último administrador) y verificando la lógica del temporizador de inactividad con tiempo límite configurable.

**Acceptance Scenarios**:

1. **Given** un cobrador activo cuyo teléfono fue robado o comprometido, **When** el administrador ejecuta "Contener Incidente" indicando el motivo y opcionalmente una nueva contraseña, **Then** el sistema desactiva o bloquea de inmediato al usuario (o exige nueva credencial), revoca emparejamientos locales y solicita la revocación de sesiones activas en la nube, dejando evidencia detallada en auditoría.
2. **Given** un administrador intentando contener su propia sesión o el último administrador activo de la oficina, **When** intenta desactivar la cuenta, **Then** el sistema impide el autobloqueo administrativo y advierte que debe existir al menos un administrador activo.
3. **Given** un tiempo máximo de inactividad configurado en la oficina (por ejemplo, 15 minutos), **When** transcurre ese tiempo sin interacción del usuario en la aplicación de escritorio, **Then** la sesión se cierra automáticamente regresando a la pantalla de acceso con un aviso informativo y dejando registro auditable del cierre por inactividad.

---

### User Story 4 - Tablero de Indicadores Clave de Riesgo (KRI) y Vigilancia Continua de Vulnerabilidades (Priority: P2)

Como Administrador e Ingeniero responsable del sistema, necesito visualizar un resumen claro de Indicadores Clave de Riesgo (KRI) de seguridad directamente en el panel de salud operativa (estado del respaldo 3-2-1, antigüedad de copias, integridad del libro mayor, cobertura de doble factor en administradores, cuentas bloqueadas por fuerza bruta y alertas antifraude activas) y contar con verificación automatizada de vulnerabilidades en dependencias dentro del flujo de integración continua.

**Why this priority**: Permite pasar de controles aislados a una postura medible de ciberseguridad con alertas accionables tanto para el operador de la oficina como para el equipo que mantiene el software.

**Independent Test**: Se puede probar evaluando el cálculo de KRI bajo distintos escenarios (sin respaldo externo, respaldo vigente, admin sin 2FA, intentos fallidos activos, alertas de fraude) comprobando el nivel de riesgo resultante (`BAJO`, `MEDIO`, `ALTO`, `CRÍTICO`), y validando los flujos automatizados de seguridad del repositorio.

**Acceptance Scenarios**:

1. **Given** una oficina sin destino de respaldo secundario 3-2-1 y con administradores sin 2FA activo, **When** se evalúa el tablero de KRI de seguridad, **Then** el sistema reporta los indicadores con sus valores exactos, eleva el nivel de riesgo general y muestra recomendaciones concretas priorizadas.
2. **Given** una oficina con respaldo externo reciente, integridad contable verificada, 2FA activo en todos los administradores y cero bloqueos ni alertas de alta severidad, **When** se evalúa el tablero de KRI, **Then** el nivel de riesgo se muestra como `BAJO` (saludable).
3. **Given** cambios enviados al repositorio del proyecto, **When** se ejecutan los flujos automáticos de integración continua, **Then** además de las pruebas funcionales y de higiene de migraciones se ejecuta auditoría automática de vulnerabilidades en dependencias y revisión periódica de actualizaciones de seguridad.

---

### User Story 5 - Documentación Operativa de Ciberseguridad y Preparación Profesional para GitHub (Priority: P3)

Como responsable del producto y del repositorio, necesito contar con documentación operativa clara para oficinas en Colombia (playbook de respuesta ante incidentes, matriz de riesgos/activos críticos y guía de continuidad 3-2-1) y con todos los estándares profesionales de un repositorio listo para GitHub (README moderno y exacto con enlaces relativos válidos, política de divulgación de seguridad, guía de contribución, plantillas de incidencias y Pull Requests, configuración de actualizaciones automáticas de dependencias e higiene estricta de archivos ignorados).

**Why this priority**: Convierte el proyecto en un repositorio auditable, mantenible y presentable para equipos técnicos, clientes institucionales y procesos de evaluación o auditoría externa.

**Independent Test**: Se puede verificar auditando la existencia, consistencia interna y ausencia de enlaces rotos o rutas locales absolutas en toda la documentación y archivos de gobernanza de GitHub, así como verificando que ningún secreto ni artefacto temporal sea rastreado innecesariamente.

**Acceptance Scenarios**:

1. **Given** una oficina enfrentando robo de teléfono, sospecha de ransomware o acceso no autorizado, **When** consulta el Playbook de Respuesta ante Incidentes y Continuidad, **Then** encuentra pasos accionables en menos de 5 minutos, responsabilidades claras y la ruta normativa colombiana aplicable (Ley 1581 / SIC y Ley 1273 / CAI Virtual).
2. **Given** un revisor o desarrollador que abre el repositorio en GitHub, **When** navega el README principal y los archivos de la comunidad y seguridad, **Then** todos los enlaces funcionan de forma relativa dentro del repositorio, la arquitectura y comandos de prueba reflejan el estado actual real del proyecto y existen políticas claras de seguridad, contribución, issues y PRs.

---

### Edge Cases

- **Retrocompatibilidad con respaldos antiguos sin cifrar**: Paquetes `.zip` y copias `.db` generados antes de esta funcionalidad deben poder inspeccionarse, simularse y recuperarse sin errores, mientras los nuevos paquetes cifrados usan un formato distinguible y seguro.
- **Destino secundario 3-2-1 desconectado (ej. USB retirada)**: Si la ruta secundaria configurada no está conectada en el momento del cierre diario, el cierre financiero y el respaldo local primario NO deben fallar; el sistema debe registrar una advertencia clara y reflejar el estado en el KRI de respaldos.
- **Evidencia forense sin alertas ni eventos en el rango**: Exportar evidencia en un rango sin registros debe generar un paquete válido con listados vacíos y manifiesto íntegro (nunca fallar con error).
- **Inactividad en cero o desactivada**: Si el tiempo de bloqueo por inactividad se configura en `0` minutos, el bloqueo automático permanece desactivado; valores fuera de rango deben ser rechazados con mensaje claro.
- **Contención rápida en modo sin conexión (offline)**: Si la oficina opera sin internet, la contención local (desactivación del usuario, revocación de emparejamientos locales, cambio opcional de contraseña y auditoría) debe ejecutarse completamente e informar que la revocación en nube quedará pendiente o se aplicará al reconectar.
- **Privacidad en KRI y telemetría**: Los indicadores de seguridad y eventos de telemetría nunca deben exponer contraseñas, tokens, cédulas ni teléfonos de clientes.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001 (Cifrado Autenticado de Respaldos Exportados)**: El sistema MUST soportar la exportación y restauración de paquetes de oficina protegidos con contraseña mediante cifrado autenticado moderno con derivación lenta de clave y sal aleatoria, rechazando de forma determinista contraseñas incorrectas o archivos alterados, manteniendo compatibilidad con respaldos legados sin cifrar.
- **FR-002 (Réplica Secundaria 3-2-1 y Alertas de Antigüedad)**: El sistema MUST permitir configurar una carpeta secundaria de respaldo independiente de la carpeta local de la base de datos, replicar automáticamente cada nuevo respaldo en dicho destino (cifrado si hay clave configurada o copia íntegra verificada), persistir la fecha/resultado de la última réplica externa y no interrumpir la operación financiera si el destino secundario no está disponible temporalmente.
- **FR-003 (Simulacro Verificable de Restauración)**: El sistema MUST ofrecer una operación de simulacro de recuperación que inspeccione un respaldo (cifrado o legado), valide integridad estructural y referencias, reporte conteos recuperables y registre el resultado en auditoría sin modificar la oficina activa.
- **FR-004 (Exportación de Paquete de Evidencia Forense)**: El sistema MUST permitir a roles administrativos exportar un paquete de evidencia forense para un rango de fechas y motivo obligatorio que incluya bitácora de auditoría, dictamen de integridad del libro mayor, alertas de fraude operativo, resumen KRI y un manifiesto de integridad con huellas criptográficas verificables de cada archivo incluido, más una función de verificación del paquete.
- **FR-005 (Contención Rápida de Incidentes por Usuario)**: El sistema MUST proveer una acción administrativa de contención rápida sobre una cuenta de usuario que, con motivo auditable obligatorio, desactive el acceso (respetando la regla de no bloquear la propia sesión ni al último administrador activo), rote opcionalmente la contraseña, revoque emparejamientos LAN locales, solicite la revocación de sesiones activas en la nube cuando haya conectividad y registre el incidente en auditoría y telemetría.
- **FR-006 (Bloqueo Automático por Inactividad en Escritorio)**: El sistema MUST permitir configurar un tiempo límite de inactividad en minutos (por defecto 15 minutos, `0` para desactivar) y cerrar automáticamente la sesión de escritorio tras superar dicho umbral sin actividad de teclado o ratón, registrando el cierre en auditoría.
- **FR-007 (Indicadores Clave de Riesgo — KRI de Seguridad)**: El sistema MUST calcular y mostrar en el panel de salud operativa un resumen estructurado de KRI que incluya: estado y antigüedad del respaldo local y externo 3-2-1, estado del último simulacro de restauración, integridad del libro mayor, porcentaje de administradores con 2FA habilitado, cuentas actualmente bloqueadas por fuerza bruta, alertas antifraude de severidad alta y un nivel global de riesgo (`BAJO`, `MEDIO`, `ALTO`, `CRÍTICO`) con recomendaciones priorizadas.
- **FR-008 (Vigilancia de Vulnerabilidades en CI/CD)**: Los flujos automatizados del repositorio MUST incluir escaneo automatizado de vulnerabilidades en dependencias y configuración de monitoreo continuo de actualizaciones de seguridad para los ecosistemas usados en el proyecto.
- **FR-009 (Documentación Operativa de Ciberseguridad y Continuidad)**: El repositorio MUST incluir documentación operativa específica para Kredia en Colombia que cubra: Playbook de Respuesta ante Incidentes (robo de celular, ransomware, acceso no autorizado, ruta SIC/Ley 1581 y CAI Virtual/Ley 1273), Matriz de Activos Críticos y Riesgos (alineada a UT1–UT5) y Guía de Respaldos 3-2-1 y Continuidad Operativa.
- **FR-010 (Estándar Profesional de Repositorio GitHub)**: El repositorio MUST contar con un `README.md` actualizado sin enlaces locales absolutos rotos, política de seguridad (`SECURITY.md`), guía de contribución (`CONTRIBUTING.md`), plantillas de reporte de errores, solicitudes de funcionalidades y Pull Requests, configuración de actualizaciones de dependencias e higiene de `.gitignore` que excluya artefactos temporales sin afectar archivos necesarios del proyecto.

### Key Entities *(include if feature involves data)*

- **Paquete de Respaldo Cifrado (`*.kredia-backup`)**: Contenedor binario autenticado con encabezado versionado, parámetros de derivación de clave, vector de inicialización único y carga útil cifrada del paquete de oficina (base de datos + adjuntos verificados).
- **Estado de Continuidad 3-2-1**: Configuración y métricas persistidas de carpeta de réplica secundaria, marca temporal del último respaldo externo exitoso, último error de réplica y fecha del último simulacro de restauración aprobado.
- **Expediente de Evidencia Forense**: Archivo empaquetado con metadatos del incidente (oficina, actor, fecha, motivo), bitácora filtrada, dictamen contable, alertas operativas, estado KRI y manifiesto de huellas criptográficas para validación de cadena de custodia.
- **Resumen KRI de Seguridad**: Instantánea evaluada con métricas de riesgo operativo y cibernético, clasificación de nivel de riesgo (`BAJO`/`MEDIO`/`ALTO`/`CRÍTICO`) y lista ordenada de acciones recomendadas.
- **Registro de Contención de Incidente**: Resultado y rastro auditable de la contención aplicada sobre una cuenta comprometida (desactivación local, revocación LAN, revocación nube, rotación opcional de credencial).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: El 100% de los paquetes de respaldo cifrados generados se restauran íntegramente con la clave correcta y el 100% de los intentos con clave incorrecta o alteración de 1 byte son rechazados de forma determinista.
- **SC-002**: El 100% de los respaldos creados con destino secundario 3-2-1 disponible replican una copia verificada en dicho destino, y el 100% de las fallas por destino desconectado preservan sin error la operación principal y reportan la advertencia en los KRI.
- **SC-003**: El 100% de los paquetes de evidencia forense generados pasan la verificación independiente de manifiesto de integridad y el 100% detectan la modificación de cualquier archivo interno.
- **SC-004**: El flujo de contención rápida revoca el acceso local y registra evidencia auditable en una sola operación (menos de 5 segundos), protegiendo siempre contra el bloqueo del último administrador activo, y el cierre por inactividad dispara exactamente al superar el umbral configurado.
- **SC-005**: El tablero de KRI clasifica correctamente todos los estados de riesgo (`BAJO`, `MEDIO`, `ALTO`, `CRÍTICO`) en pruebas automatizadas sin filtrar datos personales sensibles.
- **SC-006**: El 100% de la suite de pruebas automatizadas de escritorio y móvil pasa en verde sin regresiones, y el 100% de los enlaces internos en `README.md` y documentos nuevos de `docs/` y `.github/` son válidos y relativos al repositorio.

## Assumptions

- La interfaz de escritorio permanece 100% nativa en JavaFX 21 + Spring Boot 3.4 + SQLite con Flyway, cumpliendo estrictamente la Constitución del proyecto.
- No se introducen dependencias externas de pago ni servicios SIEM/SOAR de terceros; toda la criptografía, telemetría, KRI y evidencia forense opera con librerías estándar ya integradas o herramientas abiertas en CI.
- Las configuraciones de continuidad 3-2-1 y tiempo de inactividad se persisten en `system_setting` sin requerir migraciones destructivas, manteniendo 100% de retrocompatibilidad con bases de datos de oficinas ya instaladas.
- No se realiza `git push` automático a GitHub; el repositorio queda completamente preparado, limpio y verificado localmente para que el usuario revise y publique cuando decida.
