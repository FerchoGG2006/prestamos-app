# Feature Specification: Simplificación UX Cliente Desktop y Consola Técnica Exclusiva del Creador

**Feature Branch**: `023-desktop-client-ux-and-creator-console`

**Created**: 2026-12-04

**Status**: Approved

**Input**: User description: "Simplificar la interfaz de Kredia Desktop para usuarios finales no técnicos (dueños, administradores y supervisores de oficinas): quitar el botón obsoleto 'Sincronizar Móvil' de Supervisión de Cobros; mover toda la suite técnica de Copia de Seguridad (Respaldo Instantáneo, Destino 3-2-1, Respaldo Cifrado/Simulacro/Recuperar, Exportar Copia, Abrir Carpeta, Panel Comercial, Buscar Actualizaciones), Seguridad Avanzada (2FA TOTP, Inactividad, Tope Legal EA SFC), Contención rápida de usuarios, KRI Ciberseguridad / Integridad Hash-Chain / Telemetría y Evidencia Forense (.zip) a una consola exclusiva del Creador dentro de Panel Maestro (protegida por PIN Maestro y accesible solo desde el equipo distribuidor o atajo secreto Ctrl+Shift+K); y simplificar Liquidación y Arqueo con bloques plegables cerrados por defecto para conteo de billetes y descuento a nómina, manteniendo 100% activas las protecciones automáticas en segundo plano."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Operación Limpia para Clientes sin Controles Técnicos ni Sincronización Legacy (Priority: P1)

Como dueño, administrador o supervisor no técnico de una oficina de cartera en Kredia Desktop, quiero ver únicamente las herramientas operativas diarias de mi negocio en Supervisión de Cobros, Configuración del Sistema e Informes & Auditoría, sin botones obsoletos de sincronización móvil ni menús técnicos de respaldos, cifrado, ciberseguridad o evidencia forense que me confundan o me den miedo de dañar el sistema.

**Why this priority**: Es la necesidad principal reportada por el propietario del producto: eliminar fricción cognitiva y errores operativos en clientes de microfinanzas que no tienen perfil técnico, sin sacrificar la seguridad automática subyacente.

**Independent Test**: Abrir Kredia Desktop como Administrador de oficina en un PC cliente (sin clave maestra de distribuidor) y verificar que:
1. En `Supervisión de Cobros` no existe el botón `Sincronizar Móvil`.
2. En `Configuración del Sistema` solo aparecen `1. Sede y Datos`, `2. Políticas de Crédito`, `3. Permisos Operativos de Ruta`, un aviso tranquilo de solo lectura sobre respaldo automático/soporte, `Capital Operativo`, `4. Rutas` y `5. Usuarios` (solo `Editar` y `Desactivar/Activar`, sin `Contener`, sin botones de Respaldo, sin `Panel Comercial`, sin `Buscar actualizaciones` y sin `Seguridad Avanzada 2FA / EA%`).
3. En `Informes & Auditoría` no aparecen la tarjeta técnica `KRI Ciberseguridad`, `Verificar Integridad Hash-Chain`, `Telemetría`, ni los botones `Exportar/Verificar Evidencia Forense (.zip)`.

**Acceptance Scenarios**:

1. **Given** un Administrador o Supervisor abre `Supervisión de Cobros`, **When** inspecciona la barra de acciones superior, **Then** solo ve `Gasto de Ruta` y `Actualizar`, sin ningún botón `Sincronizar Móvil`.
2. **Given** un Administrador abre `Configuración del Sistema`, **When** revisa ambas columnas, **Then** ve únicamente parámetros del negocio, políticas, permisos, capital, rutas, usuarios (`Editar` / `Desactivar`) y un aviso informativo de respaldo automático activo sin botones técnicos.
3. **Given** un Administrador abre `Informes & Auditoría` en pestañas `Analítica BI y Riesgo` y `Auditoría del Sistema`, **When** revisa los controles disponibles, **Then** ve métricas de negocio (`PAR`, proyección de flujo de caja, cosechas, alertas operativas y tabla de auditoría con `Ver Detalle`), sin bloques KRI, telemetría ni botones forenses.

