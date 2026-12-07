# Feature Specification: Hoja de Ruta Imprimible en PDF (2 Columnas) con Orden Dinámico

**Feature Branch**: `024-printable-route-sheet-pdf`

**Created**: 2026-12-07

**Status**: Approved by User (Prototype v3 signed off)

**Input**: User description: "Integrar PDF imprimible de la hoja de ruta a 2 columnas por hoja (sin tarjetas KPI, sin columnas de lapicero OK/ABONO/OBS, sin Cuadre de campo) con columna CRÉDITO en formato capital x total en miles (ej. 300 x 360). Integrar en Desktop ('Ruta y Cobros de Hoy') y en Móvil (sección 'Ruta', restringido exclusivamente al rol Administrador, nunca al Cobrador), reflejando en tiempo real cualquier cambio de orden de visita (ej. mover último cliente a la posición 5)."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Imprimir Hoja de Ruta a 2 Columnas desde Desktop (Priority: P1)

Como operador o administrador en **Kredia Desktop**, necesito generar e imprimir una **Hoja de Ruta PDF** ultracompacta a 2 columnas directamente desde **Ruta y Cobros de Hoy**, mostrando hasta 54 clientes por hoja Carta en el orden exacto de visita, incluyendo la columna **`CRÉDITO`** en formato `capital x total` en miles (ej. `300 x 360`), para entregar la ruta física al cobrador con mínimo consumo de papel y tinta.

**Why this priority**: Es el flujo operativo principal de oficina para imprimir planillas físicas antes de salir a ruta.

**Independent Test**: Abrir `Ruta y Cobros de Hoy` en Desktop, pulsar **`Imprimir Hoja de Ruta`**, verificar que se genera un PDF multipágina Carta a 2 columnas con las 5 sub-columnas aprobadas (`#`, `CLIENTE / DIRECCIÓN`, `CRÉDITO`, `CUOTA`, `SALDO / EST.`), sin tarjetas KPI ni cuadros de cierre manual, y se abre automáticamente en el visor del sistema.

**Acceptance Scenarios**:

1. **Given** una ruta con 64 clientes activos y ordenados, **When** el usuario pulsa `Imprimir Hoja de Ruta` en `Ruta y Cobros de Hoy`, **Then** se genera un PDF Carta vertical con 2 columnas por hoja (54 clientes en la hoja 1: `#01`–`#27` izquierda y `#28`–`#54` derecha; `#55`–`#64` en la hoja 2), sin tarjetas KPI, sin `OK/ABONO/OBS` y sin `Cuadre de campo`.
2. **Given** un préstamo de \$300.000 prestados para pagar \$360.000 en 30 cuotas diarias de \$12.000, **When** se genera la hoja de ruta PDF, **Then** la columna `CRÉDITO` muestra `300 x 360` y `Diario`, `CUOTA` muestra `$ 12.000` y `Cta X/30`, y `SALDO / EST.` muestra el saldo restante y el estado (`Al día`, `MORA $...` o `PROM $...`).
3. **Given** el selector de ruta en `"Todas las Rutas"`, **When** el usuario genera el PDF, **Then** el documento agrupa los clientes por ruta con salto de página limpio entre cada ruta y encabezado propio (nombre de ruta y cobrador asignado).

---

### User Story 2 - Imprimir Hoja de Ruta PDF en Móvil Exclusivamente para Administrador (Priority: P1)

Como **Administrador** en **Kredia Móvil**, necesito un botón **`Imprimir`** / **`PDF`** dentro de la sección **`Ruta`** (`Hoja de Ruta`) que genere exactamente el mismo PDF a 2 columnas que Desktop para imprimirlo (AirPrint / impresión móvil) o enviarlo por WhatsApp, garantizando que el rol **Cobrador** nunca vea ni pueda ejecutar esta acción.

**Why this priority**: Permite al administrador operar y despachar rutas desde el teléfono manteniendo control estricto de roles.

**Independent Test**: Iniciar sesión como `ADMIN` en Móvil, abrir la pestaña `Ruta`, verificar visibilidad del botón `PDF` en el encabezado de `Hoja de Ruta` y generar el documento válido a 2 columnas; luego cambiar a rol `COBRADOR` (o vista Cobrador) y verificar que el botón no existe y la función rechaza la ejecución.

**Acceptance Scenarios**:

