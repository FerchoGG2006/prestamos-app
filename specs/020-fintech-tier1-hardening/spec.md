# Feature Specification: Endurecimiento Fintech Tier-1, Contabilidad de Partida Doble, Analítica de Cartera y Cumplimiento

**Feature Branch**: `020-fintech-tier1-hardening`

**Created**: 2026-11-30

**Status**: Approved

**Input**: User description: "aplica todo, menos lo de FinTech conectada y lo de los usuarios puedan acceder" — elevar Kredia al estándar interno de seguridad, arquitectura financiera, contabilidad, matemáticas financieras legales, cumplimiento Habeas Data, analítica BI, antifraude operativo, observabilidad y CI/CD de una Fintech Tier-1, manteniendo el alcance estrictamente dentro de la operación de oficinas y cobradores (sin rieles bancarios/APIs externas de pago ni portal/app para clientes deudores).

## Alcance y Exclusiones Explícitas

### Incluido
1. **Seguridad y Criptografía Bancaria**: Autorización por rol a nivel de servidor, bloqueo contra fuerza bruta en inicios de sesión, gestión y revocación de sesiones por dispositivo con rotación opcional, autenticación de doble factor (TOTP) opcional para administradores, derivación criptográfica unificada de contraseñas sin retroceso a texto plano, cifrado autenticado para respaldos, protección reforzada de credenciales y secretos en reposo, endurecimiento de sincronización en red local con firma HMAC anti-replay y verificación de firma criptográfica en actualizaciones automáticas de escritorio.
2. **Integridad Financiera, Partida Doble y Escalabilidad de Sincronización**: Precisión monetaria exacta sin errores de redondeo flotante en todas las plataformas, libro mayor con encadenamiento criptográfico verificable y asientos de partida doble (Débito = Crédito) bajo catálogo contable PUC, verificación automática de integridad contable, tablas relacionales dedicadas para promesas de pago y visitas de no pago (eliminando límites artificiales), y sincronización incremental por cambios (delta sync) con respaldo de reconciliación completa.
3. **Matemáticas Financieras Legales y Cumplimiento (Colombia)**: Soporte opcional de amortización sobre saldos (sistema francés / cuota fija), cálculo transparente de Tasa Efectiva Anual (EA) equivalente con alerta configurable ante el tope de usura vigente, estrategia de mora configurable desactivada por defecto (`$0`, respetando la política de no inventar fórmulas de mora), registro auditable de consentimiento Habeas Data (Ley 1581 de 2012), flujo de derechos ARCO (exportación del titular y anonimización segura sin dañar la integridad contable), y exportación contable en formato PUC compatible con software contable.
4. **Analítica Ejecutiva (BI), Scoring Interno y Antifraude Operativo**: Indicadores de cartera en riesgo (PAR 1, PAR 7, PAR 30, PAR 90), análisis de cosechas por mes de colocación, proyección de flujo de caja a 7/15/30 días, puntaje crediticio interno (0–1000, bandas A–D) con sugerencia de cupo basada en comportamiento histórico propio, captura opcional de ubicación geográfica en gestiones de campo y detector automático de anomalías operativas (anulaciones reiteradas, operaciones fuera de horario, gastos atípicos, descuadres recurrentes).
5. **Observabilidad Operacional y CI/CD**: Telemetría estructurada centralizada (sin PII) de errores, latencias de sincronización y salud contable visible en un panel operativo para administradores, además de flujos automatizados de validación continua para escritorio y móvil que impidan despliegues con fallos.

### Excluido Explícitamente
- **Fintech Conectada**: No incluye integraciones con pasarelas o rieles bancarios externos (Bre-B, PSE, APIs de Nequi/Daviplata, Wompi/PayU/Kushki), dispersión automática bancaria, WhatsApp Business API pago, pagarés desmaterializados externos (DECEVAL), verificación KYC biométrica externa, consulta/reporte externo a burós (DataCrédito/TransUnion) ni licenciamiento bancario SFC.
- **Acceso de Clientes Deudores**: No incluye portal, aplicación ni cuentas de inicio de sesión para los clientes deudores (se conserva únicamente el comprobante oficial verificable público de solo lectura ya existente).

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Seguridad Bancaria, RBAC en Servidor y Protección contra Fuerza Bruta (Priority: P1)

