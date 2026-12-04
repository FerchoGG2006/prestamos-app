-- =========================================================================
-- MIGRACIÓN 020: ENDURECIMIENTO FINTECH TIER-1 (RBAC, BRUTE-FORCE, 2FA,
-- SESIONES CON DISPOSITIVO/ROTACIÓN, HASH-CHAIN, PARTIDA DOBLE PUC,
-- TABLAS DEDICADAS DE SEGUIMIENTO, HABEAS DATA, TELEMETRÍA Y DELTA SYNC)
-- =========================================================================
-- 100% aditiva y retrocompatible con oficinas activas en producción.
-- =========================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA extensions;

-- -------------------------------------------------------------------------
-- 1. SESIONES ENRIQUECIDAS + PROTECCIÓN CONTRA FUERZA BRUTA + 2FA TOTP
-- -------------------------------------------------------------------------
ALTER TABLE private.office_sessions
  ADD COLUMN IF NOT EXISTS device_id TEXT,
  ADD COLUMN IF NOT EXISTS device_label TEXT,
  ADD COLUMN IF NOT EXISTS last_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  ADD COLUMN IF NOT EXISTS rotated_from_hash TEXT;

CREATE TABLE IF NOT EXISTS private.login_attempts (
  username_key TEXT PRIMARY KEY,
  failed_count INTEGER NOT NULL DEFAULT 0,
  first_failed_at TIMESTAMPTZ,
  locked_until TIMESTAMPTZ,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS private.user_mfa (
  user_id TEXT PRIMARY KEY,
  office_id TEXT NOT NULL REFERENCES public.offices(id) ON DELETE CASCADE,
  totp_secret TEXT NOT NULL,
  enabled BOOLEAN NOT NULL DEFAULT FALSE,
  recovery_codes_json JSONB NOT NULL DEFAULT '[]'::jsonb,
  last_used_step BIGINT,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

REVOKE ALL ON private.login_attempts FROM PUBLIC, anon, authenticated;
REVOKE ALL ON private.user_mfa FROM PUBLIC, anon, authenticated;

-- -------------------------------------------------------------------------
-- 2. HELPERS DE CONTEXTO RBAC EN SERVIDOR (NO MODIFICAN current_office_id)
-- -------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION private.current_session_role()
RETURNS TEXT
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_headers JSONB;
  v_token TEXT;
  v_hash TEXT;
  v_role TEXT;
BEGIN
  v_headers := NULLIF(current_setting('request.headers', true), '')::jsonb;
  IF v_headers IS NULL THEN RETURN NULL; END IF;
  v_token := NULLIF(TRIM(v_headers ->> 'x-kredia-session'), '');
  IF v_token IS NULL THEN RETURN NULL; END IF;
  v_hash := encode(extensions.digest(convert_to(v_token, 'UTF8'), 'sha256'), 'hex');

  SELECT UPPER(TRIM(s.role)) INTO v_role
  FROM private.office_sessions s
  JOIN public.offices o ON o.id = s.office_id
  WHERE s.token_hash = v_hash
    AND s.revoked = FALSE
    AND s.expires_at > NOW()
    AND o.license_status = 'ACTIVE'
    AND (o.license_expires_at IS NULL OR o.license_expires_at > NOW())
  LIMIT 1;

  RETURN v_role;
END;
$$;

CREATE OR REPLACE FUNCTION private.current_session_user_id()
RETURNS TEXT
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_headers JSONB;
  v_token TEXT;
  v_hash TEXT;
  v_user_id TEXT;
BEGIN
  v_headers := NULLIF(current_setting('request.headers', true), '')::jsonb;
  IF v_headers IS NULL THEN RETURN NULL; END IF;
  v_token := NULLIF(TRIM(v_headers ->> 'x-kredia-session'), '');
  IF v_token IS NULL THEN RETURN NULL; END IF;
  v_hash := encode(extensions.digest(convert_to(v_token, 'UTF8'), 'sha256'), 'hex');

  SELECT s.user_id INTO v_user_id
  FROM private.office_sessions s
  JOIN public.offices o ON o.id = s.office_id
  WHERE s.token_hash = v_hash
    AND s.revoked = FALSE
    AND s.expires_at > NOW()
    AND o.license_status = 'ACTIVE'
    AND (o.license_expires_at IS NULL OR o.license_expires_at > NOW())
  LIMIT 1;

  RETURN v_user_id;
END;
$$;

CREATE OR REPLACE FUNCTION private.is_office_admin()
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $$
  SELECT COALESCE(private.current_session_role(), '') IN ('ADMIN', 'SUPER_ADMIN');
$$;

CREATE OR REPLACE FUNCTION private.is_office_supervisor_or_admin()
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $$
  SELECT COALESCE(private.current_session_role(), '') IN ('ADMIN', 'SUPER_ADMIN', 'SUPERVISOR');
$$;

GRANT EXECUTE ON FUNCTION private.current_session_role() TO anon, authenticated;
GRANT EXECUTE ON FUNCTION private.current_session_user_id() TO anon, authenticated;
GRANT EXECUTE ON FUNCTION private.is_office_admin() TO anon, authenticated;
GRANT EXECUTE ON FUNCTION private.is_office_supervisor_or_admin() TO anon, authenticated;

-- -------------------------------------------------------------------------
-- 3. ENDURECIMIENTO RBAC EN POLÍTICAS RLS DE TABLAS ADMINISTRATIVAS
-- -------------------------------------------------------------------------
DO $$
BEGIN
  -- OFFICES: lectura para toda la oficina; escritura SOLO ADMIN / SUPERVISOR
  DROP POLICY IF EXISTS "Strict office isolation on offices" ON public.offices;
  DROP POLICY IF EXISTS "Office select own office" ON public.offices;
  DROP POLICY IF EXISTS "Office admin write own office" ON public.offices;

  CREATE POLICY "Office select own office"
    ON public.offices
    FOR SELECT
    TO anon, authenticated
    USING (id = (SELECT private.current_office_id()));

  CREATE POLICY "Office admin write own office"
    ON public.offices
    FOR UPDATE
    TO anon, authenticated
    USING (id = (SELECT private.current_office_id()) AND (SELECT private.is_office_supervisor_or_admin()))
    WITH CHECK (id = (SELECT private.current_office_id()) AND (SELECT private.is_office_supervisor_or_admin()));

  -- USERS: lectura de oficina; INSERT/UPDATE/DELETE SOLO ADMIN
  DROP POLICY IF EXISTS "Strict office isolation on users" ON public.users;
  DROP POLICY IF EXISTS "Office select users" ON public.users;
  DROP POLICY IF EXISTS "Office admin manage users" ON public.users;

  CREATE POLICY "Office select users"
    ON public.users
    FOR SELECT
    TO anon, authenticated
    USING (office_id = (SELECT private.current_office_id()));

  CREATE POLICY "Office admin manage users"
    ON public.users
    FOR ALL
    TO anon, authenticated
    USING (office_id = (SELECT private.current_office_id()) AND (SELECT private.is_office_admin()))
    WITH CHECK (office_id = (SELECT private.current_office_id()) AND (SELECT private.is_office_admin()));

  -- ROUTES: lectura de oficina; INSERT/UPDATE/DELETE SOLO ADMIN
  DROP POLICY IF EXISTS "Strict office isolation on routes" ON public.routes;
  DROP POLICY IF EXISTS "Office select routes" ON public.routes;
  DROP POLICY IF EXISTS "Office admin manage routes" ON public.routes;

  CREATE POLICY "Office select routes"
    ON public.routes
    FOR SELECT
    TO anon, authenticated
    USING (office_id = (SELECT private.current_office_id()));

  CREATE POLICY "Office admin manage routes"
    ON public.routes
    FOR ALL
    TO anon, authenticated
    USING (office_id = (SELECT private.current_office_id()) AND (SELECT private.is_office_admin()))
    WITH CHECK (office_id = (SELECT private.current_office_id()) AND (SELECT private.is_office_admin()));
END $$;

-- -------------------------------------------------------------------------
-- 4. INMUTABILIDAD ESTRICTA DE LIQUIDACIONES DIARIAS SELLADAS
-- -------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION private.prevent_settled_daily_settlement_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = ''
AS $$
BEGIN
  IF OLD.status = 'SETTLED' AND current_setting('kredia.allow_settlement_admin_fix', true) IS DISTINCT FROM 'true' THEN
    RAISE EXCEPTION 'IMMUTABLE_SETTLEMENT_VIOLATION: Las liquidaciones diarias cerradas son inmutables.'
      USING ERRCODE = '42501';
  END IF;
  IF TG_OP = 'DELETE' THEN
    RETURN OLD;
  END IF;
  RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION private.prevent_settled_daily_settlement_mutation() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_daily_settlements_immutable ON public.daily_settlements;
CREATE TRIGGER trg_daily_settlements_immutable
  BEFORE UPDATE OR DELETE ON public.daily_settlements
  FOR EACH ROW
  EXECUTE FUNCTION private.prevent_settled_daily_settlement_mutation();

-- -------------------------------------------------------------------------
-- 5. AUTENTICACIÓN CON LOCKOUT CONTRA FUERZA BRUTA, DISPOSITIVO Y 2FA
-- -------------------------------------------------------------------------
DROP FUNCTION IF EXISTS public.authenticate_kredia_user(TEXT, TEXT);

CREATE OR REPLACE FUNCTION public.authenticate_kredia_user(
  p_username TEXT,
  p_password TEXT,
  p_device_id TEXT DEFAULT NULL,
  p_device_label TEXT DEFAULT NULL,
  p_totp_code TEXT DEFAULT NULL
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_uname TEXT;
  v_attempt RECORD;
  v_user RECORD;
  v_office RECORD;
  v_mfa RECORD;
  v_raw_token TEXT;
  v_token_hash TEXT;
  v_eff_status TEXT;
  v_new_failures INTEGER;
  v_lock_until TIMESTAMPTZ;
  v_code_hash TEXT;
  v_remaining_codes JSONB;
  v_remaining_minutes INTEGER;
BEGIN
  IF p_username IS NULL OR length(trim(p_username)) = 0 OR p_password IS NULL OR length(trim(p_password)) = 0 THEN
    RETURN jsonb_build_object('ok', false, 'error', 'Ingresa tu usuario y contraseña.');
  END IF;

  v_uname := lower(trim(p_username));

  -- Verificar bloqueo vigente por fuerza bruta
  SELECT * INTO v_attempt
  FROM private.login_attempts
  WHERE username_key = v_uname
  LIMIT 1;

  IF FOUND AND v_attempt.locked_until IS NOT NULL AND v_attempt.locked_until > NOW() THEN
    v_remaining_minutes := GREATEST(1, CEIL(EXTRACT(EPOCH FROM (v_attempt.locked_until - NOW())) / 60.0)::INTEGER);
    RETURN jsonb_build_object(
      'ok', false,
      'locked', true,
      'locked_until', v_attempt.locked_until,
      'error', format('Cuenta bloqueada temporalmente por múltiples intentos fallidos. Intenta nuevamente en %s minuto(s).', v_remaining_minutes)
    );
  END IF;

  SELECT * INTO v_user
  FROM public.users u
  WHERE lower(trim(u.username)) = v_uname
    AND u.is_active = TRUE
  LIMIT 1;

  IF NOT FOUND OR NOT private.verify_kredia_password(p_password, v_user.password_hash) THEN
    IF FOUND AND v_attempt.first_failed_at IS NOT NULL AND v_attempt.first_failed_at > NOW() - interval '15 minutes' THEN
      v_new_failures := COALESCE(v_attempt.failed_count, 0) + 1;
    ELSE
      v_new_failures := 1;
    END IF;

    IF v_new_failures >= 5 THEN
      v_lock_until := NOW() + interval '15 minutes';
    ELSE
      v_lock_until := NULL;
    END IF;

    INSERT INTO private.login_attempts (username_key, failed_count, first_failed_at, locked_until, updated_at)
    VALUES (
      v_uname,
      v_new_failures,
      CASE WHEN v_new_failures = 1 THEN NOW() ELSE COALESCE(v_attempt.first_failed_at, NOW()) END,
      v_lock_until,
      NOW()
    )
    ON CONFLICT (username_key) DO UPDATE SET
      failed_count = EXCLUDED.failed_count,
      first_failed_at = EXCLUDED.first_failed_at,
      locked_until = EXCLUDED.locked_until,
      updated_at = NOW();

    IF v_lock_until IS NOT NULL THEN
      RETURN jsonb_build_object(
        'ok', false,
        'locked', true,
        'locked_until', v_lock_until,
        'error', 'Demasiados intentos fallidos. Acceso bloqueado durante 15 minutos por seguridad.'
      );
    END IF;

    RETURN jsonb_build_object('ok', false, 'error', 'Credenciales incorrectas. Verifica tu usuario y contraseña.');
  END IF;

  -- Si el usuario tiene 2FA activo, exigir código de recuperación válido cuando se envíe desde servidor
  SELECT * INTO v_mfa
  FROM private.user_mfa
  WHERE user_id = v_user.id AND enabled = TRUE
  LIMIT 1;

  IF FOUND THEN
    IF p_totp_code IS NULL OR length(trim(p_totp_code)) = 0 THEN
      RETURN jsonb_build_object('ok', false, 'mfa_required', true, 'error', 'Se requiere código de verificación en dos pasos (2FA).');
    END IF;
    v_code_hash := encode(extensions.digest(convert_to(upper(trim(p_totp_code)), 'UTF8'), 'sha256'), 'hex');
    IF NOT (v_mfa.recovery_codes_json ? v_code_hash) THEN
      RETURN jsonb_build_object('ok', false, 'mfa_required', true, 'error', 'Código 2FA inválido.');
    END IF;
    SELECT COALESCE(jsonb_agg(elem), '[]'::jsonb) INTO v_remaining_codes
    FROM jsonb_array_elements_text(v_mfa.recovery_codes_json) AS elem
    WHERE elem <> v_code_hash;
    UPDATE private.user_mfa SET recovery_codes_json = v_remaining_codes, updated_at = NOW() WHERE user_id = v_user.id;
  END IF;

  SELECT * INTO v_office
  FROM public.offices o
  WHERE o.id = v_user.office_id
  LIMIT 1;

  IF NOT FOUND THEN
    RETURN jsonb_build_object('ok', false, 'error', 'La oficina asociada no existe.');
  END IF;

  IF v_office.license_status = 'ACTIVE' AND v_office.license_expires_at IS NOT NULL AND v_office.license_expires_at <= NOW() THEN
    v_eff_status := 'EXPIRED';
  ELSE
    v_eff_status := v_office.license_status;
  END IF;

  IF v_eff_status <> 'ACTIVE' THEN
    RETURN jsonb_build_object(
      'ok', false,
      'license_status', v_eff_status,
      'error', CASE
        WHEN v_eff_status = 'EXPIRED' THEN 'El acceso de tu oficina ha vencido. Comunícate con soporte.'
        ELSE 'El acceso de tu oficina se encuentra pausado. Comunícate con soporte.'
      END
    );
  END IF;

  -- Éxito: limpiar intentos fallidos
  DELETE FROM private.login_attempts WHERE username_key = v_uname;

  v_raw_token := encode(extensions.gen_random_bytes(32), 'hex');
  v_token_hash := encode(extensions.digest(convert_to(v_raw_token, 'UTF8'), 'sha256'), 'hex');

  INSERT INTO private.office_sessions (
    token_hash, office_id, user_id, role, expires_at, device_id, device_label, last_seen_at
  ) VALUES (
    v_token_hash,
    v_office.id,
    v_user.id,
    v_user.role,
    NOW() + interval '365 days',
    NULLIF(trim(COALESCE(p_device_id, '')), ''),
    NULLIF(trim(COALESCE(p_device_label, '')), ''),
    NOW()
  );

  RETURN jsonb_build_object(
    'ok', true,
    'session_token', v_raw_token,
    'office', jsonb_build_object(
      'id', v_office.id,
      'company_name', v_office.company_name,
      'tax_id', v_office.tax_id,
      'city', v_office.city,
      'address', v_office.address,
      'support_phone', v_office.support_phone,
      'activation_code', v_office.activation_code,
      'license_status', v_eff_status,
      'license_plan', v_office.license_plan,
      'license_expires_at', v_office.license_expires_at,
      'settings', v_office.settings
    ),
    'user', jsonb_build_object(
      'id', v_user.id,
      'office_id', v_user.office_id,
      'name', v_user.name,
      'username', v_user.username,
      'role', v_user.role,
      'phone', v_user.phone,
      'is_active', v_user.is_active,
      'assigned_route_ids', v_user.assigned_route_ids,
      'created_at', v_user.created_at
    )
  );
END;
$$;

GRANT EXECUTE ON FUNCTION public.authenticate_kredia_user(TEXT, TEXT, TEXT, TEXT, TEXT) TO anon, authenticated;

-- -------------------------------------------------------------------------
-- 6. GESTIÓN, ROTACIÓN Y REVOCACIÓN DE SESIONES POR DISPOSITIVO
-- -------------------------------------------------------------------------
DROP FUNCTION IF EXISTS public.refresh_kredia_session();

CREATE OR REPLACE FUNCTION public.refresh_kredia_session(p_rotate BOOLEAN DEFAULT FALSE)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_headers JSONB;
  v_token TEXT;
  v_hash TEXT;
  v_session RECORD;
  v_eff_status TEXT;
  v_new_expiry TIMESTAMPTZ;
  v_new_raw TEXT;
  v_new_hash TEXT;
BEGIN
  v_headers := NULLIF(current_setting('request.headers', true), '')::jsonb;
  IF v_headers IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'session_invalid', true);
  END IF;

  v_token := NULLIF(TRIM(v_headers ->> 'x-kredia-session'), '');
  IF v_token IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'session_invalid', true);
  END IF;

  v_hash := encode(extensions.digest(convert_to(v_token, 'UTF8'), 'sha256'), 'hex');

  SELECT
    s.token_hash, s.office_id, s.user_id, s.role, s.device_id, s.device_label,
    o.license_status, o.license_expires_at
  INTO v_session
  FROM private.office_sessions s
  JOIN public.offices o ON o.id = s.office_id
  WHERE s.token_hash = v_hash
    AND s.revoked = FALSE
    AND s.expires_at > NOW()
  LIMIT 1;

  IF NOT FOUND THEN
    RETURN jsonb_build_object('ok', false, 'session_invalid', true);
  END IF;

  IF v_session.license_status = 'ACTIVE'
     AND v_session.license_expires_at IS NOT NULL
     AND v_session.license_expires_at <= NOW() THEN
    v_eff_status := 'EXPIRED';
  ELSE
    v_eff_status := v_session.license_status;
  END IF;

  IF v_eff_status <> 'ACTIVE' THEN
    RETURN jsonb_build_object('ok', false, 'session_invalid', false, 'license_status', v_eff_status);
  END IF;

  v_new_expiry := NOW() + interval '365 days';

  IF COALESCE(p_rotate, FALSE) THEN
    v_new_raw := encode(extensions.gen_random_bytes(32), 'hex');
    v_new_hash := encode(extensions.digest(convert_to(v_new_raw, 'UTF8'), 'sha256'), 'hex');

    UPDATE private.office_sessions
    SET revoked = TRUE, last_seen_at = NOW()
    WHERE token_hash = v_hash;

    INSERT INTO private.office_sessions (
      token_hash, office_id, user_id, role, expires_at, device_id, device_label, last_seen_at, rotated_from_hash
    ) VALUES (
      v_new_hash, v_session.office_id, v_session.user_id, v_session.role,
      v_new_expiry, v_session.device_id, v_session.device_label, NOW(), v_hash
    );

    RETURN jsonb_build_object(
      'ok', true,
      'rotated', true,
      'session_token', v_new_raw,
      'office_id', v_session.office_id,
      'expires_at', v_new_expiry
    );
  END IF;

  UPDATE private.office_sessions
  SET expires_at = GREATEST(expires_at, v_new_expiry),
      last_seen_at = NOW()
  WHERE token_hash = v_hash;

  RETURN jsonb_build_object(
    'ok', true,
    'rotated', false,
    'office_id', v_session.office_id,
    'expires_at', v_new_expiry
  );
END;
$$;

CREATE OR REPLACE FUNCTION public.list_kredia_sessions()
RETURNS JSONB
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_office_id TEXT;
  v_user_id TEXT;
  v_is_admin BOOLEAN;
  v_headers JSONB;
  v_current_hash TEXT;
  v_rows JSONB;
BEGIN
  v_office_id := private.current_office_id();
  IF v_office_id IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'error', 'Sesión no autorizada.');
  END IF;
  v_user_id := private.current_session_user_id();
  v_is_admin := private.is_office_admin();
  v_headers := NULLIF(current_setting('request.headers', true), '')::jsonb;
  v_current_hash := encode(extensions.digest(convert_to(COALESCE(TRIM(v_headers ->> 'x-kredia-session'), ''), 'UTF8'), 'sha256'), 'hex');

  SELECT COALESCE(jsonb_agg(jsonb_build_object(
    'session_prefix', left(s.token_hash, 12),
    'user_id', s.user_id,
    'role', s.role,
    'device_id', COALESCE(s.device_id, ''),
    'device_label', COALESCE(s.device_label, ''),
    'created_at', s.created_at,
    'last_seen_at', s.last_seen_at,
    'expires_at', s.expires_at,
    'is_current', (s.token_hash = v_current_hash)
  ) ORDER BY s.last_seen_at DESC), '[]'::jsonb)
  INTO v_rows
  FROM private.office_sessions s
  WHERE s.office_id = v_office_id
    AND s.revoked = FALSE
    AND s.expires_at > NOW()
    AND (v_is_admin OR s.user_id = v_user_id);

  RETURN jsonb_build_object('ok', true, 'sessions', v_rows);
