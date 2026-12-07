-- =========================================================================
-- MIGRACIÓN: UPSERT IDEMPOTENTE CON INMUTABILIDAD ESTRICTA DE LIQUIDACIONES
-- =========================================================================
-- Bugfix: mobile-settlement-sync-immutable-trigger
--
-- Garantiza simultáneamente:
--   1. Inmutabilidad estricta: DELETE o cualquier UPDATE que altere estado,
--      oficina, ruta, fecha o cualquier cifra financiera de una liquidación
--      `SETTLED` SIEMPRE lanza ERRCODE 42501 (IMMUTABLE_SETTLEMENT_VIOLATION).
--   2. Resiliencia en sincronización: si un dispositivo móvil con caché previa
--      re-envía un lote `UPSERT` que incluye filas `SETTLED` ya existentes sin
--      ninguna alteración financiera, el trigger omite el UPDATE silenciosamente
--      (RETURN NULL) sin modificar un solo byte ni abortar la subida de nuevas
--      liquidaciones ni de `cash_movements`.
-- =========================================================================

CREATE OR REPLACE FUNCTION private.prevent_settled_daily_settlement_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = ''
AS $$
BEGIN
  IF OLD.status = 'SETTLED' AND current_setting('kredia.allow_settlement_admin_fix', true) IS DISTINCT FROM 'true' THEN
    IF TG_OP = 'DELETE' THEN
      RAISE EXCEPTION 'IMMUTABLE_SETTLEMENT_VIOLATION: Las liquidaciones diarias cerradas son inmutables.'
        USING ERRCODE = '42501';
    END IF;

    IF TG_OP = 'UPDATE' THEN
      IF NEW.office_id IS DISTINCT FROM OLD.office_id
         OR NEW.status IS DISTINCT FROM OLD.status
         OR NEW.settlement_date IS DISTINCT FROM OLD.settlement_date
         OR COALESCE(NEW.route_id, '') IS DISTINCT FROM COALESCE(OLD.route_id, '')
         OR COALESCE(NULLIF(NEW.payload->>'actualCollection', '')::numeric, 0)
              IS DISTINCT FROM COALESCE(NULLIF(OLD.payload->>'actualCollection', '')::numeric, 0)
         OR COALESCE(NULLIF(NEW.payload->>'expectedCollection', '')::numeric, 0)
              IS DISTINCT FROM COALESCE(NULLIF(OLD.payload->>'expectedCollection', '')::numeric, 0)
         OR COALESCE(NULLIF(NEW.payload->>'cashHandedOver', '')::numeric, 0)
              IS DISTINCT FROM COALESCE(NULLIF(OLD.payload->>'cashHandedOver', '')::numeric, 0)
         OR COALESCE(NULLIF(NEW.payload->>'cashDifference', '')::numeric, 0)
              IS DISTINCT FROM COALESCE(NULLIF(OLD.payload->>'cashDifference', '')::numeric, 0)
         OR COALESCE(NULLIF(NEW.payload->>'withdrawnToOffice', '')::numeric, 0)
              IS DISTINCT FROM COALESCE(NULLIF(OLD.payload->>'withdrawnToOffice', '')::numeric, 0)
      THEN
        RAISE EXCEPTION 'IMMUTABLE_SETTLEMENT_VIOLATION: Las liquidaciones diarias cerradas son inmutables.'
          USING ERRCODE = '42501';
      END IF;

      -- Re-envío idempotente de fila ya sellada sin alteración: omitir sin mutar ni tumbar el lote
      RETURN NULL;
    END IF;
  END IF;

  IF TG_OP = 'DELETE' THEN
    RETURN OLD;
  END IF;
  RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION private.prevent_settled_daily_settlement_mutation() FROM PUBLIC, anon, authenticated;