Como Administrador de oficina, necesito que los permisos de cada rol se hagan cumplir directamente en el servidor, que el sistema bloquee intentos repetidos de acceso por fuerza bruta, que permita administrar y revocar sesiones activas o activar un segundo factor (2FA) opcional, y que todas las contraseñas, sesiones, respaldos y actualizaciones utilicen criptografía robusta sin secretos en texto claro.

**Why this priority**: Una brecha de escalamiento de privilegios (un cobrador modificando políticas o usuarios vía API) o credenciales/respaldos protegidos con criptografía débil compromete toda la operación financiera de todas las oficinas.

**Independent Test**: Se puede verificar de forma independiente validando: (a) rechazo en servidor ante intentos de escritura administrativa desde una sesión con rol cobrador, (b) bloqueo temporal tras 5 intentos fallidos de inicio de sesión, (c) verificación y rechazo de códigos 2FA TOTP, (d) generación y verificación de contraseñas unificadas y respaldos cifrados autenticados con rechazo ante manipulación, y (e) rechazo de un manifiesto de actualización cuya firma criptográfica haya sido alterada.

**Acceptance Scenarios**:

1. **Given** un usuario autenticado con rol `COBRADOR`, **When** intenta modificar registros administrativos de la oficina (`users`, `routes` o políticas de `offices`) directamente en el servidor, **Then** el servidor rechaza la operación por falta de privilegios administrativos.
2. **Given** un usuario que ingresa una contraseña incorrecta 5 veces consecutivas dentro de 15 minutos, **When** realiza un sexto intento, **Then** el acceso se bloquea temporalmente informando el tiempo restante y registrando el evento de seguridad en auditoría.
3. **Given** un administrador que habilita verificación en dos pasos (2FA), **When** inicia sesión con usuario y contraseña válidos, **Then** el sistema exige un código temporal válido de 6 dígitos (o código de respaldo de un solo uso) antes de conceder acceso.
4. **Given** un archivo de respaldo cifrado generado en la aplicación móvil, **When** se altera un solo carácter del contenido cifrado o se ingresa una clave incorrecta, **Then** el descifrado falla de forma determinista detectando la alteración.
5. **Given** una sesión activa en un dispositivo perdido o robado, **When** el administrador revoca las sesiones de ese usuario o dispositivo, **Then** las peticiones posteriores con ese token son rechazadas de inmediato.

---

### User Story 2 - Libro Mayor de Partida Doble, Encadenamiento Criptográfico y Escalabilidad de Sincronización (Priority: P1)

Como Administrador y Auditor financiero, necesito que cada evento del libro mayor esté encadenado criptográficamente al anterior, genere asientos balanceados de partida doble (Débito = Crédito) bajo cuentas contables claras, que las promesas y visitas de no pago no pierdan histórico al superar 500 registros, que el móvil opere con aritmética monetaria exacta, y que la sincronización pueda descargar únicamente los cambios recientes.

**Why this priority**: La exactitud contable verificable y la imposibilidad de alterar el historial financiero sin detección son el pilar central de confianza de cualquier plataforma financiera.

**Independent Test**: Se puede verificar creando un ciclo completo (aporte de capital, desembolso, pago en efectivo, pago digital, renovación, gasto, reverso), comprobando que (a) la cadena criptográfica de eventos valida al 100% y detecta cualquier alteración inducida, (b) la suma de débitos iguala exactamente la suma de créditos en cada asiento y en el balance de prueba, (c) las operaciones monetarias móviles no presentan errores de punto flotante, y (d) una sincronización incremental retorna únicamente los cambios posteriores a la versión conocida.

**Acceptance Scenarios**:

1. **Given** una secuencia de eventos financieros registrados (préstamo, pago, renovación, gasto y anulación), **When** el administrador ejecuta la verificación de integridad del libro mayor, **Then** el sistema confirma cadena intacta (`VERIFICADO`) y cuadre exacto (`Débitos = Créditos`).
2. **Given** un registro alterado manualmente fuera de la aplicación en la base local de pruebas, **When** se ejecuta la verificación de integridad del libro mayor, **Then** el sistema reporta `ALTERADO` indicando el número de secuencia exacto donde se rompió la cadena.
3. **Given** una oficina con más de 500 promesas de pago y visitas de no pago registradas, **When** se sincronizan los dispositivos, **Then** el sistema almacena y recupera todos los registros en tablas dedicadas sin truncar el histórico.
4. **Given** una oficina previamente sincronizada en la versión `N`, **When** ocurre un único pago llevando la oficina a `N+1`, **Then** el mecanismo incremental permite consultar únicamente los registros modificados desde `N`.

