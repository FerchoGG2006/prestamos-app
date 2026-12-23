# Feature Specification: Guardrails de Crédito, Fecha Acordada de Primera Cuota y Edición Segura

**Feature Branch**: `025-loan-guardrails-agreed-payday-and-safe-editing`

**Created**: 2026-12-22

**Status**: Approved

**Input**: User description: "Implementar las 4 mejoras operativas y contables para Administrador y Cobrador en Móvil y Escritorio: (1) Fecha acordada de primera cuota en créditos nuevos y renovaciones con chips rápidos de día de semana (ej. prestar el miércoles y pagar todos los sábados), (2) Edición segura de crédito sin abonos para Administrador, (3) Alerta anti-duplicados de cliente y resumen de confirmación con aviso de Base negativa antes de desembolsar, y (4) Reprogramación de día de pago de cuotas futuras pendientes + reactivación de clientes archivados en Móvil."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Fecha Acordada de Primera Cuota en Créditos Nuevos y Renovaciones (Priority: P1)

Cuando un Administrador o Cobrador otorga un crédito nuevo o realiza una renovación (en modalidad Semanal, Quincenal, Mensual o Diario), el cliente puede haber acordado un día fijo de pago distinto al día del desembolso — por ejemplo, recibe el dinero el miércoles pero cobra su salario los sábados y pagará todos los sábados iniciando el sábado de esa misma semana. El operador selecciona esa fecha acordada de primera cuota (con accesos rápidos por día de la semana en Semanal) y el sistema ancla todo el cronograma de cuotas a ese día, manteniendo la fecha real del desembolso para caja y liquidación.

**Why this priority**: Es la necesidad operativa diaria directa planteada por el usuario tanto para Cobrador como para Administrador; elimina moras falsas y fechas desfasadas en préstamos semanales, quincenales y mensuales.

**Independent Test**: Crear un crédito semanal de 4 cuotas el miércoles `2026-12-16` eligiendo primera cuota el sábado `2026-12-19` y verificar que las 4 cuotas queden exactamente en `2026-12-19`, `2026-12-26`, `2027-01-02` y `2027-01-09` mientras la fecha de desembolso permanece en `2026-12-16`. Repetir el mismo flujo en una renovación.

**Acceptance Scenarios**:

1. **Given** un Administrador o Cobrador creando un crédito Semanal de 4 cuotas el miércoles `2026-12-16`, **When** selecciona "Sáb" o la fecha `2026-12-19` como primera cuota acordada, **Then** el cronograma genera 4 cuotas en sábados consecutivos (`19 dic`, `26 dic`, `2 ene`, `9 ene`), el desembolso se contabiliza en la jornada actual (`16 dic`) y el cliente aparece en ruta el sábado `19 dic`.
2. **Given** la política de oficina excluye domingos, **When** una cuota proyectada o fecha elegida cae en domingo, **Then** el sistema la desplaza automáticamente al lunes siguiente o impide elegir domingo.
3. **Given** un Cobrador creando un crédito nuevo o renovación, **When** intenta elegir una fecha de primera cuota anterior a hoy o superior a 45 días desde hoy, **Then** el sistema rechaza la fecha con un aviso claro para evitar errores de digitación.
4. **Given** un cliente activo que renueva su crédito un martes pero desea seguir pagando los sábados, **When** se registra la renovación eligiendo el sábado como primera cuota acordada, **Then** las cuotas del nuevo crédito renovado quedan ancladas a sábados consecutivos sin alterar el saldo deducido ni el desembolso neto.

---

### User Story 2 - Edición Segura de Crédito Sin Abonos para Administrador (Priority: P1)

Cuando un Administrador comete un error al crear un crédito (por ejemplo, lo registra en modalidad `Diario` cuando era `Semanal`, o equivoca el número de cuotas, tasa, capital o fecha de primera cuota) y el crédito todavía no tiene abonos aplicados ni pertenece a una jornada cerrada, puede editar directamente las condiciones del mismo crédito sin tener que anularlo ni eliminar al cliente. El sistema recalcula cuotas, ajusta el desembolso de caja y registra trazabilidad inmutable en auditoría.

**Why this priority**: Resuelve directamente la causa de flujo que provocó la eliminación accidental de un cliente con historial; evita pasos destructivos y protege la Base en oficina.

**Independent Test**: Crear un crédito de `$400.000` Diario (30 cuotas) con Base inicial `$500.000` (Base queda en `$100.000`), luego editarlo como Administrador a `$350.000` Semanal (4 cuotas, primera cuota el sábado) y verificar que el mismo crédito actualice sus 4 cuotas semanales, la Cartera pase a `$420.000`, la Base quede exactamente en `$150.000` y quede registro en auditoría.

