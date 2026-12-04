# Guía de Continuidad Operativa, Respaldos 3-2-1 y Simulacros — Kredia Desktop

**Versión:** 1.0  
**Alineación:** ISO 22301 (Continuidad del Negocio) · Regla de Respaldo **3-2-1** · Ley 1581 de 2012 (Protección de Datos Personales).

---

## 1. ¿Qué es la Regla 3-2-1 aplicada a tu oficina Kredia?

Para resistir daños de disco, robo del computador o un ataque de ransomware sin perder la cartera:

1. **3 copias** de tus datos:
   - **Copia 1 (Producción):** base activa `%USERPROFILE%\.sistema-cartera\cartera.db`.
   - **Copia 2 (Local automática):** snapshots verificados en `%USERPROFILE%\.sistema-cartera\backups\` (se generan automáticamente tras cada cierre de liquidación diaria; se conservan hasta 30).
   - **Copia 3 (Externa / fuera de la carpeta activa):** réplica automática en una unidad USB dedicada, disco externo o carpeta sincronizada (OneDrive / Google Drive) + exportaciones semanales **cifradas** `.kredia-backup`.
2. **2 medios distintos:** disco interno del PC + unidad externa USB/disco o nube.
3. **1 copia fuera del sitio / desconectada (inmune a ransomware):** una memoria USB guardada fuera de la oficina o un paquete **cifrado `.kredia-backup`** subido a nube.

---

## 2. Cómo configurar el destino secundario 3-2-1 en Kredia (2 minutos)

1. Conecta una memoria USB dedicada o elige una carpeta sincronizada fuera de `%USERPROFILE%\.sistema-cartera\`.
2. En Kredia Desktop ve a **Configuración → Copia de Seguridad Automática**.
3. Haz clic en **`Destino 3-2-1 (USB/Externo)`** y selecciona la carpeta externa.
4. Kredia validará que no sea la misma carpeta de la base activa, replicará inmediatamente el respaldo más reciente y a partir de ese momento **replicará automáticamente** cada copia nueva tras cada liquidación diaria.
5. **Tolerancia a fallos:** si un día olvidas conectar la USB, el cierre diario y el respaldo local **no se interrumpen**; Kredia mostrará una advertencia clara en **Configuración** y en el tablero **KRI de Ciberseguridad** hasta que vuelvas a conectar la unidad.

---

## 3. Respaldos Cifrados `.kredia-backup` (Obligatorio para USB o Nube)

Los archivos `.db` o `.zip` planos contienen datos personales de clientes (cédulas, teléfonos, direcciones y adjuntos). Para transportar copias fuera de la oficina o subirlas a la nube **usa siempre el formato cifrado**:

1. Ve a **Configuración → `Respaldo Cifrado / Simulacro / Recuperar`**.
2. Haz clic en **`Exportar Cifrado (.kredia-backup)`**.
3. Define una contraseña robusta (**mínimo 8 caracteres**; recomendado 12+ combinando letras, números y símbolos).
4. Kredia consolida la base SQLite verificada + todos los adjuntos validados por `SHA-256` y los cifra con **AES-256-GCM + PBKDF2-HMAC-SHA256 (210.000 iteraciones)**.
5. **Custodia de la contraseña:** guarda la contraseña en un gestor de contraseñas o sobre sellado **separado** de la USB. Sin la contraseña es matemáticamente imposible descifrar el archivo; cualquier alteración de 1 byte es detectada y rechazada automáticamente.

---

## 4. Simulacro Mensual de Restauración (Sin Riesgo para la Oficina)

Un respaldo que nunca se prueba puede fallar el día que más se necesita. Al menos **1 vez al mes**:

1. Abre **Configuración → `Respaldo Cifrado / Simulacro / Recuperar`**.
2. Haz clic en **`Simulacro de Restauración`**.
3. Selecciona tu archivo `.kredia-backup` (o `.zip`/`.db` legado) e ingresa su contraseña si está cifrado.
4. Kredia desempaqueta en una carpeta temporal aislada, verifica `PRAGMA integrity_check`, `PRAGMA foreign_key_check`, versión de esquema Flyway y el `SHA-256` de cada adjunto, borra el temporal y muestra el resumen de clientes, créditos, pagos y liquidaciones recuperables.
5. El resultado queda registrado en **Auditoría** (`SIMULACRO_RECUPERACION`) y actualiza automáticamente el indicador de simulacro en el tablero **KRI**.

---

## 5. Recuperación ante Desastre (RTO / RPO Objetivo)

| Métrica | Objetivo en Kredia | Cómo se cumple |
|---|---|---|
| **RPO** (Pérdida máxima de datos) | **< 24 horas** (o minutos con sincronización nube activa) | Respaldo local automático en cada cierre + réplica 3-2-1 + sincronización Supabase. |
| **RTO** (Tiempo de recuperación operativa) | **< 30 minutos** en equipo limpio | Instalación `.exe` sin dependencias + `Recuperar en Carpeta Nueva` en modo seguro *read-only* para validación antes de operar. |

### Pasos para recuperar en un equipo nuevo
1. Instala Kredia Desktop en el equipo limpio usando el instalador oficial `.exe`.
2. Abre **Configuración → `Respaldo Cifrado / Simulacro / Recuperar` → `Recuperar en Carpeta Nueva`**.
3. Selecciona el `.kredia-backup` más reciente, ingresa la contraseña, elige carpeta destino y escribe el motivo.
4. Kredia creará la oficina recuperada en **modo consulta seguro** (no sobreescribe Supabase) y te entregará el comando `SistemaCartera.exe --office-dir="..."` para inspeccionar y validar la información antes de restablecer la operación normal.
