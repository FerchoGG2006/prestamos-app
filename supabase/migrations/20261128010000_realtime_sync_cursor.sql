-- =========================================================================
-- MIGRACIÓN 018: CURSOR EN TIEMPO REAL POR OFICINA (offices.sync_version)
-- =========================================================================
-- 1. Agrega sync_version BIGINT a public.offices.
-- 2. Incrementa sync_version automáticamente (1 sola vez por sentencia usando
--    statement-level transition tables) ante cualquier cambio en políticas,
--    usuarios, rutas, clientes, créditos, cuotas, pagos, renovaciones, caja,
--    liquidaciones o lápidas de borrado.
-- 3. Expone RPC ultrarrápida public.get_office_sync_version() (~40 bytes)
--    para detección en 2–4 segundos entre Desktop y Móvil sin descargas vacías.
-- =========================================================================

ALTER TABLE public.offices
  ADD COLUMN IF NOT EXISTS sync_version BIGINT NOT NULL DEFAULT 1;

-- 1. Trigger BEFORE UPDATE en public.offices (evita recursión y sube versión en sitio)
CREATE OR REPLACE FUNCTION private.bump_self_office_sync_version()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = ''
AS $$
BEGIN
  IF NEW.sync_version IS NOT DISTINCT FROM OLD.sync_version THEN
    NEW.sync_version := COALESCE(OLD.sync_version, 1) + 1;
  END IF;
  RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION private.bump_self_office_sync_version() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_offices_bump_sync_version ON public.offices;
CREATE TRIGGER trg_offices_bump_sync_version
  BEFORE UPDATE ON public.offices
  FOR EACH ROW
  EXECUTE FUNCTION private.bump_self_office_sync_version();

-- 2. Funciones statement-level para tablas hijas (1 solo UPDATE por lote, aunque el lote tenga 200 filas)
CREATE OR REPLACE FUNCTION private.bump_office_sync_version_on_new()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
BEGIN
  UPDATE public.offices
  SET sync_version = COALESCE(sync_version, 1) + 1,
      updated_at = NOW()
  WHERE id IN (
    SELECT DISTINCT office_id
    FROM changed_rows
    WHERE office_id IS NOT NULL
  );
  RETURN NULL;
END;
$$;

CREATE OR REPLACE FUNCTION private.bump_office_sync_version_on_old()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
BEGIN
  UPDATE public.offices
  SET sync_version = COALESCE(sync_version, 1) + 1,
      updated_at = NOW()
  WHERE id IN (
    SELECT DISTINCT office_id
    FROM changed_rows
    WHERE office_id IS NOT NULL
  );
  RETURN NULL;
END;
$$;

REVOKE EXECUTE ON FUNCTION private.bump_office_sync_version_on_new() FROM PUBLIC, anon, authenticated;
REVOKE EXECUTE ON FUNCTION private.bump_office_sync_version_on_old() FROM PUBLIC, anon, authenticated;

DO $$
DECLARE
  t TEXT;
BEGIN
  FOREACH t IN ARRAY ARRAY[
    'users', 'routes', 'customers', 'loans', 'installments',
    'payments', 'renewals', 'cash_movements', 'daily_settlements', 'deleted_entities'
  ]
  LOOP
    EXECUTE format('DROP TRIGGER IF EXISTS trg_%I_bump_sync_ins ON public.%I', t, t);
    EXECUTE format('DROP TRIGGER IF EXISTS trg_%I_bump_sync_upd ON public.%I', t, t);
    EXECUTE format('DROP TRIGGER IF EXISTS trg_%I_bump_sync_del ON public.%I', t, t);

    EXECUTE format(
      'CREATE TRIGGER trg_%I_bump_sync_ins AFTER INSERT ON public.%I REFERENCING NEW TABLE AS changed_rows FOR EACH STATEMENT EXECUTE FUNCTION private.bump_office_sync_version_on_new()',
      t, t
    );
    EXECUTE format(
      'CREATE TRIGGER trg_%I_bump_sync_upd AFTER UPDATE ON public.%I REFERENCING NEW TABLE AS changed_rows FOR EACH STATEMENT EXECUTE FUNCTION private.bump_office_sync_version_on_new()',
      t, t
    );
    EXECUTE format(
      'CREATE TRIGGER trg_%I_bump_sync_del AFTER DELETE ON public.%I REFERENCING OLD TABLE AS changed_rows FOR EACH STATEMENT EXECUTE FUNCTION private.bump_office_sync_version_on_old()',
      t, t
    );
  END LOOP;
END $$;

-- 3. RPC liviana de consulta del cursor de versión (protegida por x-kredia-session)
CREATE OR REPLACE FUNCTION public.get_office_sync_version()
RETURNS JSONB
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_office_id TEXT;
  v_ver BIGINT;
  v_updated TIMESTAMPTZ;
BEGIN
  v_office_id := private.current_office_id();
  IF v_office_id IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'session_invalid', true);
  END IF;

  SELECT COALESCE(sync_version, 1), updated_at
  INTO v_ver, v_updated
  FROM public.offices
  WHERE id = v_office_id
  LIMIT 1;

  IF NOT FOUND THEN
    RETURN jsonb_build_object('ok', false, 'session_invalid', true);
  END IF;

  RETURN jsonb_build_object(
    'ok', true,
    'office_id', v_office_id,
    'sync_version', v_ver,
    'updated_at', v_updated
  );
END;
$$;

GRANT EXECUTE ON FUNCTION public.get_office_sync_version() TO anon, authenticated;