**Acceptance Scenarios**:

1. **Given** un crédito activo sin abonos completados en jornada abierta (no proveniente de renovación ni migración con pagos previos), **When** el Administrador edita modalidad (`Diario → Semanal`), cantidad de cuotas, tasa, capital o fecha de primera cuota, **Then** el sistema actualiza el crédito, regenera el plan de cuotas, ajusta el movimiento de desembolso en caja para mantener paridad exacta Base + Cartera = Patrimonio, y registra auditoría con valores anteriores y nuevos.
2. **Given** un crédito activo que ya tiene al menos un abono aplicado, o cuya jornada de desembolso ya está liquidada, o que proviene de una renovación, **When** se intenta editar sus condiciones financieras, **Then** el sistema bloquea la edición explicando que debe usarse anulación/reprogramación según corresponda.
3. **Given** un usuario con rol Cobrador, **When** abre las opciones de un cliente con crédito activo sin abonos, **Then** nunca ve ni puede invocar la acción de editar condiciones del crédito.

---

### User Story 3 - Alerta Anti-Duplicados de Cliente y Confirmación con Aviso de Base Negativa (Priority: P2)

Al registrar un cliente nuevo (tanto Administrador como Cobrador), si ya existe un cliente en la oficina/ruta con cédula, teléfono o nombre muy similar (incluso si está archivado), el sistema muestra de inmediato una alerta visible con los candidatos encontrados permitiendo seleccionar el cliente existente con un toque en lugar de crear una ficha duplicada. Además, antes de confirmar cualquier desembolso de crédito nuevo o renovación, el sistema presenta una confirmación clara con la modalidad en destacado, valor de cuota, fecha de primera cuota y un aviso explícito si la operación dejará la Base en oficina en saldo negativo.

**Why this priority**: Previene los dos errores humanos raíz del incidente reciente: crear fichas duplicadas del mismo cliente (que fragmentan su historial) y desembolsar con modalidad equivocada o sin notar el impacto en la Base.

**Independent Test**: Intentar registrar un nuevo cliente con el mismo nombre o teléfono de un cliente existente y verificar la alerta con botón "Usar cliente existente"; luego intentar desembolsar `$400.000` teniendo `$143.000` de Base y verificar que antes de guardar aparezca el resumen con modalidad destacada, 1ª cuota y alerta `Base quedará en -$257.000`.

**Acceptance Scenarios**:

1. **Given** existe "Isabella Bermúdez" con teléfono `3046482271` en la oficina, **When** un Admin o Cobrador escribe "Isabela Bermudez" o `3046482271` o la misma cédula al crear un cliente nuevo, **Then** aparece una alerta visible mostrando la coincidencia y un botón directo para seleccionar esa ficha existente sin duplicarla.
2. **Given** el cliente coincidente está archivado (`INACTIVE`), **When** un Administrador lo detecta en la alerta anti-duplicados, **Then** se le indica que está archivado y puede reactivarlo en lugar de crear uno repetido.
3. **Given** un Admin o Cobrador pulsa aprobar un crédito nuevo con Base disponible `$143.000` y capital `$400.000`, **When** se abre la confirmación previa al desembolso, **Then** muestra claramente modalidad (`SEMANAL`), cuotas, fecha de 1ª cuota y la advertencia de que la Base quedará en `-$257.000`, permitiendo cancelar para corregir o confirmar conscientemente.

---

### User Story 4 - Reprogramación de Día de Pago Futuro y Reactivación de Clientes Archivados (Priority: P2)

Cuando un cliente con crédito activo (incluso si ya tiene cuotas pagadas) cambia su día de cobro — por ejemplo, pasa de pagar los miércoles a pagar los sábados — el Administrador puede reprogramar las fechas de vencimiento únicamente de las cuotas pendientes futuras a partir de una nueva próxima fecha acordada, sin modificar jamás cuotas ya pagadas, montos ni la Base en oficina. Además, el Administrador puede consultar y reactivar clientes archivados (`INACTIVE`) desde Móvil (paridad con Escritorio) conservando su historial completo.

**Why this priority**: Completa el ciclo operativo de corrección segura sin destruir datos: permite ajustar calendario de clientes ya en marcha y recuperar clientes archivados cuando vuelven a pedir crédito.

