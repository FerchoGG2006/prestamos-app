# Bug Assessment: Error de interfaz `Minified React error #310` al abrir `EditLoanModal`

- **Slug**: edit-loan-modal-react-error-310
- **Created**: 2026-12-27
- **Source**: Captura directa del usuario en iPhone (`web 1.2.46`, 9:57 AM): pantalla de recuperación `"Novedad en la Interfaz"` con `Error: Minified React error #310`.
- **Verdict**: valid
- **Severity**: high

## Report (verbatim or summarized)

> "resuélveme lo de la primera captura" (captura de error en iPhone: `Error: Minified React error #310` — `"Rendered more hooks than during the previous render"`).

## Symptom

Al abrir el modal de edición de crédito sin abonos o reprogramación de fechas (`EditLoanModal`), la aplicación móvil/web lanza `Minified React error #310` y dispara el `ErrorBoundary` (`Novedad en la Interfaz`), impidiendo editar el crédito o reprogramar fechas de cuotas.

## Reproduction

1. Abrir la app móvil/web (`App.tsx` mantiene montado `<EditLoanModal visible={false} customer={null} loan={null} ... />`).
2. Abrir un cliente y seleccionar **"Reprogramar fechas"** o **"Editar crédito"** (`customer` y `loan` pasan de `null` a objetos válidos).
3. En el render previo (`!customer || !loan`), `EditLoanModal` retornaba `null` en la línea `153` antes de ejecutar `useMemo` (línea `178`).
4. En el nuevo render (`customer && loan`), React ejecuta un hook adicional (`useMemo` en la línea `178`), rompiendo las Rules of Hooks y lanzando `React error #310`.

## Suspected Code Paths

- `mobile/src/presentation/components/EditLoanModal.tsx:153,178-190` — `const reschedulePreview = useMemo(...)` declarado después del retorno condicional `if (!customer || !loan) return null;`.
- Escaneo AST completo de todos los archivos `.tsx` en `mobile/App.tsx` y `mobile/src/presentation/**`: confirma que `EditLoanModal.tsx:178` es la **única** violación de orden de hooks en toda la aplicación móvil.

## Root Cause Hypothesis

**Confianza: alta (100% confirmada por análisis AST y lectura directa).**
`EditLoanModal` llama a `useMemo` después de un `return null` temprano (`if (!customer || !loan) return null;`), causando que el número de hooks varíe entre el estado cerrado (`loan = null`) y el estado abierto (`loan != null`).

## Proposed Remediation

**Preferred**:
1. Mover `const reschedulePreview = useMemo(...)` encima de `if (!customer || !loan) return null;` en `mobile/src/presentation/components/EditLoanModal.tsx`, protegiendo internamente `!loan || mode === 'EDIT_UNPAID' || !/^\d{4}-\d{2}-\d{2}$/.test(targetDateStr)` y usando `loan?.frequency` en el arreglo de dependencias.
2. Agregar un verificador AST (`mobile/scripts/test-react-hooks-order.cjs`) ejecutado dentro de `npm run test:finance` que valide en cada corrida de pruebas que ningún componente `.tsx` en `mobile/App.tsx` o `mobile/src/presentation/**` invoque hooks condicionalmente o después de un `return`.
3. Publicar `Mobile 1.2.47` en Web/iPhone PWA (`https://cartera-movil.expo.app`) y Android EAS OTA (`preview` y `production`).

**Files likely to change**:
- `mobile/src/presentation/components/EditLoanModal.tsx`
- `mobile/src/presentation/utils/appUpdates.ts`
- `mobile/scripts/test-react-hooks-order.cjs`
- `mobile/scripts/test-finance.cjs`

**Tests to add or update**:
- `mobile/scripts/test-react-hooks-order.cjs` — escaneo AST estático de todos los componentes `.tsx` de Móvil garantizando 0 violaciones de Rules of Hooks (React #310).

## Risks & Considerations

- Cambio estrictamente acotado a orden de hooks en UI; cero impacto en lógica contable, persistencia o sincronización.
