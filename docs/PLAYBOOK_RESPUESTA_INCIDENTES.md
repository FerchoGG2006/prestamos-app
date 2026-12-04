# Playbook Operativo de Respuesta ante Incidentes de Ciberseguridad — Kredia (Colombia)

**Versión:** 1.0  
**Alcance:** Oficinas operadoras de cartera con **Kredia Desktop** (Windows JavaFX + SQLite) y **Kredia Móvil** (cobradores en ruta + Supabase).  
**Marco de referencia:** NIST SP 800-61 r2, ISO 22301, Ley 1273 de 2009 (Delitos Informáticos), Ley 1581 de 2012 (Protección de Datos Personales — Habeas Data) y lineamientos ColCERT / SIC.

> **Regla de oro:** Ante cualquier incidente de seguridad, ejecute primero **Contener (en < 5 minutos)**, luego **Preservar Evidencia**, después **Recuperar** y finalmente **Reportar y Documentar Lecciones Aprendidas**. Nunca borre bases de datos ni sobrescriba archivos antes de exportar evidencia forense.

---

## 1. Ruta Rápida de Respuesta (4 Fases)

```text
[1. REPORTAR]  ->  [2. CONTENER <5 min]  ->  [3. PRESERVAR Y RECUPERAR]  ->  [4. NOTIFICAR Y APRENDER]
Aviso inmediato    Revocar accesos/LAN       Exportar evidencia SHA-256      SIC/CAI Virtual si aplica
al Administrador   y aislar equipo           Restaurar desde copia 3-2-1     Actualizar controles
```

---

## 2. Escenarios Críticos y Pasos en Menos de 5 Minutos

### Escenario A: Robo, pérdida o retención indebida del celular de un cobrador
1. **Abrir Kredia Desktop** con cuenta de `ADMIN` o `SUPERVISOR`.
2. Ir a **Configuración → Usuarios y Credenciales**, localizar la cuenta del cobrador y hacer clic en **`Contener`**.
3. En el diálogo de **Contención Rápida**:
   - Ingresar motivo auditable (ej.: *"Robo de teléfono de ruta Norte — bloqueo preventivo"*).
   - Mantener marcado **Desactivar cuenta inmediatamente**.
   - Mantener marcado **Revocar emparejamientos LAN locales y sesiones en nube**.
   - Opcionalmente rotar la contraseña para cuando se asigne un nuevo equipo.
4. **Si el equipo tenía sesión móvil abierta:** desde Google Find My Device / Apple Buscar, ejecutar **bloqueo y borrado remoto** del dispositivo.
5. **Preservar evidencia:** ir a **Informes y Auditoría → Auditoría → Exportar Evidencia Forense (`.zip`)** cubriendo al menos las últimas 48 horas.
6. **Validar cartera de la ruta:** revisar en **Informes y Auditoría → BI y Riesgo** las alertas antifraude (cobros fuera de horario o anulaciones inusuales) y cuadrar la liquidación del día.

---

### Escenario B: Sospecha de Ransomware, virus o cifrado anómalo en el PC de la oficina
1. **Aislar inmediatamente (minuto 0–1):**
   - **Desconectar cable de red / apagar Wi-Fi** del equipo afectado para frenar propagación en la red local.
   - **Desconectar físicamente** cualquier memoria USB o disco externo que NO esté infectado (para proteger la copia 3-2-1).
   - **NO pagar rescate** y **NO reiniciar repetidamente** ni ejecutar herramientas destructivas sobre el disco comprometido.
2. **Evaluar daño y preservar:**
   - Fotografiar mensajes o extensiones alteradas en pantalla.
   - Verificar desde un equipo limpio la integridad de la última copia en la unidad externa 3-2-1 (`.kredia-backup` o `.db`).
3. **Recuperar en un equipo limpio:**
   - Instalar **Kredia Desktop** limpio en un PC verificado y actualizado.
   - Ejecutar **Configuración → Respaldo Cifrado / Simulacro / Recuperar → Simulacro de Restauración** sobre la copia externa para confirmar `PRAGMA integrity_check = ok` y conteo de clientes/créditos/pagos.
   - Recuperar la oficina y verificar la cadena criptográfica del libro mayor en **Informes y Auditoría → Verificar Integridad Hash-Chain y Partida Doble**.
   - Cambiar **todas** las contraseñas de Administrador, Supervisor, Cobradores y PIN LAN.
4. **Reportar** según la Sección 3 si hubo afectación o exfiltración de datos personales de clientes.

---

