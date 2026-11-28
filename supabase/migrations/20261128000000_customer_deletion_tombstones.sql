-- =========================================================================
-- MIGRACIÓN: ELIMINACIÓN DEFINITIVA DE CLIENTES CON LÁPIDAS (TOMBSTONES)
-- Y PROTECCIÓN ANTI-RESURRECCIÓN MULTI-DISPOSITIVO
-- =========================================================================
-- 1. Crea public.deleted_entities con RLS estricto por oficina.
-- 2. Crea RPC segura public.delete_customer_completely(p_customer_id, p_reason)
--    restringida a roles ADMIN / SUPER_ADMIN / SUPERVISOR de la oficina activa.
-- 3. Instala triggers BEFORE INSERT en customers, loans, installments,
--    payments y renewals que descartan silenciosamente (RETURN NULL) cualquier
--    re-inserción de un cliente/préstamo ya eliminado desde dispositivos viejos.
-- =========================================================================

-- 1. Tabla multi-tenant de entidades eliminadas (tombstones)
CREATE TABLE IF NOT EXISTS public.deleted_entities (
  office_id TEXT NOT NULL REFERENCES public.offices(id) ON DELETE CASCADE,
  entity_type TEXT NOT NULL CHECK (entity_type IN ('CUSTOMER', 'LOAN', 'ROUTE')),
  entity_id TEXT NOT NULL,
  deleted_by TEXT,
  reason TEXT DEFAULT '',
  deleted_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  PRIMARY KEY (office_id, entity_type, entity_id)
);

CREATE INDEX IF NOT EXISTS idx_deleted_entities_office_type
  ON public.deleted_entities (office_id, entity_type, deleted_at DESC);

ALTER TABLE public.deleted_entities ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Strict office select on deleted_entities" ON public.deleted_entities;
CREATE POLICY "Strict office select on deleted_entities"
  ON public.deleted_entities
  FOR SELECT
  TO anon, authenticated
  USING (office_id = (SELECT private.current_office_id()));

-- 2. Helper privado para consultar oficina, usuario y rol del token x-kredia-session activo
CREATE OR REPLACE FUNCTION private.current_session_actor()
RETURNS TABLE(office_id TEXT, user_id TEXT, role TEXT)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_headers JSONB;
  v_token TEXT;
  v_hash TEXT;
BEGIN
  v_headers := NULLIF(current_setting('request.headers', true), '')::jsonb;
  IF v_headers IS NULL THEN
    RETURN;
  END IF;

  v_token := NULLIF(TRIM(v_headers ->> 'x-kredia-session'), '');
  IF v_token IS NULL THEN
    RETURN;
  END IF;

  v_hash := encode(extensions.digest(convert_to(v_token, 'UTF8'), 'sha256'), 'hex');

  RETURN QUERY
  SELECT s.office_id, s.user_id, s.role
  FROM private.office_sessions s
  JOIN public.offices o ON o.id = s.office_id
  WHERE s.token_hash = v_hash
    AND s.revoked = FALSE
    AND s.expires_at > NOW()
    AND o.license_status = 'ACTIVE'
    AND (o.license_expires_at IS NULL OR o.license_expires_at > NOW())
  LIMIT 1;
END;
$$;

REVOKE EXECUTE ON FUNCTION private.current_session_actor() FROM PUBLIC, anon, authenticated;

