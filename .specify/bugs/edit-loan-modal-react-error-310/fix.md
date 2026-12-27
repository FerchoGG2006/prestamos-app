# Bug Fix: Error de interfaz `Minified React error #310` al abrir `EditLoanModal`

- **Slug**: edit-loan-modal-react-error-310
- **Fixed**: 2026-12-27
- **Assessment**: ./assessment.md
- **Status**: applied

## Summary

Se movió `useMemo` (`reschedulePreview`) antes del retorno condicional `if (!customer || !loan) return null;` en `EditLoanModal.tsx`, eliminando el `Minified React error #310` al abrir "Editar crédito" o "Reprogramar fechas", y se añadió un verificador AST permanente para los 31 archivos `.tsx` de Móvil.

## Changes

| File | Change | Notes |
|------|--------|-------|
| `mobile/src/presentation/components/EditLoanModal.tsx` | modified | Reubicado `useMemo` (`reschedulePreview`) encima de `if (!customer || !loan) return null;` con guarda `!loan` interna y dependencia `loan?.frequency`. |
| `mobile/scripts/test-react-hooks-order.cjs` | added test | Verificador AST estático que valida 0 hooks condicionales o post-return en todos los componentes `.tsx` de Móvil. |
| `mobile/scripts/test-finance.cjs` | modified | Registra `test-react-hooks-order.cjs` en la suite principal de regresión. |
| `mobile/src/presentation/utils/appUpdates.ts` | modified | Bump de versión `OTA_PATCH_VERSION` `1.2.46` → `1.2.47` (`2026-12-27`). |

## Tests Added or Updated

- `mobile/scripts/test-react-hooks-order.cjs` — escaneo AST de 31 archivos `.tsx` garantizando 0 violaciones de Rules of Hooks (React #310).

## Local Verification

- `cd mobile; npm run test:finance` → `test-react-hooks-order.cjs: ALL PASSED (31 TSX files verified, 0 hook violations)` + todas las suites financieras aprobadas.
- `cd mobile; npm run typecheck` → 0 errores TypeScript.

## Deviations from Assessment

Ninguna.