---

### User Story 3 - Matemáticas Financieras Legales, Cumplimiento Habeas Data y Exportación Contable PUC (Priority: P2)

Como propietario de una financiera formal o microfinanciera, necesito poder calcular créditos tanto en modalidad tradicional (interés plano) como en amortización sobre saldos (sistema francés), visualizar la Tasa Efectiva Anual (EA) equivalente con alerta frente al tope de usura configurado, conservar la mora desactivada por defecto pero parametrizable bajo política explícita, registrar evidencia de autorización Habeas Data con gestión de derechos ARCO, y exportar el libro diario / balance de prueba en formato PUC.

**Why this priority**: Permite que Kredia sea adoptado tanto por oficinas tradicionales (sin cambiarles su operación por defecto) como por financieras formales con exigencias regulatorias y contables en Colombia.

**Independent Test**: Se puede verificar cotizando un crédito en ambas modalidades (plano y francés), comprobando el cálculo de EA y la alerta cuando supera el tope configurado, confirmando que la mora por defecto es `$0`, registrando consentimiento Habeas Data de un cliente, ejecutando exportación ARCO y anonimización de un cliente sin deuda activa, y generando la exportación contable PUC verificando el cuadre total.

**Acceptance Scenarios**:

1. **Given** una oficina con la configuración tradicional por defecto, **When** crea un crédito sin cambiar modalidad, **Then** conserva el comportamiento actual de interés plano e igual valor de cuota y mora en `$0` (cero regresiones).
2. **Given** un crédito cotizado en modalidad de amortización sobre saldos (sistema francés), **When** se genera el plan de cuotas, **Then** cada cuota fija desglosa capital amortizado e interés sobre el saldo decreciente y el capital total amortizado suma exactamente el capital inicial.
3. **Given** una tasa y plazo cuya Tasa Efectiva Anual equivalente supera el tope de usura configurado por la oficina, **When** se simula el crédito, **Then** el sistema muestra la EA calculada y una advertencia visible de cumplimiento.
4. **Given** un cliente sin obligaciones activas que solicita supresión bajo Ley 1581 de 2012 (ARCO), **When** el administrador ejecuta la anonimización desde su ficha, **Then** sus datos personales identificables se anonimizan irreversiblemente mientras el historial contable y el libro mayor permanecen intactos y cuadrados.
5. **Given** un cliente con crédito activo o saldo pendiente, **When** se intenta anonimizarlo, **Then** el sistema bloquea la anonimización explicando que existe obligación vigente.

---

### User Story 4 - Analítica Ejecutiva de Cartera (BI), Scoring Interno y Antifraude Operativo (Priority: P2)

Como Administrador, necesito visualizar en un panel ejecutivo indicadores de riesgo reales (PAR 1/7/30/90, cosechas mensuales, proyección de recaudo a 7/15/30 días), consultar un puntaje crediticio interno (0–1000) con sugerencia de cupo para cada cliente basado en su historial real de pagos, y recibir alertas automáticas de posibles anomalías operativas (anulaciones repetidas, operaciones fuera de horario, gastos atípicos o diferencias reiteradas de arqueo) además de ubicación opcional en cobros de campo.

**Why this priority**: Convierte a Kredia de un simple registrador de cobros en una herramienta inteligente de control de riesgo y toma de decisiones financieras.

**Independent Test**: Se puede verificar cargando créditos con distintos días de atraso, pagos puntuales/tardíos y operaciones anómalas (p. ej. 3 anulaciones en un día o cobro a las 11:30 p. m.), comprobando el cálculo exacto de PAR 1/7/30/90, tabla de cosechas, proyección de caja, puntaje 0–1000 con banda A–D y generación de alertas antifraude deterministas.

**Acceptance Scenarios**:

1. **Given** una cartera con créditos al día y créditos con 3, 12, 40 y 100 días de atraso, **When** el administrador consulta Analítica de Cartera, **Then** ve los montos y porcentajes exactos de PAR 1, PAR 7, PAR 30 y PAR 90, el desempeño por cosecha mensual y el flujo de caja proyectado a 7, 15 y 30 días.
2. **Given** un cliente con historial de préstamos pagados puntualmente vs. un cliente con atrasos y promesas incumplidas, **When** se calcula su scoring crediticio interno, **Then** el primero obtiene una banda superior (A/B) con sugerencia de cupo creciente y el segundo obtiene banda inferior (C/D) con alerta de riesgo.
3. **Given** un usuario que realiza múltiples anulaciones en el mismo día, registra cobros fuera del horario operativo configurado o presenta diferencias reiteradas de arqueo, **When** el motor antifraude evalúa la operación, **Then** genera alertas priorizadas (ALTA/MEDIA) visibles en Auditoría / Salud Operativa.