-- 3. RPC atómica, autorizada e idempotente para eliminar un cliente en la nube
CREATE OR REPLACE FUNCTION public.delete_customer_completely(
  p_customer_id TEXT,
  p_reason TEXT DEFAULT ''
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_actor RECORD;
  v_cust_id TEXT;
  v_reason TEXT;
  v_loan_ids TEXT[] := ARRAY[]::TEXT[];
  v_payment_ids TEXT[] := ARRAY[]::TEXT[];
  v_renewal_ids TEXT[] := ARRAY[]::TEXT[];
  v_ref_ids TEXT[] := ARRAY[]::TEXT[];
  v_existed BOOLEAN := FALSE;
  v_settings JSONB;
BEGIN
  SELECT * INTO v_actor FROM private.current_session_actor() LIMIT 1;
  IF NOT FOUND OR v_actor.office_id IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'session_invalid', true, 'error', 'Sesión no válida.');
  END IF;

  IF upper(COALESCE(v_actor.role, '')) NOT IN ('ADMIN', 'SUPER_ADMIN', 'SUPERVISOR') THEN
    RETURN jsonb_build_object('ok', false, 'forbidden', true, 'error', 'Solo el Administrador puede eliminar clientes.');
  END IF;

  v_cust_id := NULLIF(TRIM(COALESCE(p_customer_id, '')), '');
  IF v_cust_id IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'error', 'Identificador de cliente inválido.');
  END IF;

  v_reason := COALESCE(NULLIF(TRIM(p_reason), ''), 'Eliminación autorizada por Administrador');

  SELECT EXISTS(
    SELECT 1 FROM public.customers
    WHERE office_id = v_actor.office_id AND id = v_cust_id
  ) INTO v_existed;

  SELECT COALESCE(array_agg(id), ARRAY[]::TEXT[])
  INTO v_loan_ids
  FROM public.loans
  WHERE office_id = v_actor.office_id AND customer_id = v_cust_id;

  SELECT COALESCE(array_agg(id), ARRAY[]::TEXT[])
  INTO v_payment_ids
  FROM public.payments
  WHERE office_id = v_actor.office_id
    AND (customer_id = v_cust_id OR loan_id = ANY(v_loan_ids));

  SELECT COALESCE(array_agg(id), ARRAY[]::TEXT[])
  INTO v_renewal_ids
  FROM public.renewals
  WHERE office_id = v_actor.office_id
    AND (customer_id = v_cust_id OR previous_loan_id = ANY(v_loan_ids) OR new_loan_id = ANY(v_loan_ids));

  -- Registrar lápidas (tombstones) de forma idempotente para impedir resurrección desde otros dispositivos
  INSERT INTO public.deleted_entities (office_id, entity_type, entity_id, deleted_by, reason)
  VALUES (v_actor.office_id, 'CUSTOMER', v_cust_id, v_actor.user_id, v_reason)
  ON CONFLICT (office_id, entity_type, entity_id) DO NOTHING;

  IF COALESCE(array_length(v_loan_ids, 1), 0) > 0 THEN
    INSERT INTO public.deleted_entities (office_id, entity_type, entity_id, deleted_by, reason)
    SELECT v_actor.office_id, 'LOAN', lid, v_actor.user_id, v_reason
    FROM unnest(v_loan_ids) AS lid
    ON CONFLICT (office_id, entity_type, entity_id) DO NOTHING;
  END IF;

  -- Marcar como CANCELLED los comprobantes oficiales inmutables asociados (nunca se borran)
  IF COALESCE(array_length(v_loan_ids, 1), 0) > 0
     OR COALESCE(array_length(v_payment_ids, 1), 0) > 0
     OR COALESCE(array_length(v_renewal_ids, 1), 0) > 0 THEN
    PERFORM set_config('kredia.allow_receipt_void', 'true', true);
    UPDATE public.official_receipts
    SET status = 'CANCELLED'
    WHERE office_id = v_actor.office_id
      AND status = 'APPROVED'
      AND (
        (receipt_type = 'LOAN' AND entity_id = ANY(v_loan_ids))
        OR (receipt_type = 'PAYMENT' AND entity_id = ANY(v_payment_ids))
        OR (receipt_type = 'RENEWAL' AND entity_id = ANY(v_renewal_ids))
      );
  END IF;

  -- Eliminar movimientos de caja ligados al cliente, sus préstamos, sus pagos o sus renovaciones
  v_ref_ids := ARRAY[v_cust_id] || v_loan_ids || v_payment_ids || v_renewal_ids;
  DELETE FROM public.cash_movements
  WHERE office_id = v_actor.office_id
    AND reference_id IS NOT NULL
    AND reference_id = ANY(v_ref_ids);

  -- Eliminar registros operativos en orden relacional seguro
  DELETE FROM public.renewals
  WHERE office_id = v_actor.office_id
    AND (customer_id = v_cust_id OR previous_loan_id = ANY(v_loan_ids) OR new_loan_id = ANY(v_loan_ids));

  DELETE FROM public.payments
  WHERE office_id = v_actor.office_id
    AND (customer_id = v_cust_id OR loan_id = ANY(v_loan_ids));

  DELETE FROM public.installments
  WHERE office_id = v_actor.office_id
    AND loan_id = ANY(v_loan_ids);

  DELETE FROM public.loans
  WHERE office_id = v_actor.office_id
    AND customer_id = v_cust_id;

  DELETE FROM public.customers
  WHERE office_id = v_actor.office_id
    AND id = v_cust_id;

  -- Depurar promesas y visitas de no pago del cliente dentro de offices.settings
  SELECT settings INTO v_settings
  FROM public.offices
  WHERE id = v_actor.office_id;

  IF v_settings IS NOT NULL AND jsonb_typeof(v_settings) = 'object' THEN
    IF jsonb_typeof(v_settings -> 'desktopPromises') = 'array' THEN
      v_settings := jsonb_set(
        v_settings,
        '{desktopPromises}',
        COALESCE(
          (SELECT jsonb_agg(elem)
           FROM jsonb_array_elements(v_settings -> 'desktopPromises') AS elem
           WHERE COALESCE(elem ->> 'customerId', '') <> v_cust_id),
          '[]'::jsonb
        ),
        true
      );
    END IF;
    IF jsonb_typeof(v_settings -> 'nonPaymentVisits') = 'array' THEN
      v_settings := jsonb_set(
        v_settings,
        '{nonPaymentVisits}',
        COALESCE(
          (SELECT jsonb_agg(elem)
           FROM jsonb_array_elements(v_settings -> 'nonPaymentVisits') AS elem
           WHERE COALESCE(elem ->> 'customerId', '') <> v_cust_id),
          '[]'::jsonb
        ),
        true
      );
    END IF;
    UPDATE public.offices
    SET settings = v_settings, updated_at = NOW()
    WHERE id = v_actor.office_id;
  END IF;

  -- Registrar hecho auditable en el libro mayor inmutable (idempotente)
  INSERT INTO public.financial_events (
    id, office_id, idempotency_key, event_type, entity_type, entity_id,
    route_id, customer_id, actor_user_id, amount, cash_delta, digital_delta, portfolio_delta,
    payload, occurred_at
  ) VALUES (
    'evt-del-cust-' || v_cust_id,
    v_actor.office_id,
    'customer-deleted:' || v_cust_id,
    'ADJUSTMENT_ENTRY',
    'CUSTOMER',
    v_cust_id,
    NULL,
    v_cust_id,
    v_actor.user_id,
    0, 0, 0, 0,
    jsonb_build_object(
      'action', 'CUSTOMER_DELETED',
      'reason', v_reason,
      'deletedLoansCount', COALESCE(array_length(v_loan_ids, 1), 0),
      'deletedPaymentsCount', COALESCE(array_length(v_payment_ids, 1), 0)
    ),
    NOW()
  )
  ON CONFLICT (office_id, idempotency_key) DO NOTHING;

  RETURN jsonb_build_object(
    'ok', true,
    'deleted', true,
    'already_deleted', NOT v_existed,
    'customer_id', v_cust_id,
    'deleted_loans', COALESCE(array_length(v_loan_ids, 1), 0)
  );
