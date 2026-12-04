# Feature Specification: Paridad Total de Motor Financiero y Jornada Operativa (Móvil como Fuente Única de Verdad)

**Feature Branch**: `022-unified-mobile-desktop-engine-parity`

**Created**: 2026-12-04

**Status**: Approved

**Input**: User description: "lo que necesito es que ambos funcionen igual, porque de lo contrario, siempre va a haber errores y a mi me sirve más como está todo en el mobile — hazlo ya, por favor" — unificar el cálculo financiero de Escritorio y Móvil tomando las reglas operativas de Móvil como estándar único, eliminar definitivamente los descuadres por reversos duplicados en `cash_movement`, sincronizar y resolver determinísticamente la jornada operativa activa entre Móvil y Escritorio, alinear `Cobrado hoy`, `En mora`, `Meta esperada`, `Fondos digitales` y `Cobrados X/Y`, y bloquear futuras regresiones con pruebas automatizadas de paridad exacta (`$0` de diferencia).

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Paridad Exacta de Base en Caja, Fondos Digitales y Patrimonio sin Descuadres por Reversos Duplicados (Priority: P1)

Como Administrador de oficina, necesito que la `Base en caja`, los `Fondos digitales` y el `Patrimonio operativo` que muestra Escritorio coincidan al peso exacto (`$0` de diferencia) con la aplicación Móvil en todo momento, incluso si existen movimientos duplicados de anulación de pago, créditos migrados de cartulina física, renovaciones o retiros de papelería, y que tanto el Panel Principal como Caja de Ruta y Liquidación Diaria usen la misma regla contable unificada.

**Why this priority**: Una diferencia de `$10.000` o cualquier monto en la base y patrimonio destruye la confianza en el sistema contable y provoca falsos descuadres en los arqueos diarios.

**Independent Test**: Se puede verificar cargando un escenario real con créditos migrados, renovaciones, retiros a oficina y un pago anulado con doble fila de reverso en `cash_movement`, comprobando que Escritorio (Panel Principal, Caja de Ruta y Liquidación) y Móvil calculan exactamente los mismos montos (`$0` de diferencia) y que Móvil rechaza emitir un segundo reverso sobre un pago ya anulado.

**Acceptance Scenarios**:

1. **Given** un pago anulado (`ANULADO` / `REVERSED`) que posee accidentalmente dos filas `ANULACION_PAGO` en `cash_movement`, **When** se consultan `Base en caja`, `Patrimonio`, `Caja de Ruta` y `Base de inicio automática` en Escritorio, **Then** el motor deduplica los reversos por `payment_id` (nunca descuenta más del monto del pago original), oculta el duplicado del libro físico de caja y coincide al peso exacto con Móvil.
2. **Given** un cobro digital (`NEQUI` / `TRANSFERENCIA`) registrado en la jornada activa vs. un cobro digital de una jornada anterior ya cerrada, **When** se consultan `Fondos digitales` y `Base en caja` en Escritorio y Móvil, **Then** los fondos digitales reflejan únicamente los pagos digitales de la jornada activa mientras los cobros digitales de jornadas previas se integran a la base operativa, manteniendo el mismo `Patrimonio` en ambas plataformas.
3. **Given** un pago que ya se encuentra en estado `REVERSED` o ya posee un movimiento `PAYMENT_REVERSAL` en Móvil, **When** se intenta reversarlo nuevamente, **Then** Móvil impide la operación sin generar un segundo movimiento en `cashMovements`.

---

### User Story 2 - Jornada Operativa Activa Compartida y Determinista entre Móvil y Escritorio (Priority: P1)

Como Administrador y Cobrador, necesito que Escritorio y Móvil trabajen siempre sobre la misma **jornada operativa activa** de la ruta (que solo avanza al liquidar el día, igual que en Móvil), de modo que si la última liquidación cerrada fue `2026-11-30` y los cobros actuales se registraron en la jornada abierta `2026-12-01` aunque el reloj del computador ya marque `2026-12-04`, Escritorio muestre exactamente esa jornada activa (`2026-12-01`), los `$805.000` cobrados en ella y los `$355.000` en mora correspondientes, y al cerrar la liquidación en cualquiera de las dos aplicaciones ambas avancen juntas.