---

### User Story 5 - Observabilidad Centralizada y Pipeline CI/CD Automatizado (Priority: P3)

Como equipo de ingeniería y operador de Kredia, necesito recopilar telemetría técnica estructurada (sin datos personales de clientes) sobre errores, latencias de sincronización e integridad del libro mayor, visualizar el estado de salud del sistema desde escritorio, y contar con integración continua automatizada que valide escritorio y móvil antes de cualquier despliegue.

**Why this priority**: Garantiza estabilidad sostenida en producción, detección temprana de fallos de sincronización o rendimiento y cero despliegues rotos.

**Independent Test**: Se puede verificar registrando eventos de telemetría (errores y latencias) asegurando que se omiten/enmascaran datos sensibles, inspeccionando el resumen de salud en escritorio y comprobando que los flujos de CI definen validaciones completas para pruebas de escritorio, verificación de tipos móvil, pruebas financieras y separación entre despliegues de vista previa y producción.

**Acceptance Scenarios**:

1. **Given** una falla de sincronización o una operación lenta en escritorio o móvil, **When** se captura el evento de telemetría, **Then** se almacena con categoría, código, duración y versión sin incluir cédulas, teléfonos ni contraseñas, y puede sincronizarse en lote hacia el servidor.
2. **Given** un cambio enviado al repositorio, **When** se ejecutan los flujos de integración continua, **Then** se ejecutan automáticamente todas las pruebas de escritorio, verificación de tipos y pruebas financieras móviles antes de permitir despliegues a producción.

---

### Edge Cases