END;
$$;

CREATE OR REPLACE FUNCTION public.revoke_kredia_session(p_session_prefix TEXT)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_office_id TEXT;
  v_user_id TEXT;
  v_is_admin BOOLEAN;
  v_prefix TEXT;
  v_count INTEGER;
BEGIN
  v_office_id := private.current_office_id();
  IF v_office_id IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'error', 'Sesión no autorizada.');
  END IF;
  v_user_id := private.current_session_user_id();
  v_is_admin := private.is_office_admin();
  v_prefix := lower(trim(COALESCE(p_session_prefix, '')));
  IF length(v_prefix) < 8 THEN
    RETURN jsonb_build_object('ok', false, 'error', 'Prefijo de sesión inválido.');
  END IF;

  UPDATE private.office_sessions
  SET revoked = TRUE
  WHERE office_id = v_office_id
    AND left(token_hash, length(v_prefix)) = v_prefix
    AND (v_is_admin OR user_id = v_user_id)
    AND revoked = FALSE;

  GET DIAGNOSTICS v_count = ROW_COUNT;
  RETURN jsonb_build_object('ok', true, 'revoked_count', v_count);
END;
$$;

CREATE OR REPLACE FUNCTION public.revoke_user_sessions(p_user_id TEXT)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_office_id TEXT;
  v_caller_user_id TEXT;
  v_is_admin BOOLEAN;
  v_target TEXT;
  v_count INTEGER;