**Independent Test**: En un crédito semanal de 4 cuotas donde la cuota #1 ya está pagada, reprogramar las cuotas pendientes (#2, #3, #4) iniciando el sábado `2026-12-26` y verificar que la cuota #1 permanezca intacta y #2, #3, #4 pasen a sábados consecutivos sin cambiar Base ni Cartera. En Móvil, abrir clientes archivados y reactivar un cliente `INACTIVE` verificando que reaparece activo en el directorio con su historial intacto.

**Acceptance Scenarios**:

1. **Given** un crédito activo con cuotas #1 y #2 pagadas y cuotas #3 y #4 pendientes, **When** el Administrador reprograma el día de pago eligiendo la nueva fecha para la próxima cuota pendiente (#3), **Then** únicamente las cuotas pendientes (#3 y #4) actualizan sus fechas de vencimiento respetando la frecuencia y exclusión de domingos; las cuotas pagadas, el saldo, la Cartera y la Base permanecen exactamente iguales, y queda registro en auditoría.
2. **Given** un cliente archivado (`INACTIVE`) con historial financiero previo, **When** el Administrador accede al filtro "Archivados" en el Directorio de Clientes en Móvil y pulsa "Reactivar Cliente", **Then** el cliente vuelve a estado `ACTIVE`, reaparece en el directorio y selector de nuevo crédito conservando intacto todo su historial, y el cambio sincroniza con la nube y Escritorio.
3. **Given** un Cobrador navegando el directorio o las opciones de cliente, **When** inspecciona la interfaz, **Then** no tiene acceso a reprogramar fechas de cuotas ni a reactivar/archivar clientes.

---

### Edge Cases

- ¿Qué pasa si se elige primera cuota en fecha de **hoy** (mismo día del desembolso)? Se permite si el cliente acuerda pagar hoy mismo, siempre que no sea una fecha pasada (y respetando exclusión de domingos si aplica).
- ¿Qué pasa si en una edición de crédito sin abonos cambia el capital y la papelería está activa? Se recalcula la papelería con la tarifa vigente y se actualiza el monto neto del movimiento `LOAN_DISBURSEMENT` existente (manteniendo un único movimiento de desembolso limpio, sin duplicar egresos).
- ¿Qué pasa si al editar un crédito sin abonos la cantidad de cuotas cambia (ej. de 30 diarias a 4 semanales)? Las cuotas anteriores sin pagos se reemplazan limpiamente por las nuevas 4 cuotas y, al sincronizar con la nube, las cuotas sobrantes no deben quedar huérfanas ni inflar la Cartera en calle.
- ¿Qué pasa si un crédito tiene una cuota parcialmente pagada (`PARCIAL`) al reprogramar fechas futuras? La cuota parcial conserva su monto pagado y solo se actualiza su fecha de vencimiento (y las posteriores pendientes) sin alterar pagos ni asignaciones.
- ¿Qué pasa si hay tildes, mayúsculas o espacios extras al buscar duplicados (ej. "Isabela Bermudez" vs "Isabella Bermúdez")? La búsqueda normaliza acentos, mayúsculas y espacios, y detecta coincidencia por cédula exacta, teléfono normalizado (últimos 10 dígitos) o similitud de nombre.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: El sistema DEBE permitir especificar una **fecha acordada de primera cuota** al crear créditos nuevos y renovaciones en modalidades Diario, Semanal, Quincenal y Mensual, disponible tanto para Administrador como para Cobrador en Móvil y Escritorio.
- **FR-002**: En modalidad Semanal, el formulario DEBE ofrecer accesos rápidos por día de la semana (`Lun` a `Sáb`, excluyendo domingo si la política lo indica) que calculen automáticamente la próxima ocurrencia de ese día a partir de la fecha operativa del crédito.
- **FR-003**: El sistema DEBE impedir al Cobrador seleccionar fechas de primera cuota en el pasado o más allá de 45 días desde la fecha operativa; para Administrador debe impedir fechas anteriores a la fecha de desembolso (salvo migración de cartulina).
- **FR-004**: El sistema DEBE mantener la fecha real del desembolso para caja, liquidación y reportes diarios, anclando las cuotas secuencialmente a partir de la fecha acordada de primera cuota.
- **FR-005**: El sistema DEBE ofrecer exclusivamente al Administrador (y Supervisor en Escritorio) la acción **Editar crédito sin abonos**, permitida solo sobre créditos activos (`ACTIVE`/`ACTIVO`), con cero abonos aplicados, no renovaciones (`previousLoanId == null`), no migraciones con cuotas pagadas, y dentro de jornada no cerrada.
- **FR-006**: Al editar un crédito sin abonos, el sistema DEBE actualizar capital, tasa, total pactado, modalidad, cantidad de cuotas y fecha de primera cuota de forma transaccional, reemplazar el plan de cuotas, actualizar el desembolso en caja al monto neto resultante y registrar auditoría con estado anterior y nuevo.
- **FR-007**: El sistema DEBE ofrecer exclusivamente al Administrador (y Supervisor en Escritorio) la acción **Reprogramar día de pago**, que re-calcula únicamente las fechas de vencimiento de las cuotas pendientes (y parciales) a partir de una nueva próxima fecha elegida, sin modificar cuotas pagadas, montos ni movimientos de caja, con registro de auditoría.
- **FR-008**: Al crear un cliente nuevo (en Móvil y Escritorio), el sistema DEBE detectar en tiempo real posibles duplicados por cédula exacta, teléfono normalizado o similitud de nombre (incluyendo clientes archivados), mostrando una alerta clara con acción directa para seleccionar (o reactivar si es Admin) el cliente existente.
- **FR-009**: Antes de confirmar el desembolso de un crédito nuevo o renovación, el sistema DEBE presentar un resumen explícito con modalidad, número y valor de cuota, fecha de primera cuota y — cuando el desembolso supere la Base en oficina disponible — una advertencia visible con la Base proyectada negativa resultante.
- **FR-010**: En Móvil, el Directorio de Clientes DEBE permitir exclusivamente al Administrador filtrar y ver clientes archivados (`INACTIVE`) y ejecutar **Reactivar Cliente** con registro de auditoría y sincronización bidireccional hacia la nube y Escritorio.
- **FR-011**: El rol Cobrador DEBE permanecer estrictamente bloqueado de editar condiciones de créditos ya desembolsados, reprogramar fechas de cuotas, anular créditos, reversar pagos y archivar/eliminar/reactivar clientes.