### Escenario C: Sospecha de acceso no autorizado o fraude interno (cobrador/tercero)
1. **Contener sin destruir rastro:** usar el botón **`Contener`** sobre la cuenta sospechosa en **Configuración → Usuarios** (nunca eliminar el usuario ni editar la base manualmente).
2. **Ejecutar auditoría forense inmediata:**
   - Ir a **Informes y Auditoría → BI y Riesgo → Verificar Integridad Hash-Chain y Partida Doble**.
   - Revisar la tabla **Detector de Anomalías y Antifraude Operativo** (reversos reiterados, cobros fuera de horario, gastos atípicos, descuadres de arqueo).
   - Generar el **Paquete de Evidencia Forense (`.zip`)** desde **Auditoría → Exportar Evidencia Forense** e indicar el motivo formal.
3. **Custodiar el paquete forense:** guardar el `.zip` y anotar su **`bundleRootHash` SHA-256** en medio externo de solo lectura. Cualquier auditor externo puede comprobar posteriormente con **`Verificar Paquete Forense`** que la evidencia no fue manipulada.
4. **Activar 2FA TOTP** en todas las cuentas de Administrador y habilitar el **bloqueo automático por inactividad** (recomendado: 15 minutos).

---

### Escenario D: Fallo físico de disco o corrupción de SQLite local
1. Cerrar Kredia Desktop y **copiar intacta** la carpeta `%USERPROFILE%\.sistema-cartera\` antes de realizar diagnósticos.
2. Ubicar la copia más reciente verificada en `%USERPROFILE%\.sistema-cartera\backups\` o en el destino externo **3-2-1**.
3. Ejecutar **Simulacro de Restauración** y luego **Recuperar en Carpeta Nueva** (inicia en modo seguro *read-only* de nube para revisar los datos antes de promover la oficina a producción).

---

## 3. Ruta Normativa y Canales Oficiales en Colombia

| Situación | Normativa Aplicable | Canal / Autoridad en Colombia | Plazo y Evidencia Clave |
|---|---|---|---|
| **Fuga, robo o compromiso de datos personales de clientes** (cédulas, teléfonos, direcciones, fotos) | **Ley 1581 de 2012** y Circular Externa SIC (Registro Nacional de Bases de Datos — RNBD) | **Superintendencia de Industria y Comercio (SIC)** — Portal RNBD / Delegatura para la Protección de Datos Personales | Reportar incidentes de seguridad dentro de los **15 días hábiles** siguientes a su detección cuando aplique obligación RNBD, adjuntando inventario afectado y acciones de contención. |
| **Acceso abusivo, hurto por medios informáticos, daño informático o suplantación** | **Ley 1273 de 2009** (Arts. 269A–269J del Código Penal) | **CAI Virtual — Policía Nacional de Colombia** (`caivirtual.policia.gov.co`) y **Fiscalía General de la Nación** | Preservar **Paquete de Evidencia Forense `.zip`** + `manifest-sha256.json` + cadena de custodia sin alterar fechas ni archivos originales. |
| **Campañas activas de phishing / ransomware / alertas técnicas** | **CONPES 3995 de 2020** (Política Nacional de Confianza y Seguridad Digital) | **ColCERT** (Grupo de Respuesta a Emergencias Cibernéticas de Colombia — `colcert.gov.co`) | Consultar boletines de alerta y compartir indicadores técnicos (sin datos personales de clientes). |

> **Separación de responsabilidades:** Conforme a [`docs/TITULARIDAD_LEGAL_Y_LICENCIAMIENTO_COLOMBIA.md`](TITULARIDAD_LEGAL_Y_LICENCIAMIENTO_COLOMBIA.md), cada oficina operadora actúa como **Responsable del Tratamiento** de los datos de sus clientes; Kredia provee las herramientas técnicas de contención, cifrado, auditoría, derechos ARCO y exportación forense.

---

## 4. Plantilla de Lecciones Aprendidas Post-Incidente

Registrar este cierre dentro de las **72 horas** posteriores a la normalización del servicio:

```markdown
- ID / Fecha del incidente:
- Escenario (Robo equipo / Ransomware / Acceso no autorizado / Fallo disco):
- Detección (quién / qué KRI o alerta antifraude lo detectó):
- Tiempo de contención (minutos transcurridos desde detección):
- Evidencia forense generada (archivo + bundleRootHash SHA-256):
- Impacto financiero / afectación de datos personales (Ley 1581):
- Causa raíz identificada:
- Acciones correctivas permanentes (ej. activar 2FA, ajustar timeout, conectar USB 3-2-1):
- Fecha de verificación / próximo simulacro de restauración:
```