END;
$$;

GRANT EXECUTE ON FUNCTION public.delete_customer_completely(TEXT, TEXT) TO anon, authenticated;

-- 4. Triggers BEFORE INSERT anti-resurrección (descartan silenciosamente re-subidas de dispositivos con caché vieja)
CREATE OR REPLACE FUNCTION private.prevent_deleted_customer_resurrection()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
BEGIN
  IF TG_TABLE_NAME = 'customers' THEN
    IF EXISTS (
      SELECT 1 FROM public.deleted_entities de
      WHERE de.office_id = NEW.office_id
        AND de.entity_type = 'CUSTOMER'
        AND de.entity_id = NEW.id
    ) THEN
      RETURN NULL;
    END IF;
  ELSIF TG_TABLE_NAME = 'loans' THEN
    IF EXISTS (
      SELECT 1 FROM public.deleted_entities de
      WHERE de.office_id = NEW.office_id
        AND (
          (de.entity_type = 'CUSTOMER' AND de.entity_id = NEW.customer_id)
          OR (de.entity_type = 'LOAN' AND de.entity_id = NEW.id)
        )
    ) THEN
      RETURN NULL;
    END IF;
  ELSIF TG_TABLE_NAME = 'installments' THEN
    IF EXISTS (
      SELECT 1 FROM public.deleted_entities de
      WHERE de.office_id = NEW.office_id
        AND de.entity_type = 'LOAN'
        AND de.entity_id = NEW.loan_id
    ) THEN
      RETURN NULL;
    END IF;
  ELSIF TG_TABLE_NAME = 'payments' THEN
    IF EXISTS (
      SELECT 1 FROM public.deleted_entities de
      WHERE de.office_id = NEW.office_id
        AND (
          (de.entity_type = 'CUSTOMER' AND de.entity_id = NEW.customer_id)
          OR (de.entity_type = 'LOAN' AND de.entity_id = NEW.loan_id)
        )
    ) THEN
      RETURN NULL;
    END IF;
  ELSIF TG_TABLE_NAME = 'renewals' THEN
    IF EXISTS (
      SELECT 1 FROM public.deleted_entities de
      WHERE de.office_id = NEW.office_id
        AND (
          (de.entity_type = 'CUSTOMER' AND de.entity_id = NEW.customer_id)
          OR (de.entity_type = 'LOAN' AND de.entity_id IN (NEW.previous_loan_id, NEW.new_loan_id))
        )
    ) THEN
      RETURN NULL;
    END IF;
  END IF;

  RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION private.prevent_deleted_customer_resurrection() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_prevent_deleted_customer_resurrection ON public.customers;