**Why this priority**: Usar `LocalDate.now()` en Escritorio mientras Móvil mantiene abierta una jornada sin liquidar hace que Escritorio muestre `$0` cobrado hoy y sume días no liquidados a la mora, generando una contradicción grave frente al celular.

**Independent Test**: Se puede verificar con una ruta cuya última liquidación cerrada es `D-3` y tiene pagos aplicados en `D-2` (sin liquidación en `D-2`) mientras el reloj calendario está en `D`: Escritorio debe resolver `D-2` como jornada activa, mostrar el 100% de los pagos de `D-2` en `Cobrado hoy`, calcular `En mora` estrictamente con `due_date < D-2`, y al liquidar `D-2` avanzar la jornada activa a `D-1` (o siguiente día no liquidado) sincronizándolo a la nube.

**Acceptance Scenarios**:

1. **Given** una ruta cuya última liquidación cerrada es `2026-11-30` y tiene pagos aplicados el `2026-12-01` (sin liquidar aún), **When** el administrador abre Escritorio el `2026-12-04`, **Then** Escritorio resuelve automáticamente `2026-12-01` como jornada operativa activa, la muestra claramente en el Panel Principal, Cobros y Liquidación, y coincide con el celular en `Cobrado hoy`, `En mora` y `Clientes en mora`.
2. **Given** una oficina donde Móvil o Escritorio sincroniza `activeOperatingDateByRoute` a la nube, **When** el otro dispositivo sincroniza, **Then** ambos adoptan la misma fecha operativa activa sin retroceder a jornadas ya cerradas.
3. **Given** una ruta cuya jornada abierta se liquida y cierra en Escritorio o en Móvil, **When** se recarga el otro dispositivo, **Then** la jornada activa avanza automáticamente al siguiente día no liquidado.

---

### User Story 3 - Paridad de `Meta esperada`, `Avance %`, `Cobrados X/Y` y `Clientes en mora` (Priority: P2)

Como Administrador, necesito que el Panel Principal de Escritorio calcule la `Meta esperada`, el porcentaje de avance, el conteo `Cobrados: X / Y clientes` y el número de `clientes en mora` con la misma lógica que Móvil, sin contar como "pagado hoy" a clientes que adelantaron su cuota en días anteriores cuando hoy no han hecho ningún abono.

**Why this priority**: Evita contradicciones visuales como mostrar `COBRADO HOY: COP 0` junto a `Cobrados: 1 / 11 clientes` y asegura que las métricas de cumplimiento de ruta sean idénticas en computador y celular.

**Independent Test**: Se puede verificar con un cliente cuya cuota de hoy ya estaba pagada por adelantado hace días (sin pagos en la jornada activa) y un cliente con pago real en la jornada activa: solo el segundo cuenta en `Cobrados hoy`, la `Meta esperada` equivale a `cuotasDeHoy + moraAcumulada` y el conteo de clientes en mora coincide con los créditos activos con saldo vencido `due_date < jornadaActiva`.

**Acceptance Scenarios**:

1. **Given** un crédito cuya cuota de la jornada activa ya quedó saldada en un día anterior (sin pago registrado en la jornada activa), **When** se calcula el resumen del Panel Principal en Escritorio, **Then** NO incrementa el contador de `Cobrados hoy` (aunque su cuota del día figure al día / cubierta).
2. **Given** créditos activos con cuotas de la jornada activa y cuotas vencidas anteriores a la jornada activa, **When** se calculan `Meta esperada`, `% de la meta alcanzada` y `clientes en mora`, **Then** coinciden con las fórmulas de Móvil (`expectedTodayFromInstallments + overdueTotalAmount`, `min(100%, collectedToday / expectedDailyGoal)` y conteo exacto de préstamos activos con mora).

---

### User Story 4 - Suite Automatizada de Paridad Espejo ("Golden Mirror Test") (Priority: P2)