---

### User Story 2 - Consola Técnica Exclusiva del Creador en Panel Maestro (Priority: P1)

Como Creador / Distribuidor del software, quiero conservar el 100% de las herramientas avanzadas de respaldo 3-2-1, cifrado, simulacros, recuperación, actualizaciones manuales OTA, seguridad 2FA/inactividad/tope EA, contención rápida de incidentes, diagnóstico KRI, verificación Hash-Chain y evidencia forense reunidas en una pestaña exclusiva dentro de `Panel Maestro`, de forma que solo yo pueda acceder a ellas desde mi PC distribuidor o al conectar soporte remoto en el PC de un cliente mediante el atajo secreto + PIN Maestro.

**Why this priority**: Garantiza que ninguna capacidad de resiliencia, cumplimiento o soporte técnico ya construida se pierda, mientras se restringe estrictamente al Creador/soporte.

**Independent Test**: Abrir `Panel Maestro` (ya sea desde el botón visible únicamente cuando `isDistributorDeviceConfigured() == true`, o mediante `Ctrl+Shift+K` + PIN Maestro desde la sesión activa o pantalla de login) y comprobar que muestra dos pestañas: `Oficinas y Licencias` y `Soporte Técnico, Respaldos y Seguridad`, con todas las herramientas técnicas completamente funcionales.

**Acceptance Scenarios**:

1. **Given** la aplicación corre en el equipo del Creador (`isDistributorDeviceConfigured() == true`), **When** hace clic en `Panel Maestro` e ingresa su PIN Maestro, **Then** el diálogo abre con 2 pestañas: `Oficinas y Licencias` y `Soporte Técnico, Respaldos y Seguridad`.
2. **Given** la aplicación corre en el equipo de un cliente (`isDistributorDeviceConfigured() == false`), **When** el cliente usa la aplicación normalmente, **Then** no ve el botón `Panel Maestro` ni ninguna opción técnica; sin embargo, si el Creador presiona `Ctrl+Shift+K` e ingresa su PIN Maestro (en login o ya logueado), **Then** accede a `Panel Maestro` con ambas pestañas para dar soporte.
3. **Given** el Creador abre la pestaña `Soporte Técnico, Respaldos y Seguridad`, **When** utiliza cualquiera de las herramientas (Respaldo Instantáneo, Destino 3-2-1, Respaldo Cifrado/Simulacro/Recuperar, Exportar Copia, Abrir Carpeta, Buscar Actualizaciones OTA, 2FA TOTP, Inactividad, Tope EA, Contención de usuario, KRI, Hash-Chain, Evidencia Forense), **Then** cada operación ejecuta el servicio real correspondiente y registra auditoría cuando aplica.

---

### User Story 3 - Liquidación y Arqueo Simplificado con Acordeones Plegados por Defecto (Priority: P2)

Como dueño o administrador que cierra rutas cada día, quiero que `Liquidación y Arqueo` se vea limpia y directa al entrar, mostrando de inmediato los valores del cuadre y cierre, mientras que las herramientas opcionales (`Conteo de billetes y monedas` y `Descuento a nómina por faltante`) permanecen plegadas por defecto para desplegarse solo si las necesito, y las tablas de `Gastos del Día` e `Historial de Cierres` ocupen menos espacio vertical organizadas en pestañas compactas.

**Why this priority**: Reduce drásticamente la saturación visual de una de las pantallas más usadas diariamente sin perder precisión financiera ni eliminar herramientas útiles cuando se requieren.

**Independent Test**: Abrir `Liquidación y Arqueo` en una jornada abierta y verificar que `Conteo de billetes y monedas (opcional)` inicia contraído (`expanded = false`), que ante un faltante `Descuento a nómina por faltante` aparece contraído por defecto (sin aplicar descuento oculto a menos que el usuario lo despliegue y marque), y que `Gastos del Día` e `Historial de Cierres` están organizados en pestañas compactas debajo del cierre.