CREATE TRIGGER trg_prevent_deleted_customer_resurrection
  BEFORE INSERT ON public.customers
  FOR EACH ROW EXECUTE FUNCTION private.prevent_deleted_customer_resurrection();

DROP TRIGGER IF EXISTS trg_prevent_deleted_loan_resurrection ON public.loans;
CREATE TRIGGER trg_prevent_deleted_loan_resurrection
  BEFORE INSERT ON public.loans
  FOR EACH ROW EXECUTE FUNCTION private.prevent_deleted_customer_resurrection();

DROP TRIGGER IF EXISTS trg_prevent_deleted_installment_resurrection ON public.installments;
CREATE TRIGGER trg_prevent_deleted_installment_resurrection
  BEFORE INSERT ON public.installments
  FOR EACH ROW EXECUTE FUNCTION private.prevent_deleted_customer_resurrection();

DROP TRIGGER IF EXISTS trg_prevent_deleted_payment_resurrection ON public.payments;
CREATE TRIGGER trg_prevent_deleted_payment_resurrection
  BEFORE INSERT ON public.payments
  FOR EACH ROW EXECUTE FUNCTION private.prevent_deleted_customer_resurrection();

DROP TRIGGER IF EXISTS trg_prevent_deleted_renewal_resurrection ON public.renewals;
CREATE TRIGGER trg_prevent_deleted_renewal_resurrection
  BEFORE INSERT ON public.renewals
  FOR EACH ROW EXECUTE FUNCTION private.prevent_deleted_customer_resurrection();