Como equipo de ingeniería, necesito una prueba automatizada de paridad espejo que ejecute el mismo escenario realista (migraciones, renovaciones, retiros, pagos en jornada abierta, pagos digitales y reversos duplicados) y valide `$0` de diferencia en todas las cifras financieras clave para impedir que futuras modificaciones vuelvan a separar Escritorio de Móvil.

**Why this priority**: Blinda permanentemente la paridad entre ambos clientes en CI/CD.

**Independent Test**: Ejecutar la suite de pruebas de Escritorio y Móvil y confirmar que los tests de paridad espejo aprueban al 100% sin regresiones en las suites existentes.

**Acceptance Scenarios**:

1. **Given** el escenario espejo completo cargado en Escritorio y verificado contra el modelo esperado de Móvil, **When** se ejecuta la suite automatizada en CI, **Then** las 7 cifras (`Patrimonio`, `Cartera en calle`, `Base en efectivo`, `Fondos digitales`, `Papelería`, `Cobrado hoy`, `En mora`) y `Clientes en mora` coinciden con `$0` de diferencia.

---

### Edge Cases

- **Oficina nueva sin liquidaciones ni pagos previos**: Si no hay liquidaciones cerradas ni pagos sin liquidar, la jornada operativa activa es la fecha calendario de hoy (`LocalDate.now()`).
- **Liquidación cerrada del día calendario actual**: Si ya se cerró la liquidación de hoy (`LocalDate.now()`), la jornada operativa activa avanza a `LocalDate.now().plusDays(1)` (exactamente igual que Móvil).
- **Múltiples rutas en la misma oficina**: En vista por ruta específica, se resuelve la jornada operativa de esa ruta; en vista consolidada (`Todas las rutas`), se usa la fecha operativa compartida cuando todas coinciden o la fecha operativa abierta más reciente con recaudos pendientes (evitando mostrar `$0` cuando la ruta principal tiene jornada abierta).
- **Pagos digitales reversados**: Un pago por Nequi/Transferencia anulado deja `Fondos digitales = $0` y no infla `Base en caja`.
- **Retrocompatibilidad con pruebas y oficinas sin `activeOperatingDateByRoute` en nube**: Cuando la clave aún no existe en `offices.settings`, la deducción determinista desde `daily_settlement` + `payment` resuelve de inmediato la fecha correcta sin requerir acción manual del usuario.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001 (Desduplicación de Reversos y Pagos en Caja de Escritorio)**: El motor de caja de Escritorio (`TodayCollectionsService`, `CashMovementUseCase`, `SettlementUseCase` y `DesktopCloudSyncService`) MUST deduplicar los movimientos `ANULACION_PAGO` / `PAYMENT_REVERSAL` y `PAGO_CUOTA` por `reference_id`, impidiendo que un mismo pago anulado descuente caja más de una vez (tope máximo = monto del pago original) y excluyendo filas duplicadas del saldo físico y del historial visible de Caja de Ruta.
- **FR-002 (Guardia Idempotente contra Doble Reverso en Móvil)**: La operación `reversePayment` en Móvil MUST rechazar cualquier intento de reversar un pago ya en estado `REVERSED` o que ya posea un movimiento `PAYMENT_REVERSAL` con el mismo `referenceId`.
- **FR-003 (Paridad de Fondos Digitales y Base Operativa)**: Escritorio MUST contabilizar en `Fondos digitales` únicamente el recaudo digital neto de la jornada operativa activa (exactamente igual que Móvil), integrando a la base operativa los recaudos digitales netos de jornadas anteriores ya transcurridas para mantener `Patrimonio = Cartera en calle + Base en efectivo + Digital de jornada activa`.
- **FR-004 (Resolución Determinista de Jornada Operativa Activa)**: Escritorio MUST incorporar un resolvedor centralizado de jornada operativa activa por ruta que: (a) respete la fecha operativa sincronizada (`operating_date::<routeId>`) siempre que no haya sido ya liquidada, (b) cuando no exista o esté rezagada, detecte si existen pagos aplicados en una fecha abierta posterior a la última liquidación cerrada y use esa fecha como jornada activa, y (c) si la fecha candidata ya está liquidada, avance día a día hasta la siguiente jornada abierta (igual que `reconcileActiveSessionWithSettlements` en Móvil).
- **FR-005 (Sincronización Bidireccional de Jornada Activa en Supabase)**: Móvil y Escritorio MUST leer y publicar `activeOperatingDateByRoute` y `activeOperatingDateMeta` dentro de `offices.settings` (con fusión por marca temporal más reciente y sin retroceder sobre fechas cerradas), avanzando la jornada activa automáticamente al cerrar una liquidación diaria en cualquiera de los dos clientes.
- **FR-006 (Uso Consistente de Jornada Activa en Vistas de Escritorio)**: `DashboardView`, `TodayCollectionsView` y `SettlementManagementView` en Escritorio MUST operar por defecto sobre la jornada operativa activa resuelta (en lugar de `LocalDate.now()` fijo) y mostrar visiblemente la fecha de la jornada activa al usuario, con indicador claro cuando difiere de la fecha calendario del equipo.
- **FR-007 (Paridad de Meta Esperada, Avance, Cobrados y Mora)**: Escritorio MUST calcular `Meta esperada = cuotasEsperadasDeLaJornada + moraAcumulada`, contar `Cobrados` únicamente sobre créditos con pago real registrado en la jornada activa (no cuotas pre-pagadas en días previos), y exponer el conteo exacto de `overdueCustomersCount` (clientes con cuotas vencidas `< jornadaActiva`).
- **FR-008 (Pruebas Automatizadas de Paridad Espejo)**: El repositorio MUST incluir pruebas automatizadas en Escritorio y Móvil que validen `$0` de diferencia en base, digital, cartera, patrimonio, cobrado hoy, mora, clientes en mora, deducción de jornada abierta y protección contra reverso duplicado.