1. **Given** un usuario autenticado con rol `ADMIN` (o `SUPER_ADMIN`) en modo administrador dentro de la pestaña `Ruta`, **When** observa el encabezado de `Hoja de Ruta`, **Then** ve el botón de impresión PDF junto a `Ordenar` y al pulsarlo se genera/abre/comparte el PDF a 2 columnas con los clientes de la ruta actual.
2. **Given** un usuario con rol `COBRADOR` (o vista Cobrador activa), **When** ingresa a la pestaña `Ruta`, **Then** el botón de imprimir hoja de ruta PDF no se renderiza y cualquier invocación programática es bloqueada.

---

### User Story 3 - Reordenamiento Dinámico y Salto Directo de Posición Reflejado en el PDF (Priority: P1)

Como administrador o cobrador autorizado, necesito reordenar clientes —incluyendo mover un cliente desde el final de la lista directamente a una posición específica (por ejemplo, del último lugar al puesto `#5`)— tanto en Desktop como en Móvil, y que al imprimir la Hoja de Ruta el PDF refleje inmediatamente ese nuevo orden secuencial (`#01..#N`) y sincronice el orden entre dispositivos.

**Why this priority**: El orden físico del recorrido cambia constantemente por cierres de negocios, clientes nuevos o conveniencia geográfica; imprimir en un orden desactualizado invalida la planilla en calle.

**Independent Test**: Mover el último cliente de una ruta a la posición `5`, guardar/persistir el orden, generar la Hoja de Ruta PDF y confirmar que ese cliente aparece impreso exactamente en la fila `#05` y los clientes desplazados se renumeran limpiamente (`#06..#N`).

**Acceptance Scenarios**:

1. **Given** una ruta con 10 clientes ordenados `#01` a `#10` en Desktop, **When** el usuario selecciona el cliente `#10` y usa `Mover a #` → `5` (o `Subir`/`Bajar`), **Then** el cliente pasa a `#05`, los registros `#05`..`#09` se desplazan a `#06`..`#10`, la secuencia queda persistida en SQLite y marcada para sincronización, y el PDF generado inmediatamente imprime al cliente en el puesto `#05`.
2. **Given** una ruta con 10 clientes en Móvil en modo `Ordenar`, **When** el cobrador o administrador toca la posición `#10` para moverlo a `#5` (o usa flechas `↑`/`↓`) y pulsa `Guardar`, **Then** `orderIndex` se actualiza `1..10`, se sincroniza a la nube y el PDF generado por el administrador imprime al cliente en `#05`.

---

### Edge Cases

- **Ruta vacía o filtro sin resultados**: Informar con alerta clara al usuario sin crear un archivo PDF corrupto ni lanzar excepciones.
- **Montos >= \$1.000.000 o no múltiplos exactos de \$1.000**: Formatear limpiamente en miles (`1.000 x 1.200`, `350,5 x 420,6`) ajustando el tamaño de fuente si es necesario para que nunca se corte ni invada la columna `CUOTA`.
- **Nombres, negocios o direcciones largas**: Truncar con elipsis (`...`) al ancho exacto de la columna `CLIENTE / DIRECCIÓN` sin desbordar las guías verticales.
- **Cliente con varios créditos activos o sin negocio/dirección**: Manejar nulos de forma segura omitiendo separadores redundantes (`·`) y respetando el `orderIndex` del cliente.
- **Impresión mientras `Ordenar` está abierto en Móvil**: Ocultar o deshabilitar la acción PDF mientras hay cambios sin guardar en modo `Ordenar` para evitar imprimir una secuencia obsoleta.
- **Privacidad en calle**: Nunca incluir número de cédula en la hoja impresa.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: El sistema DEBE generar un archivo PDF 1.4 multipágina en tamaño Carta vertical (`612 x 792 pt`) con **2 columnas de clientes por página** (`27` filas por columna = `54` clientes por hoja), lectura vertical primero en la columna izquierda (`#01..#27`) y luego en la derecha (`#28..#54`), con línea guía vertical punteada al centro.
- **FR-002**: El encabezado del PDF DEBE ser compacto e incluir: nombre de la oficina, título `HOJA DE RUTA` (o `HOJA DE RUTA (CONT.)` en páginas siguientes), ruta, cobrador asignado, fecha operativa, logo oficial de Kredia, filtro aplicado y marca de tiempo de generación.
- **FR-003**: El PDF NO DEBE incluir tarjetas KPI (`Paradas en ruta`, `Meta cuotas hoy`, `Mora acumulada`, `Cartera en ruta`), NO DEBE incluir columnas de lapicero (`OK`, `ABONO`, `OBS`) y NO DEBE incluir bloque de `Cuadre de campo al finalizar la jornada` ni firmas.
- **FR-004**: Cada columna de clientes DEBE contener exactamente 5 sub-columnas: `#` (orden secuencial), `CLIENTE / DIRECCIÓN` (nombre + negocio en línea 1; dirección + barrio + teléfono en línea 2, sin cédula), `CRÉDITO` (`capital_en_miles x total_en_miles`, ej. `300 x 360` en línea 1; frecuencia en línea 2), `CUOTA` (valor cuota en línea 1; `Cta X/Y` en línea 2) y `SALDO / EST.` (saldo restante en línea 1; `Al día`, `MORA $...` con barra lateral roja/oscura o `PROM $...` en línea 2).
- **FR-005**: En **Desktop**, el botón **`Imprimir Hoja de Ruta`** DEBE ubicarse en la barra superior de **`Ruta y Cobros de Hoy`** (`TodayCollectionsView`) junto a `Gasto de Ruta` y `Actualizar`, generar el PDF en Java puro (sin dependencias externas, compatible con OTA ~1.6 MB) y abrirlo en el visor PDF del sistema Windows.
- **FR-006**: En **Móvil**, el botón de impresión PDF DEBE ubicarse en el encabezado de la sección **`Ruta`** (`Hoja de Ruta`), ser visible y ejecutable **únicamente para el rol Administrador** (`ADMIN` / `SUPER_ADMIN` en modo administrador) y estar completamente oculto y bloqueado para `COBRADOR` (y roles no administradores).
- **FR-007**: Tanto Desktop como Móvil DEBEN soportar reordenamiento de clientes incluyendo salto directo a posición (`Mover a #` en Desktop; tocar el número `#N` o mover en modo `Ordenar` en Móvil), actualizando de inmediato `orderIndex` (`1..N`) en memoria, almacenamiento local y cola de sincronización nube, de modo que el PDF impreso refleje inmediatamente el nuevo orden.
- **FR-008**: Cuando `"Todas las Rutas"` esté seleccionado, el generador DEBE agrupar las paradas por ruta con salto de página independiente por cada ruta y numeración `#01..#N` por ruta.
- **FR-009**: Todos los valores monetarios en Desktop DEBEN calcularse y formatearse con `BigDecimal` (sin `double`/`float` en aritmética monetaria).

