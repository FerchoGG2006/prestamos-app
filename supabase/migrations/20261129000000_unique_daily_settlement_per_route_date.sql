-- =========================================================================
-- MIGRACIÓN: INMUTABILIDAD Y UNICIDAD DE LIQUIDACIÓN DIARIA POR RUTA Y FECHA
-- =========================================================================
-- 1. Limpia liquidaciones SETTLED duplicadas para la misma
--    (office_id, route_id, settlement_date), conservando exactamente 1 cierre
--    canónico (el primero sellado cronológicamente).
-- 2. Crea índice único parcial `uq_daily_settlements_office_route_date` para
--    impedir duplicados a nivel de motor PostgreSQL.
-- 3. Instala trigger BEFORE INSERT idempotente para descartar silenciosamente
--    (RETURN NULL) re-inserciones de dispositivos con caché antigua sin
--    interrumpir la sincronización del resto de la cartera.
-- =========================================================================

-- 1. Deduplicar cierres SETTLED repetidos (conserva el primer cierre válido por oficina + ruta + fecha)
WITH ranked AS (
  SELECT
    id,
    ROW_NUMBER() OVER (
      PARTITION BY office_id, COALESCE(route_id, ''), settlement_date
      ORDER BY settled_at ASC NULLS LAST, id ASC
    ) AS rn
  FROM public.daily_settlements
  WHERE status = 'SETTLED'
)
DELETE FROM public.daily_settlements ds
USING ranked r
WHERE ds.id = r.id
  AND r.rn > 1;

-- 2. Índice único parcial: máximo 1 liquidación SETTLED por oficina + ruta + fecha
CREATE UNIQUE INDEX IF NOT EXISTS uq_daily_settlements_office_route_date
  ON public.daily_settlements (office_id, COALESCE(route_id, ''), settlement_date)
  WHERE status = 'SETTLED';

-- 3. Trigger BEFORE INSERT idempotente para proteger dispositivos con caché vieja
CREATE OR REPLACE FUNCTION private.prevent_duplicate_daily_settlement()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
BEGIN
  IF NEW.status = 'SETTLED'
     AND EXISTS (
       SELECT 1
       FROM public.daily_settlements existing
       WHERE existing.office_id = NEW.office_id
         AND COALESCE(existing.route_id, '') = COALESCE(NEW.route_id, '')
         AND existing.settlement_date = NEW.settlement_date
         AND existing.status = 'SETTLED'
         AND existing.id <> NEW.id
     )
  THEN
    RETURN NULL;
  END IF;
  RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION private.prevent_duplicate_daily_settlement() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_prevent_duplicate_daily_settlement ON public.daily_settlements;
CREATE TRIGGER trg_prevent_duplicate_daily_settlement
  BEFORE INSERT ON public.daily_settlements
  FOR EACH ROW
  EXECUTE FUNCTION private.prevent_duplicate_daily_settlement();