- **Retrocompatibilidad con oficinas activas en producción**: Clientes que aún tienen contraseñas `sha256$` o respaldos `v1` deben poder autenticarse y restaurar respaldos sin interrupciones, migrando automáticamente a los formatos reforzados en nuevas escrituras.
- **Permisos del cobrador en la nube**: Al restringir `UPDATE` directo sobre `offices` a administradores, los cobradores deben seguir pudiendo registrar promesas de pago, visitas de no pago y operaciones de su ruta mediante tablas dedicadas y RPCs autorizadas sin fallos de sincronización.
- **Mora desactivada por defecto**: Ninguna oficina debe empezar a cobrar recargos por mora automáticamente; la calculadora de mora permanece en modo `NONE` (`$0`) hasta que un administrador configure explícitamente una estrategia aprobada.
- **Anonimización ARCO vs. Inmutabilidad**: Anonimizar un cliente nunca elimina ni modifica eventos del libro mayor (`financial_event`) ni comprobantes emitidos; solo reemplaza los campos personales identificables del registro del cliente.
- **Verificación OTA en transición**: Si un manifiesto OTA aún no contiene firma Ed25519 mientras se despliega la nueva tubería, el cliente debe validar el SHA-256 obligatoriamente y exigir firma estricta cuando una clave pública de confianza esté configurada en modo estricto (rechazando inmediatamente cualquier firma presente que sea inválida).
- **Entorno offline sin acceso a la nube**: El bloqueo por fuerza bruta, 2FA TOTP, partida doble, cadena de hashes, analítica BI, scoring, antifraude y derechos ARCO deben funcionar 100% sin conexión a internet en Kredia Desktop.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001 (RBAC en Servidor)**: El servidor de base de datos MUST validar el rol autenticado de la sesión activa para restringir operaciones administrativas (`users`, `routes`, políticas de `offices` y revocación de sesiones ajenas) exclusivamente a roles administrativos (`ADMIN`, `SUPER_ADMIN`, `SUPERVISOR` según corresponda), manteniendo el aislamiento por oficina.
- **FR-002 (Protección contra Fuerza Bruta)**: El inicio de sesión en servidor, escritorio y móvil MUST rastrear intentos fallidos por usuario y aplicar bloqueo temporal progresivo (mínimo tras 5 fallos consecutivos en 15 minutos) con registro auditable.
- **FR-003 (Gestión y Revocación de Sesiones)**: El sistema MUST soportar metadatos de dispositivo en sesiones activas, consulta de sesiones activas del usuario/oficina, revocación individual o masiva de sesiones y rotación segura de token en renovaciones de sesión.
- **FR-004 (2FA TOTP Opcional)**: El sistema MUST permitir a los administradores habilitar, verificar y deshabilitar autenticación de doble factor basada en códigos temporales estándar (TOTP de 6 dígitos cada 30 segundos) con códigos de recuperación de un solo uso, manteniendo el 2FA desactivado por defecto para no bloquear cuentas existentes.
- **FR-005 (Criptografía Unificada Móvil y Escritorio)**: El módulo móvil MUST generar nuevos hashes de contraseña usando derivación lenta con sal criptográfica aleatoria compatible con el formato del escritorio, eliminar la aceptación silenciosa de contraseñas en texto plano en verificación estándar y reemplazar el cifrado XOR de respaldos por cifrado autenticado (manteniendo lectura retrocompatible de respaldos v1 y hashes `sha256$` existentes).
- **FR-006 (Protección de Secretos en Reposo y Tránsito LAN/OTA)**: El escritorio MUST proteger credenciales recordadas usando protección nativa del perfil Windows (DPAPI con respaldo cifrado restringido por permisos ACL de usuario), autenticar sincronizaciones LAN con firma HMAC-SHA256 anti-replay opcional/automática por PIN y verificar firmas digitales Ed25519 en manifiestos OTA rechazando cualquier firma inválida. El móvil MUST aislar tokens de sesión y credenciales en un almacén seguro separado de los datos de cartera.
- **FR-007 (Exactitud Monetaria Móvil)**: Los cálculos financieros del módulo móvil MUST operar mediante aritmética entera/exacta libre de errores de punto flotante binario con redondeo determinista `HALF_UP`, manteniendo paridad exacta con el motor financiero de escritorio.
- **FR-008 (Hash-Chain y Libro Mayor de Partida Doble)**: Cada evento del libro mayor MUST calcular y almacenar un hash criptográfico encadenado al evento previo de la misma oficina y generar asientos contables de partida doble bajo un catálogo de cuentas PUC donde la suma de débitos sea siempre idéntica a la suma de créditos. El sistema MUST ofrecer verificación determinista de integridad (`VERIFICADO` / `ALTERADO`).
- **FR-009 (Tablas Dedicadas y Delta Sync)**: El esquema en la nube MUST almacenar promesas de pago y visitas de no pago en tablas relacionales dedicadas aisladas por oficina (eliminando el límite de 500 registros en `offices.settings`) y exponer una consulta incremental de cambios por versión/cursor para sincronización liviana.
- **FR-010 (Amortización Francesa, EA y Alerta de Usura SFC)**: El motor de préstamos MUST soportar modalidad de amortización sobre saldos (sistema francés) además del interés plano actual, calcular la Tasa Efectiva Anual (EA) equivalente de cualquier cotización y emitir alerta preventiva cuando exceda el techo de usura EA configurado por la oficina.
- **FR-011 (Estrategia de Mora Abstracta y Desactivada por Defecto)**: El dominio financiero MUST encapsular el cálculo de mora en una interfaz de estrategia configurable cuyo modo predeterminado sea `NONE` (`$0`), sin aplicar recargos automáticos salvo activación explícita por la oficina.
- **FR-012 (Habeas Data y Derechos ARCO)**: El sistema MUST registrar la aceptación de política de tratamiento de datos personales por cliente (fecha, versión y evidencia), permitir exportar el expediente de datos personales del titular y permitir la anonimización irreversible únicamente de clientes sin créditos activos ni saldo pendiente.
- **FR-013 (Exportación Contable PUC)**: El exportador contable de escritorio MUST generar el Libro Diario y Balance de Prueba por cuentas PUC en formato estructurado compatible con herramientas contables (CSV/Excel).
- **FR-014 (Analítica BI y Scoring Crediticio Interno)**: El sistema MUST calcular y mostrar PAR 1/7/30/90, análisis de cosechas mensuales, proyección de flujo de caja a 7/15/30 días y puntaje crediticio interno (0–1000, bandas A/B/C/D) con sugerencia de cupo por cliente basada en su historial propio.
- **FR-015 (Antifraude Operativo y Geolocalización Opcional)**: El sistema MUST detectar automáticamente anomalías operativas (anulaciones repetidas, operaciones fuera de horario operativo, gastos atípicos y descuadres reiterados de arqueo) y soportar registro opcional de coordenadas geográficas en operaciones de cobro.
- **FR-016 (Observabilidad y CI/CD)**: El sistema MUST capturar eventos técnicos estructurados sin PII en escritorio y móvil, persistirlos/sincronizarlos para consulta en un panel de Salud y Seguridad, y contar con flujos automatizados de CI/CD que validen pruebas de escritorio, tipos y pruebas financieras móviles antes de desplegar.