**Acceptance Scenarios**:

1. **Given** el administrador entra a `Liquidación y Arqueo`, **When** la pantalla carga por defecto, **Then** el bloque `Conteo de billetes y monedas (opcional)` aparece plegado (`expanded == false`) y puede desplegarse con un clic para sumar billetes/monedas hacia el monto entregado.
2. **Given** existe un faltante en el efectivo entregado en una jornada abierta, **When** se calcula la diferencia negativa, **Then** el acordeón `Descuento a nómina por faltante` se vuelve visible pero plegado por defecto y desmarcado hasta que el usuario decida abrirlo y activarlo explícitamente.
3. **Given** el administrador revisa el detalle inferior de `Liquidación y Arqueo`, **When** cambia entre las pestañas `Gastos Operativos del Día` e `Historial de Liquidaciones Cerradas`, **Then** consulta ambas tablas sin necesidad de hacer scroll vertical excesivo.

---

### Edge Cases

- **Protección automática en segundo plano**: Aunque los controles manuales de respaldo, inactividad y OTA salgan de la vista del cliente, el respaldo automático al cerrar cada liquidación diaria, el monitor de inactividad, la verificación silenciosa de actualizaciones OTA al inicio y la sincronización en la nube DEBEN permanecer 100% activos.
- **Atajo secreto `Ctrl+Shift+K` desde sesión iniciada**: Si `loginView` está visible, `LoginView` maneja `Ctrl+Shift+K`; si ya hay sesión iniciada (`loginView` no visible), la escena principal de `CarteraApplication` intercepta `Ctrl+Shift+K` y abre `VendorLicensingDialog` (evitando doble apertura).
- **Descuento a nómina no silencioso**: Si el administrador ingresa un efectivo menor al esperado (faltante) y NO despliega ni marca el checkbox de descuento a nómina, `closeSettlement` debe recibir `payrollAmount = BigDecimal.ZERO` (nunca aplicar un descuento oculto dentro de un acordeón cerrado).
- **Legibilidad de botones (`UiLabels`)**: Todos los botones en la nueva pestaña `CreatorSupportPane`, en `VendorLicensingDialog`, en `ConfigurationView`, en `ReportsView`, en `AuditView` y en `SettlementManagementView` deben proteger su texto completo con `UiLabels` para evitar truncamientos `...`.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: `TodayCollectionsView` MUST NOT render or expose the legacy `"Sincronizar Móvil"` button (`btnSyncMobile`).
- **FR-002**: `ConfigurationView` MUST remove the entire `"Copia de Seguridad Automática"` action button cluster (`Respaldo Instantáneo`, `Destino 3-2-1`, `Respaldo Cifrado / Simulacro / Recuperar`, `Exportar Copia`, `Abrir Carpeta`, `Panel Comercial`, `Buscar actualizaciones`) and replace it with a calm, read-only status/support card without technical action buttons.
- **FR-003**: `ConfigurationView` MUST remove the `"Seguridad Avanzada (2FA TOTP) y Tope Legal EA (SFC)"` card and MUST remove the `"Contener"` action button from the client users table (retaining only `Editar` and `Activar`/`Desactivar`).
- **FR-004**: `AuditView` MUST hide/remove the `"Exportar Evidencia Forense (.zip)"` and `"Verificar Paquete Forense"` buttons from the client view, retaining search, event table, and `"Ver Detalle"`.
- **FR-005**: `ReportsView` MUST remove the `"Postura de Ciberseguridad y Continuidad (KRI)"` card, `"Exportar Evidencia Forense"`, `"Verificar Integridad Hash-Chain y Partida Doble"`, and technical telemetry summary from the client `Analítica BI y Riesgo` tab, retaining business metrics (`PAR 1/7/30/90`, `Proyección de Flujo de Caja`, `Cosechas Mensuales Vintage`, and `Detector de Anomalías Operativas`).
- **FR-006**: `VendorLicensingDialog` MUST expose a two-tab Creator Console (`Oficinas y Licencias` and `Soporte Técnico, Respaldos y Seguridad`), gated strictly behind PIN Maestro (`promptVendorAccess()`).
- **FR-007**: `CreatorSupportPane` (Tab 2 of `VendorLicensingDialog`) MUST host 100% of the moved technical controls: automatic/manual backups, 3-2-1 external target, encrypted backup/drill/recovery (`RecoveryDialog`), export backup, open DB folder, manual OTA update check, 2FA TOTP setup, inactivity timeout policy, SFC EA% cap, user quick incident containment, KRI security posture dashboard, Hash-Chain integrity check, system telemetry snapshot, and Forensic Evidence `.zip` export & SHA-256 verification.
- **FR-008**: `CarteraApplication` MUST keep the `"Panel Maestro"` top-bar button visible ONLY when `officeLicensingService.isDistributorDeviceConfigured()` is `true`, AND MUST wire the hidden `Ctrl+Shift+K` shortcut in the logged-in workspace scene so the Creator can open `Panel Maestro` during remote client support.
- **FR-009**: `SettlementManagementView` MUST wrap the bill/coin denomination calculator inside a `TitledPane` collapsed by default (`setExpanded(false)`), wrap the payroll deduction panel inside a `TitledPane` collapsed by default (only visible on shortage and never auto-applying deduction unless explicitly checked), and group `Gastos Operativos del Día` and `Historial de Liquidaciones Cerradas` into a compact `TabPane` below the settlement card.
- **FR-010**: All financial calculations in `SettlementManagementView` MUST remain 100% `BigDecimal`, and all background protections (auto-backup on settlement close, inactivity lock, silent OTA check, automatic cloud sync, immutable audit logs) MUST remain active without degradation.