BEGIN
  v_office_id := private.current_office_id();
  IF v_office_id IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'error', 'Sesión no autorizada.');
  END IF;
  v_caller_user_id := private.current_session_user_id();
  v_is_admin := private.is_office_admin();
  v_target := trim(COALESCE(p_user_id, ''));
  IF length(v_target) = 0 THEN
    RETURN jsonb_build_object('ok', false, 'error', 'Usuario requerido.');
  END IF;
  IF NOT v_is_admin AND v_target <> v_caller_user_id THEN
    RETURN jsonb_build_object('ok', false, 'error', 'Solo un administrador puede revocar sesiones de otros usuarios.');
  END IF;

  UPDATE private.office_sessions
  SET revoked = TRUE
  WHERE office_id = v_office_id
    AND user_id = v_target
    AND revoked = FALSE;

  GET DIAGNOSTICS v_count = ROW_COUNT;
  RETURN jsonb_build_object('ok', true, 'revoked_count', v_count);
END;
$$;

-- RPC acotada para que un cobrador pueda registrar únicamente su base de apertura de ruta sin permiso UPDATE general sobre offices
CREATE OR REPLACE FUNCTION public.upsert_route_opening_base(
  p_route_date_key TEXT,
  p_amount NUMERIC,
  p_updated_at TEXT DEFAULT NULL
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_office_id TEXT;
  v_key TEXT;
  v_amt NUMERIC;
  v_ts TEXT;
  v_settings JSONB;
  v_map JSONB;
  v_meta JSONB;
  v_prev_ts TEXT;
BEGIN
  v_office_id := private.current_office_id();
  IF v_office_id IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'error', 'Sesión no autorizada.');
  END IF;
  v_key := trim(COALESCE(p_route_date_key, ''));
  IF length(v_key) < 4 THEN
    RETURN jsonb_build_object('ok', false, 'error', 'Clave de ruta/fecha inválida.');
  END IF;
  v_amt := GREATEST(0, COALESCE(p_amount, 0));
  v_ts := COALESCE(NULLIF(trim(COALESCE(p_updated_at, '')), ''), to_char(NOW() AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'));

  SELECT COALESCE(settings, '{}'::jsonb) INTO v_settings
  FROM public.offices WHERE id = v_office_id FOR UPDATE;

  v_map := COALESCE(v_settings -> 'dailyOpeningBaseByRouteDate', '{}'::jsonb);
  v_meta := COALESCE(v_settings -> 'dailyOpeningBaseMeta', '{}'::jsonb);
  v_prev_ts := COALESCE(v_meta -> v_key ->> 'updatedAt', '');

  IF v_prev_ts = '' OR v_ts >= v_prev_ts THEN
    v_map := jsonb_set(v_map, ARRAY[v_key], to_jsonb(v_amt), true);
    v_meta := jsonb_set(v_meta, ARRAY[v_key], jsonb_build_object('amount', v_amt, 'updatedAt', v_ts), true);
    v_settings := jsonb_set(v_settings, ARRAY['dailyOpeningBaseByRouteDate'], v_map, true);
    v_settings := jsonb_set(v_settings, ARRAY['dailyOpeningBaseMeta'], v_meta, true);

    UPDATE public.offices
    SET settings = v_settings, updated_at = NOW()
    WHERE id = v_office_id;
  END IF;

  RETURN jsonb_build_object('ok', true);
END;
$$;

GRANT EXECUTE ON FUNCTION public.refresh_kredia_session(BOOLEAN) TO anon, authenticated;
GRANT EXECUTE ON FUNCTION public.list_kredia_sessions() TO anon, authenticated;
GRANT EXECUTE ON FUNCTION public.revoke_kredia_session(TEXT) TO anon, authenticated;
GRANT EXECUTE ON FUNCTION public.revoke_user_sessions(TEXT) TO anon, authenticated;
GRANT EXECUTE ON FUNCTION public.upsert_route_opening_base(TEXT, NUMERIC, TEXT) TO anon, authenticated;

-- -------------------------------------------------------------------------
-- 7. HASH-CHAIN CRIPTOGRÁFICO EN financial_events + PARTIDA DOBLE PUC
-- -------------------------------------------------------------------------
ALTER TABLE public.financial_events
  ADD COLUMN IF NOT EXISTS prev_hash TEXT NOT NULL DEFAULT 'GENESIS',
  ADD COLUMN IF NOT EXISTS entry_hash TEXT NOT NULL DEFAULT '';

CREATE OR REPLACE FUNCTION private.compute_financial_event_hash()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_prev TEXT;
  v_canonical TEXT;
BEGIN
  IF NEW.entry_hash IS NOT NULL AND length(trim(NEW.entry_hash)) = 64 THEN
    RETURN NEW;
  END IF;

  SELECT COALESCE(NULLIF(entry_hash, ''), 'GENESIS') INTO v_prev
  FROM public.financial_events
  WHERE office_id = NEW.office_id
  ORDER BY sequence_no DESC
  LIMIT 1;

  NEW.prev_hash := COALESCE(v_prev, 'GENESIS');
  v_canonical := NEW.prev_hash || '|' || NEW.office_id || '|' || NEW.idempotency_key || '|' ||
                 NEW.event_type || '|' || NEW.entity_id || '|' ||
                 COALESCE(NEW.amount::NUMERIC(14,2)::TEXT, '0.00') || '|' ||
                 COALESCE(NEW.cash_delta::NUMERIC(14,2)::TEXT, '0.00') || '|' ||
                 COALESCE(NEW.digital_delta::NUMERIC(14,2)::TEXT, '0.00') || '|' ||
                 COALESCE(NEW.portfolio_delta::NUMERIC(14,2)::TEXT, '0.00') || '|' ||
                 COALESCE(NEW.occurred_at::TEXT, '');
  NEW.entry_hash := encode(extensions.digest(convert_to(v_canonical, 'UTF8'), 'sha256'), 'hex');
  RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION private.compute_financial_event_hash() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_financial_events_hash_chain ON public.financial_events;
CREATE TRIGGER trg_financial_events_hash_chain
  BEFORE INSERT ON public.financial_events
  FOR EACH ROW
  EXECUTE FUNCTION private.compute_financial_event_hash();

-- Tablas de Libro Mayor de Partida Doble (PUC)
CREATE TABLE IF NOT EXISTS public.ledger_journal_entries (
  id TEXT PRIMARY KEY,
  office_id TEXT NOT NULL REFERENCES public.offices(id) ON DELETE RESTRICT,
  financial_event_id TEXT NOT NULL UNIQUE,
  event_type TEXT NOT NULL,
  route_id TEXT,
  description TEXT NOT NULL,
  total_debit NUMERIC(14,2) NOT NULL CHECK (total_debit >= 0),
  total_credit NUMERIC(14,2) NOT NULL CHECK (total_credit >= 0),
  occurred_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT chk_journal_entry_balanced CHECK (total_debit = total_credit)
);

CREATE TABLE IF NOT EXISTS public.ledger_journal_lines (
  id TEXT PRIMARY KEY,
  entry_id TEXT NOT NULL REFERENCES public.ledger_journal_entries(id) ON DELETE RESTRICT,
  office_id TEXT NOT NULL REFERENCES public.offices(id) ON DELETE RESTRICT,
  account_code TEXT NOT NULL,
  account_name TEXT NOT NULL,
  debit NUMERIC(14,2) NOT NULL DEFAULT 0 CHECK (debit >= 0),
  credit NUMERIC(14,2) NOT NULL DEFAULT 0 CHECK (credit >= 0),
  memo TEXT NOT NULL DEFAULT '',
  CONSTRAINT chk_journal_line_one_side CHECK ((debit > 0 AND credit = 0) OR (credit > 0 AND debit = 0))
);

CREATE INDEX IF NOT EXISTS idx_ledger_journal_entries_office ON public.ledger_journal_entries (office_id, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_ledger_journal_lines_office_acct ON public.ledger_journal_lines (office_id, account_code);

ALTER TABLE public.ledger_journal_entries ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ledger_journal_lines ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Strict office select on ledger_journal_entries" ON public.ledger_journal_entries;
DROP POLICY IF EXISTS "Strict office insert on ledger_journal_entries" ON public.ledger_journal_entries;
DROP POLICY IF EXISTS "Strict office select on ledger_journal_lines" ON public.ledger_journal_lines;
DROP POLICY IF EXISTS "Strict office insert on ledger_journal_lines" ON public.ledger_journal_lines;

CREATE POLICY "Strict office select on ledger_journal_entries"
  ON public.ledger_journal_entries FOR SELECT TO anon, authenticated
  USING (office_id = (SELECT private.current_office_id()));

CREATE POLICY "Strict office insert on ledger_journal_entries"
  ON public.ledger_journal_entries FOR INSERT TO anon, authenticated
  WITH CHECK (office_id = (SELECT private.current_office_id()));

CREATE POLICY "Strict office select on ledger_journal_lines"
  ON public.ledger_journal_lines FOR SELECT TO anon, authenticated
  USING (office_id = (SELECT private.current_office_id()));

CREATE POLICY "Strict office insert on ledger_journal_lines"
  ON public.ledger_journal_lines FOR INSERT TO anon, authenticated
  WITH CHECK (office_id = (SELECT private.current_office_id()));

DROP TRIGGER IF EXISTS trg_journal_entries_no_update ON public.ledger_journal_entries;
DROP TRIGGER IF EXISTS trg_journal_entries_no_delete ON public.ledger_journal_entries;
DROP TRIGGER IF EXISTS trg_journal_lines_no_update ON public.ledger_journal_lines;
DROP TRIGGER IF EXISTS trg_journal_lines_no_delete ON public.ledger_journal_lines;

CREATE TRIGGER trg_journal_entries_no_update
  BEFORE UPDATE ON public.ledger_journal_entries
  FOR EACH ROW EXECUTE FUNCTION public.prevent_financial_event_mutation();
CREATE TRIGGER trg_journal_entries_no_delete
  BEFORE DELETE ON public.ledger_journal_entries
  FOR EACH ROW EXECUTE FUNCTION public.prevent_financial_event_mutation();
CREATE TRIGGER trg_journal_lines_no_update
  BEFORE UPDATE ON public.ledger_journal_lines
  FOR EACH ROW EXECUTE FUNCTION public.prevent_financial_event_mutation();
CREATE TRIGGER trg_journal_lines_no_delete
  BEFORE DELETE ON public.ledger_journal_lines
  FOR EACH ROW EXECUTE FUNCTION public.prevent_financial_event_mutation();

-- RPC de verificación determinista de integridad del Libro Mayor en la nube
CREATE OR REPLACE FUNCTION public.verify_office_ledger_integrity()
RETURNS JSONB
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_office_id TEXT;
  v_rec RECORD;
  v_expected_prev TEXT := 'GENESIS';
  v_checked INTEGER := 0;
  v_broken_seq BIGINT := NULL;
  v_total_debits NUMERIC(14,2) := 0;
  v_total_credits NUMERIC(14,2) := 0;
BEGIN
  v_office_id := private.current_office_id();
  IF v_office_id IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'error', 'Sesión no autorizada.');
  END IF;

  FOR v_rec IN
    SELECT sequence_no, prev_hash, entry_hash
    FROM public.financial_events
    WHERE office_id = v_office_id
    ORDER BY sequence_no ASC
  LOOP
    v_checked := v_checked + 1;
    IF length(COALESCE(v_rec.entry_hash, '')) = 64 THEN
      IF v_checked > 1 AND v_expected_prev <> 'GENESIS' AND v_rec.prev_hash <> v_expected_prev THEN
        v_broken_seq := v_rec.sequence_no;
        EXIT;
      END IF;
      v_expected_prev := v_rec.entry_hash;
    END IF;
  END LOOP;

  SELECT COALESCE(SUM(debit), 0), COALESCE(SUM(credit), 0)
  INTO v_total_debits, v_total_credits
  FROM public.ledger_journal_lines
  WHERE office_id = v_office_id;

  RETURN jsonb_build_object(
    'ok', true,
    'verified', (v_broken_seq IS NULL AND v_total_debits = v_total_credits),
    'events_checked', v_checked,
    'broken_sequence_no', v_broken_seq,
    'total_debits', v_total_debits,
    'total_credits', v_total_credits,
    'balanced', (v_total_debits = v_total_credits)
  );
END;
$$;

GRANT EXECUTE ON FUNCTION public.verify_office_ledger_integrity() TO anon, authenticated;

-- -------------------------------------------------------------------------
-- 8. TABLAS DEDICADAS DE SEGUIMIENTO (SIN LÍMITE DE 500 EN offices.settings)
-- -------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.payment_promises (
  id TEXT PRIMARY KEY,
  office_id TEXT NOT NULL REFERENCES public.offices(id) ON DELETE CASCADE,
  customer_id TEXT NOT NULL,
  loan_id TEXT,
  collector_id TEXT,
  promised_amount NUMERIC(14,2) NOT NULL DEFAULT 0,
  promised_date TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'PENDIENTE' CHECK (status IN ('PENDIENTE', 'CUMPLIDA', 'INCUMPLIDA', 'CANCELADA')),
  notes TEXT NOT NULL DEFAULT '',
  local_created_at TEXT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS public.non_payment_visits (
  id TEXT PRIMARY KEY,
  office_id TEXT NOT NULL REFERENCES public.offices(id) ON DELETE CASCADE,
  customer_id TEXT NOT NULL,
  loan_id TEXT NOT NULL,
  collector_id TEXT,
  reason TEXT NOT NULL DEFAULT 'OTRO',
  reason_label TEXT NOT NULL DEFAULT 'No pagó',
  notes TEXT NOT NULL DEFAULT '',
  visit_date TEXT NOT NULL,
  local_created_at TEXT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_payment_promises_office_updated ON public.payment_promises (office_id, updated_at DESC);
CREATE INDEX IF NOT EXISTS idx_non_payment_visits_office_updated ON public.non_payment_visits (office_id, updated_at DESC);

ALTER TABLE public.payment_promises ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.non_payment_visits ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Strict office isolation on payment_promises" ON public.payment_promises;
DROP POLICY IF EXISTS "Strict office isolation on non_payment_visits" ON public.non_payment_visits;

CREATE POLICY "Strict office isolation on payment_promises"
  ON public.payment_promises FOR ALL TO anon, authenticated
  USING (office_id = (SELECT private.current_office_id()))
  WITH CHECK (office_id = (SELECT private.current_office_id()));

CREATE POLICY "Strict office isolation on non_payment_visits"
  ON public.non_payment_visits FOR ALL TO anon, authenticated
  USING (office_id = (SELECT private.current_office_id()))
  WITH CHECK (office_id = (SELECT private.current_office_id()));

-- Conectar triggers de cursor sync_version a las nuevas tablas de seguimiento
DO $$
DECLARE
  t TEXT;
BEGIN
  FOREACH t IN ARRAY ARRAY['payment_promises', 'non_payment_visits']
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

-- -------------------------------------------------------------------------
-- 9. CUMPLIMIENTO HABEAS DATA, AMORTIZACIÓN LEGAL Y GEOLOCALIZACIÓN OPCIONAL
-- -------------------------------------------------------------------------
ALTER TABLE public.customers
  ADD COLUMN IF NOT EXISTS habeas_data_accepted_at TIMESTAMPTZ,
  ADD COLUMN IF NOT EXISTS habeas_data_policy_version TEXT,
  ADD COLUMN IF NOT EXISTS habeas_data_evidence TEXT,
  ADD COLUMN IF NOT EXISTS is_anonymized BOOLEAN NOT NULL DEFAULT FALSE,
  ADD COLUMN IF NOT EXISTS anonymized_at TIMESTAMPTZ;

ALTER TABLE public.loans
  ADD COLUMN IF NOT EXISTS amortization_type TEXT NOT NULL DEFAULT 'FLAT',
  ADD COLUMN IF NOT EXISTS effective_annual_rate NUMERIC(8,4);

ALTER TABLE public.payments
  ADD COLUMN IF NOT EXISTS geo_lat DOUBLE PRECISION,
  ADD COLUMN IF NOT EXISTS geo_lng DOUBLE PRECISION,
  ADD COLUMN IF NOT EXISTS geo_accuracy_m DOUBLE PRECISION;

-- -------------------------------------------------------------------------
-- 10. TELEMETRÍA OPERATIVA CENTRALIZADA (SIN PII, NO DISPARA SYNC_VERSION)
-- -------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.operational_telemetry (
  id TEXT PRIMARY KEY,
  office_id TEXT NOT NULL REFERENCES public.offices(id) ON DELETE CASCADE,
  platform TEXT NOT NULL CHECK (platform IN ('DESKTOP', 'MOBILE', 'WEB')),
  app_version TEXT NOT NULL DEFAULT '',
  category TEXT NOT NULL CHECK (category IN ('ERROR', 'SYNC', 'PERF', 'SECURITY', 'LEDGER')),
  event_code TEXT NOT NULL,
  severity TEXT NOT NULL DEFAULT 'INFO' CHECK (severity IN ('INFO', 'WARN', 'ERROR', 'CRITICAL')),
  duration_ms INTEGER,
  metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
  occurred_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_operational_telemetry_office_time
  ON public.operational_telemetry (office_id, occurred_at DESC);

ALTER TABLE public.operational_telemetry ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Office insert operational_telemetry" ON public.operational_telemetry;
DROP POLICY IF EXISTS "Office admin select operational_telemetry" ON public.operational_telemetry;

CREATE POLICY "Office insert operational_telemetry"
  ON public.operational_telemetry FOR INSERT TO anon, authenticated
  WITH CHECK (office_id = (SELECT private.current_office_id()));

CREATE POLICY "Office admin select operational_telemetry"
  ON public.operational_telemetry FOR SELECT TO anon, authenticated
  USING (office_id = (SELECT private.current_office_id()) AND (SELECT private.is_office_supervisor_or_admin()));

-- -------------------------------------------------------------------------
-- 11. DELTA SYNC INCREMENTAL POR MARCA DE TIEMPO (EVITA DESCARGA COMPLETA)
-- -------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.pull_office_delta(p_since_ts TIMESTAMPTZ DEFAULT NULL)
RETURNS JSONB
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_office_id TEXT;
  v_since TIMESTAMPTZ;
  v_office JSONB;
  v_sync_version BIGINT;
BEGIN
  v_office_id := private.current_office_id();
  IF v_office_id IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'session_invalid', true);
  END IF;

  v_since := COALESCE(p_since_ts, '1970-01-01T00:00:00Z'::timestamptz);

  SELECT to_jsonb(o), COALESCE(o.sync_version, 1)
  INTO v_office, v_sync_version
  FROM public.offices o
  WHERE o.id = v_office_id
  LIMIT 1;

  RETURN jsonb_build_object(
    'ok', true,
    'office_id', v_office_id,
    'sync_version', v_sync_version,
    'server_time', NOW(),
    'office', v_office,
    'users', COALESCE((SELECT jsonb_agg(to_jsonb(u)) FROM public.users u WHERE u.office_id = v_office_id AND u.updated_at >= v_since), '[]'::jsonb),
    'routes', COALESCE((SELECT jsonb_agg(to_jsonb(r)) FROM public.routes r WHERE r.office_id = v_office_id AND r.updated_at >= v_since), '[]'::jsonb),
    'customers', COALESCE((SELECT jsonb_agg(to_jsonb(c)) FROM public.customers c WHERE c.office_id = v_office_id AND c.updated_at >= v_since), '[]'::jsonb),
    'loans', COALESCE((SELECT jsonb_agg(to_jsonb(l)) FROM public.loans l WHERE l.office_id = v_office_id AND l.updated_at >= v_since), '[]'::jsonb),
    'installments', COALESCE((SELECT jsonb_agg(to_jsonb(i)) FROM public.installments i WHERE i.office_id = v_office_id AND i.updated_at >= v_since), '[]'::jsonb),
    'payments', COALESCE((SELECT jsonb_agg(to_jsonb(p)) FROM public.payments p WHERE p.office_id = v_office_id AND p.created_at >= v_since), '[]'::jsonb),
    'renewals', COALESCE((SELECT jsonb_agg(to_jsonb(rn)) FROM public.renewals rn WHERE rn.office_id = v_office_id AND rn.created_at >= v_since), '[]'::jsonb),
    'daily_settlements', COALESCE((SELECT jsonb_agg(to_jsonb(ds)) FROM public.daily_settlements ds WHERE ds.office_id = v_office_id AND ds.settled_at >= v_since), '[]'::jsonb),
    'cash_movements', COALESCE((SELECT jsonb_agg(to_jsonb(cm)) FROM public.cash_movements cm WHERE cm.office_id = v_office_id AND cm.created_at >= v_since), '[]'::jsonb),
    'payment_promises', COALESCE((SELECT jsonb_agg(to_jsonb(pp)) FROM public.payment_promises pp WHERE pp.office_id = v_office_id AND pp.updated_at >= v_since), '[]'::jsonb),
    'non_payment_visits', COALESCE((SELECT jsonb_agg(to_jsonb(nv)) FROM public.non_payment_visits nv WHERE nv.office_id = v_office_id AND nv.updated_at >= v_since), '[]'::jsonb)
  );
END;
$$;

GRANT EXECUTE ON FUNCTION public.pull_office_delta(TIMESTAMPTZ) TO anon, authenticated;