### Key Entities *(include if feature involves data)*

- **Préstamo (`Loan`)**: Conserva `startDate` (fecha contable del desembolso), `endDate` (fecha de la última cuota), `frequency`, `installmentCount`, `principal`, `interestRate` y `totalAgreed`; admite edición segura previa a pagos con reemplazo limpio de cuotas.
- **Cuota (`Installment`)**: Sus fechas `dueDate` se anclan a la fecha acordada de primera cuota; al reprogramar, solo las cuotas no pagadas (`pendingAmount > 0`) actualizan `dueDate`.
- **Cliente (`Customer`)**: Soporta detección de duplicados sobre `fullName`, `documentNumber` y `phone`/`whatsappPhone`, y transición auditable `INACTIVE → ACTIVE` en Móvil y Escritorio.
- **Movimiento de Caja (`CashMovement`)**: Al editar el capital de un crédito sin abonos, el desembolso asociado (`LOAN_DISBURSEMENT` / `DESEMBOLSO`) se ajusta al nuevo desembolso neto manteniendo paridad exacta Base + Cartera = Patrimonio.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Un Administrador o Cobrador puede configurar un crédito semanal otorgado en miércoles con pagos todos los sábados en menos de 10 segundos (1 toque en chip de día o selector de fecha), generando 100% de las cuotas en el día acordado sin moras falsas.
- **SC-002**: Corregir un crédito recién creado con modalidad o monto erróneo toma 1 sola operación de edición (sin anular ni eliminar cliente) y preserva la identidad contable `Base + Cartera + Digital = Patrimonio` con `$0` de desviación en 100% de los casos de prueba.
- **SC-003**: El 100% de intentos de duplicar un cliente existente por cédula, teléfono o nombre similar (con o sin tildes) dispara la alerta preventiva con acceso directo a la ficha existente antes de guardar.
- **SC-004**: El 100% de desembolsos que dejan la Base negativa muestran la advertencia explícita con el monto negativo proyectado antes de confirmar la operación.
- **SC-005**: Todas las suites automatizadas de pruebas financieras, de sincronización y de paridad Mobile ↔ Desktop aprueban al 100% sin regresiones.

## Assumptions

- La sincronización con Supabase ya transporta `installments` y `cash_movements` por `id`; al reducir el número de cuotas en una edición de crédito sin abonos (ej. de 30 diarias a 4 semanales), se proveerá una RPC idempotente en Supabase para limpiar las cuotas sobrantes del crédito editado y evitar que reaparezcan en otros dispositivos.
- El usuario de Cobrador continúa sujeto a las políticas configurables de la oficina (`allowRouteNewLoans`, `maxNewLoanLimit`, `allowCollectorExpenses`, `allowRouteReorder`, `allowPartialPayments`).
- No se introducen nuevas pantallas complejas ni menús técnicos; cada capacidad se integra directamente en los modales y vistas operativas existentes.