### Key Entities

- **`CreatorSupportServices`**: Immutable Java record bundling the Spring/infrastructure services required exclusively by the Creator's `Soporte Técnico, Respaldos y Seguridad` console tab.
- **`CreatorSupportPane`**: Native JavaFX 21 `ScrollPane` component rendering the 4 technical administration cards exclusively inside `VendorLicensingDialog`.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: 0 technical buttons (backups, 3-2-1, recovery, 2FA, EA cap, containment, forensic ZIP, KRI, Hash-Chain, legacy mobile sync, commercial panel, manual update check) appear in any client-facing Desktop view (`TodayCollectionsView`, `ConfigurationView`, `ReportsView`, `AuditView`).
- **SC-002**: 100% of moved technical capabilities remain accessible and operational inside `VendorLicensingDialog` Tab 2 (`Soporte Técnico, Respaldos y Seguridad`) strictly after PIN Maestro authentication.
- **SC-003**: `SettlementManagementView` opens with both optional accordions (`Conteo de billetes y monedas` and `Descuento a nómina`) collapsed by default and secondary tables organized in compact tabs.
- **SC-004**: Full Desktop Gradle build and automated test suite (`.\gradlew.bat compileJava test --console=plain --no-daemon`) passes 100% including new regression tests verifying client-vs-creator UI boundaries and settlement accordion defaults.

## Assumptions

- Target scope is Kredia Desktop (native JavaFX 21 + Spring Boot 3.4); mobile UI changes (such as `OfficeConfigModal` switch refresh) are outside the scope of Spec 023 and can be handled separately if requested.
- Existing backend services (`DatabaseBackupService`, `OfficeRecoveryService`, `IncidentContainmentService`, `SecurityKriService`, `ForensicEvidenceService`, `ImmutableLedgerService`, `DesktopOtaService`) remain unchanged and fully covered by existing tests (`CyberResilienceTest`, `DatabaseBackupServiceTest`, `DesktopOtaUpdaterTest`, `ImmutableLedgerServiceTest`).
- `ImportMobileSyncDialog.java` stays intact in the codebase for compatibility, simply unreferenced from the client `TodayCollectionsView` UI.