### Key Entities *(include if feature involves data)*

- **Jornada Operativa Activa (`operating_date::<routeId>` / `offices.settings.activeOperatingDateByRoute`)**: Fecha `YYYY-MM-DD` actualmente abierta para una ruta, junto con metadatos de actualización (`updatedAt`), sincronizada bidireccionalmente y reconciliada contra `daily_settlement`.
- **Movimiento de Caja Deduplicado**: Proyección limpia de `cash_movement` que garantiza relación 1:1 máxima por `payment_id` para entradas `PAGO_CUOTA` y salidas `ANULACION_PAGO`, eliminando distorsiones por duplicados históricos o sincronizados.
- **Métricas Diarias Unificadas (`DailyMetrics`)**: Consolidado exacto con `collectedToday`, `overdueAmount`, `overdueCustomersCount`, `expectedDailyGoal`, `cashBalance`, `digitalBalance`, `paperworkBalance`, `totalActiveDebt` y `totalAdministrativeCapital`.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Ante un escenario con pagos anulados que contienen doble fila `ANULACION_PAGO`, `Base en caja`, `Caja de Ruta`, `Base de inicio automática` y `Patrimonio` en Escritorio presentan `$0` de diferencia frente a Móvil.
- **SC-002**: Ante una ruta con última liquidación cerrada en `D-3` y pagos sin liquidar en `D-2` mientras el reloj marca `D`, Escritorio resuelve automáticamente `D-2`, reportando el 100% de los cobros de `D-2` en `Cobrado hoy` y la mora exacta con corte `< D-2` (`$0` de diferencia frente a Móvil).
- **SC-003**: Un cliente con cuota adelantada en un día previo sin pago en la jornada activa reporta `0` en el contador de `Cobrados hoy` (eliminando el falso `1 / 11` con `COP 0`).
- **SC-004**: El 100% de las pruebas existentes y nuevas de Escritorio (JUnit 5) y Móvil (`typecheck` + `test:finance`) aprueban sin regresiones.

## Assumptions

- Las reglas operativas de Móvil (`local-store.ts`) actúan como fuente única de verdad para jornada abierta, base en caja, fondos digitales de jornada, meta esperada y mora.
- Toda la aritmética en Escritorio permanece estrictamente en `BigDecimal` y toda la UI en JavaFX 21 nativo.
- No se introducen migraciones SQL destructivas; la sincronización de `activeOperatingDateByRoute` reutiliza el campo JSON `offices.settings` y la tabla local `system_setting`.
