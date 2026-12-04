## Resumen del Cambio

<!-- Describe brevemente qué cambia este PR y por qué. -->

- **Spec / Bug Kit referencia:** `specs/NNN-...` o `.specify/bugs/...`
- **Módulos afectados:** [ ] `desktop` [ ] `mobile` [ ] `supabase` [ ] `docs` [ ] `.github`

---

## Checklist de Constitución y Calidad (Obligatorio)

- [ ] **UI Nativa JavaFX 21**: Ningún cambio en `desktop/` usa WebView, React, Electron o HTML como interfaz de usuario.
- [ ] **Exactitud Financiera**: Todo cálculo monetario usa `BigDecimal` (Desktop) o aritmética entera exacta (Móvil); cero `double`/`float`.
- [ ] **Inmutabilidad y Auditoría**: Operaciones financieras y de seguridad registran auditoría (`audit_log`); las liquidaciones cerradas permanecen inmutables.
- [ ] **Seguridad y Privacidad (Ley 1581)**: Sin contraseñas en texto plano, sin PII en telemetría/logs, sin secretos hardcodeados y sin políticas SQL `USING (true)`.
- [ ] **Verificación Local**:
  - [ ] `desktop`: `.\gradlew.bat compileJava test --console=plain --no-daemon` en verde.
  - [ ] `mobile`: `npm run typecheck` y `npm run test:finance` en verde.
- [ ] **Documentación y Spec Kit**: Tareas marcadas y documentación operativa actualizada si aplica.
