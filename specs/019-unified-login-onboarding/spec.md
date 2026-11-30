# Feature Specification: Login Unificado y Activación Controlada (Desktop + Móvil)

**Feature Branch**: `019-unified-login-onboarding`  
**Created**: 2026-11-29  
**Status**: Approved (definido mediante entrevista `/grill-me`)  
**Platforms**: Kredia Desktop (JavaFX 21 + Spring Boot 3.4) y Kredia Móvil (Expo / React Native / Web)

---

## 1. Problema y Objetivo

Actualmente las pantallas de inicio de sesión en Desktop y Móvil presentan asimetrías operativas y elementos que confunden a oficinas compradoras:
- En Desktop (`LoginView.java`), el botón `"Acceso distribuidor"` es visible públicamente para cualquier cliente, y faltan comodidades básicas que ya existen en Móvil (ver/ocultar contraseña y recordar credenciales en el equipo).
- En Móvil (`LoginView.tsx`), sigue visible en el login el botón heredado `"Configurar oficina y rutas (Requiere clave Admin)"` aunque la gestión de oficina ya vive dentro de Configuración tras iniciar sesión.
- En ambas plataformas falta un flujo claro para:
  1. Orientar a cobradores y administradores que olvidan su contraseña.
  2. Canalizar oficinas interesadas hacia el distribuidor oficial por WhatsApp (`+57 300 539 0069`) manteniendo la creación de oficinas 100% controlada.
  3. Recibir con un banner de bienvenida opcional (no bloqueante) al administrador de una oficina recién creada para personalizar su contraseña temporal y rutas.

---

## 2. Requisitos Funcionales (RF)

### RF-01: Creación de oficinas controlada + activación directa por credenciales
- La creación de oficinas permanece controlada exclusivamente por el distribuidor desde `VendorLicensingDialog` (sin autorregistro público).
- Al abrir Kredia Desktop o Móvil en un dispositivo nuevo, el usuario inicia sesión directamente con **Usuario y Contraseña** (sin pantalla obligatoria de código de activación); la app detecta y vincula automáticamente su oficina desde Supabase.

### RF-02: Acceso de distribuidor oculto en Desktop
- Se elimina el botón visible `"Acceso distribuidor"` de `LoginView.java`.
- El Panel Comercial de Distribuidor (`VendorLicensingDialog`) solo se abre desde el login mediante:
  - Atajo de teclado **`Ctrl + Shift + K`**, o
  - **5 clics rápidos consecutivos** sobre el logotipo de Kredia (ventana de 2.5 segundos entre clics).
- Sigue protegido por el PIN maestro del distribuidor.

### RF-03: Paridad de campos en Desktop (ver/ocultar contraseña y recordar credenciales)
- Se conserva exactamente el diseño visual actual en Desktop y Móvil.
- En Desktop `LoginView.java` se añaden:
  - Botón para **mostrar/ocultar contraseña** sincronizado entre `PasswordField` y `TextField`.
  - Casilla **"Recordar contraseña en este equipo"** respaldada por almacenamiento local cifrado (`AES-256-GCM` en archivo local de usuario, nunca en texto plano ni sincronizado a la nube). Si el usuario desmarca la casilla, el almacenamiento recordado se elimina al iniciar sesión.

### RF-04: Enlaces secundarios limpios y soporte por WhatsApp (`+57 300 539 0069`)
- Tanto en Desktop como en Móvil, debajo de la tarjeta de ingreso se muestran únicamente dos enlaces discretos:
  1. **`¿Olvidaste tu contraseña?`**: muestra un cuadro claro indicando que los cobradores deben solicitar el restablecimiento a su Administrador de oficina y que los Administradores pueden escribir al soporte oficial por WhatsApp (`+57 300 539 0069`) con botón directo.
  2. **`¿Quieres Kredia para tu oficina? Solicitar acceso por WhatsApp`**: abre WhatsApp (`https://wa.me/573005390069?text=...`) con mensaje comercial prellenado.
- En Móvil `LoginView.tsx`, se retira el botón heredado `"Configurar oficina y rutas (Requiere clave Admin)"` de la pantalla de login (mantiene intacto el respaldo preventivo solo si existen datos legacy sin vincular).

### RF-05: Banner opcional de bienvenida en primer ingreso de oficina nueva
- Cuando un usuario con rol `ADMIN` inicia sesión en una oficina nueva sin clientes registrados (`0` clientes) y no ha descartado el aviso:
  - **Desktop (`DashboardView`)**: muestra un banner descartable en la parte superior del Panel Principal con accesos rápidos a **Configuración** ("Cambiar clave y configurar rutas") y **Clientes** ("Registrar primer cliente"), además de `"Ocultar aviso"` (persistido en `system_settings`).
  - **Móvil (`App.tsx`)**: muestra un banner descartable en la pantalla inicial del Administrador con acceso rápido a `openOfficeConfig('RUTAS')` ("Configurar rutas y claves") y botón `"Ocultar"` (persistido en `safeStorage` por `officeId`).
- El banner nunca bloquea la operación normal y desaparece automáticamente al registrar el primer cliente o al pulsar ocultar.

---

## 3. Criterios de Éxito Medibles

- **SC-01**: En Desktop `LoginView`, no existe ningún botón visible `"Acceso distribuidor"`; el panel abre con `Ctrl+Shift+K` o 5 clics en el logo.
- **SC-02**: En Desktop `LoginView`, las credenciales recordadas se cifran en disco (el archivo no contiene la contraseña en texto claro) y se restauran correctamente al reiniciar o cerrar sesión.
- **SC-03**: En Móvil `LoginView`, el botón `"Configurar oficina y rutas (Requiere clave Admin)"` ya no aparece en el login; ambos enlaces (`¿Olvidaste tu contraseña?` y `Solicitar acceso por WhatsApp`) apuntan a `573005390069`.
- **SC-04**: El banner de bienvenida aparece únicamente para `ADMIN` en oficinas con `0` clientes y desaparece al descartarlo o al existir clientes.
- **SC-05**: Cero regresiones financieras o de sincronización; 100% de pruebas Desktop (`gradlew test`) y validación TypeScript + pruebas Móvil en verde.