### Key Entities *(include if feature involves data)*

- **Sesión de Oficina (`office_sessions`)**: Sesión autenticada asociada a usuario, oficina, rol, identificador y etiqueta de dispositivo, última actividad, vencimiento y estado de revocación.
- **Intento de Acceso (`login_attempts`)**: Registro temporal de intentos fallidos por nombre de usuario para aplicar bloqueos progresivos contra fuerza bruta.
- **Factor 2FA (`user_mfa`)**: Secreto TOTP cifrado/protegido, estado de activación y códigos de respaldo de un solo uso hasheados asociados a un usuario administrador.
- **Evento Financiero Encadenado (`financial_event`)**: Hecho inmutable *append-only* enriquecido con `prev_hash` y `entry_hash` encadenados secuencialmente por oficina.
- **Asiento de Partida Doble (`ledger_journal_entry` / `ledger_journal_line`)**: Asiento contable vinculado a un evento financiero compuesto por líneas de cuenta PUC con valores de débito y crédito cuya suma es exactamente igual.
- **Promesa de Pago y Visita de No Pago (`payment_promises`, `non_payment_visits`)**: Tablas relacionales multi-oficina de seguimiento de cobranza sin límite artificial de registros.
- **Consentimiento Habeas Data (`customer.habeas_data_*`)**: Metadatos de autorización de tratamiento de datos personales y estado de anonimización ARCO del cliente.
- **Telemetría Operativa (`operational_telemetry`)**: Registro técnico sin PII de errores, latencias, resultados de sincronización e integridad contable por plataforma y versión.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: El 100% de las pruebas automatizadas de seguridad verifican que un rol no administrativo no puede alterar políticas/usuarios, que 5 intentos fallidos activan bloqueo temporal, que el 2FA TOTP acepta códigos válidos y rechaza inválidos/reutilizados, que el cifrado de respaldos detecta alteraciones de 1 byte y que las firmas OTA alteradas son rechazadas.
- **SC-002**: El 100% de los eventos financieros generados en un ciclo operativo completo producen una cadena de hashes válida (`VERIFICADO`) y un balance de prueba de partida doble con diferencia exactamente igual a `$0.00`; una alteración inducida en un registro histórico es detectada en el 100% de los casos.
- **SC-003**: Los cálculos monetarios en escritorio y móvil coinciden al centavo (`$0` de diferencia) en la matriz completa de préstamos planos, franceses, papelería, pagos parciales y renovaciones, manteniendo la mora en `$0` por defecto.
- **SC-004**: El panel de Analítica de Cartera, Scoring Interno y Antifraude calcula correctamente PAR 1/7/30/90, cosechas, proyección 7/15/30 días, bandas A–D y alertas de anomalías sin degradar los tiempos de respuesta de la interfaz de escritorio.
- **SC-005**: La anonimización ARCO elimina 100% de los datos identificables del cliente sin saldo pendiente mientras mantiene intacto el cuadre del libro mayor, y bloquea en el 100% de los casos la anonimización de clientes con deuda activa.
- **SC-006**: El 100% de la suite de pruebas de escritorio, verificación de tipos TypeScript y pruebas financieras móviles pasan en verde sin regresiones sobre los flujos existentes.

## Assumptions

- Las oficinas en producción ya tienen datos y credenciales creados con versiones anteriores (`1.2.x`); toda migración debe ser aditiva y retrocompatible sin desconectar sesiones activas ni romper contraseñas existentes.
- Kredia Desktop permanece 100% nativo en JavaFX 21 + Spring Boot 3.4 + SQLite con Flyway, sin WebView, React ni UI web en escritorio.
- No se introducen dependencias externas de pago (ni Sentry pago, ni pasarelas bancarias, ni proveedores SMS/WhatsApp pagos); toda la telemetría, seguridad, analítica y cumplimiento opera sobre la infraestructura actual (Desktop + Mobile + Supabase).
- Los flujos de migración SQL para Supabase se entregan como migraciones idempotentes listas para aplicarse en el proyecto Supabase configurado.