### Key Entities

- **RouteSheetSection**: Representa una ruta lista para imprimir (oficina, nombre de ruta, cobrador asignado, fecha operativa, etiqueta de filtro, hora de generación y lista ordenada de `RouteSheetStop`).
- **RouteSheetStop**: Representa una parada individual ordenada (`order`, `fullName`, `businessName`, `address`, `neighborhood`, `phone`, `principalAmount`, `totalAgreed`, `installmentNumber`, `totalInstallments`, `frequency`, `installmentAmount`, `overdueTotal`, `loanBalance`, `hasPromiseToday`, `promiseAmount`).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Una hoja Carta vertical aloja exactamente `54` clientes en 2 columnas (`27` + `27`) sin solapamiento de texto, con PDF válido (`%PDF-1.4` y `%%EOF`) verificado por pruebas automatizadas tanto en Desktop (Java) como en Móvil (TypeScript).
- **SC-002**: El formato abreviado de crédito produce exactamente `300 x 360` para \$300.000 prestados / \$360.000 pactados y `1.000 x 1.200` para \$1.000.000 / \$1.200.000 en ambas plataformas (paridad 100%).
- **SC-003**: Mover el último cliente de una ruta a la posición `5` renumera la lista y coloca a ese cliente en `#05` dentro del PDF generado inmediatamente en Desktop y Móvil.
- **SC-004**: En Móvil, un usuario `COBRADOR` no ve ni puede invocar la impresión de Hoja de Ruta PDF (`0` exposiciones al rol Cobrador).
- **SC-005**: Cero nuevas dependencias Maven/npm; el parche OTA Desktop mantiene arquitectura ligera y pasan el 100% de las pruebas Gradle (`compileJava test`) y Mobile (`typecheck` + `test:finance`).

## Assumptions

- En Desktop, todos los usuarios con acceso a `Ruta y Cobros de Hoy` (administrador/oficina) pueden imprimir la hoja de ruta; la restricción explícita de rol aplica al aplicativo Móvil donde operan cobradores en campo.
- El reordenamiento usa el campo ya existente `customer.order_index` / `Customer.orderIndex` sincronizado con Supabase, sin requerir migraciones SQL nuevas.
- La apertura del PDF en Desktop usa `Desktop.getDesktop().open(file)` (visor predeterminado de Windows para vista previa e impresión directa con `Ctrl+P`) y en Móvil Web/Nativo usa Blob/visor/compartir nativo compatible con iOS AirPrint y Android.
