-- =========================================================================
-- MIGRACIÓN: RPC SEGURA PARA REEMPLAZAR CUOTAS DE CRÉDITO SIN ABONOS
-- =========================================================================
-- Spec 025: Permite al Administrador / Supervisor editar un crédito activo
-- sin abonos (p. ej. pasar de 30 cuotas diarias a 4 cuotas semanales)
-- podando en Supabase únicamente las cuotas sobrantes que no pertenecen
-- al nuevo cronograma (`p_keep_installment_ids`), con validaciones estrictas:
--   1. Sesión válida vía private.current_session_actor().
--   2. Rol autorizado exclusivamente ADMIN / SUPER_ADMIN / SUPERVISOR.
--   3. El préstamo pertenece a la oficina activa, está ACTIVE/DEFAULTED,
--      NO proviene de una renovación (previous_loan_id IS NULL),
--      NO tiene pagos COMPLETED registrados, y NO tiene cuotas con paid_amount > 0.
--   4. Requiere al menos 1 ID en p_keep_installment_ids (jamás deja un crédito sin cuotas).
--   5. Incrementa sync_version de la oficina para propagar el cambio a todos los dispositivos.
-- =========================================================================

CREATE OR REPLACE FUNCTION public.replace_unpaid_loan_installments(
  p_loan_id TEXT,
  p_keep_installment_ids TEXT[]
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_actor RECORD;
  v_loan RECORD;
  v_loan_id TEXT;
  v_keep_ids TEXT[];
  v_completed_payments INTEGER := 0;
  v_paid_installments INTEGER := 0;
  v_deleted_count INTEGER := 0;
BEGIN
  SELECT * INTO v_actor FROM private.current_session_actor() LIMIT 1;
  IF NOT FOUND OR v_actor.office_id IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'session_invalid', true, 'error', 'Sesión no válida.');
  END IF;

  IF upper(COALESCE(v_actor.role, '')) NOT IN ('ADMIN', 'SUPER_ADMIN', 'SUPERVISOR') THEN
    RETURN jsonb_build_object(
      'ok', false,
      'forbidden', true,
      'error', 'Solo el Administrador o Supervisor puede editar las cuotas de un crédito.'
    );
  END IF;

  v_loan_id := NULLIF(TRIM(COALESCE(p_loan_id, '')), '');
  IF v_loan_id IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'error', 'Identificador de crédito inválido.');
  END IF;

  SELECT COALESCE(array_agg(DISTINCT NULLIF(TRIM(x), '')), ARRAY[]::TEXT[])
  INTO v_keep_ids
  FROM unnest(COALESCE(p_keep_installment_ids, ARRAY[]::TEXT[])) AS x
  WHERE NULLIF(TRIM(x), '') IS NOT NULL;

  IF COALESCE(array_length(v_keep_ids, 1), 0) = 0 THEN
    RETURN jsonb_build_object('ok', false, 'error', 'Debe conservar al menos una cuota vigente.');
  END IF;

  SELECT id, status, previous_loan_id, notes
  INTO v_loan
  FROM public.loans
  WHERE office_id = v_actor.office_id
    AND id = v_loan_id
  LIMIT 1;

  IF NOT FOUND THEN
    RETURN jsonb_build_object('ok', false, 'error', 'Crédito no encontrado en la oficina activa.');
  END IF;

  IF upper(COALESCE(v_loan.status, '')) NOT IN ('ACTIVE', 'DEFAULTED') THEN
    RETURN jsonb_build_object(
      'ok', false,
      'error', 'Solo se pueden editar cuotas de créditos activos.'
    );
  END IF;

  IF v_loan.previous_loan_id IS NOT NULL THEN
    RETURN jsonb_build_object(
      'ok', false,
      'error', 'No se pueden reemplazar cuotas de un crédito proveniente de renovación.'
    );
  END IF;

  SELECT COUNT(*)
  INTO v_completed_payments
  FROM public.payments
  WHERE office_id = v_actor.office_id
    AND loan_id = v_loan_id
    AND upper(COALESCE(status, 'COMPLETED')) = 'COMPLETED';

  IF v_completed_payments > 0 THEN
    RETURN jsonb_build_object(
      'ok', false,
      'error', 'El crédito ya tiene abonos aplicados y no puede reemplazar su plan de cuotas.'
    );
  END IF;

  SELECT COUNT(*)
  INTO v_paid_installments
  FROM public.installments
  WHERE office_id = v_actor.office_id
    AND loan_id = v_loan_id
    AND COALESCE(paid_amount, 0) > 0;

  IF v_paid_installments > 0 THEN
    RETURN jsonb_build_object(
      'ok', false,
      'error', 'El crédito tiene cuotas previamente abonadas y no puede reemplazarse.'
    );
  END IF;

  DELETE FROM public.installments
  WHERE office_id = v_actor.office_id
    AND loan_id = v_loan_id
    AND NOT (id = ANY(v_keep_ids));

  GET DIAGNOSTICS v_deleted_count = ROW_COUNT;

  UPDATE public.offices
  SET sync_version = COALESCE(sync_version, 0) + 1,
      updated_at = NOW()
  WHERE id = v_actor.office_id;

  RETURN jsonb_build_object(
    'ok', true,
    'loan_id', v_loan_id,
    'deleted_count', v_deleted_count,
    'kept_count', array_length(v_keep_ids, 1)
  );
END;
$$;

REVOKE ALL ON FUNCTION public.replace_unpaid_loan_installments(TEXT, TEXT[]) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.replace_unpaid_loan_installments(TEXT, TEXT[]) TO anon, authenticated, service_role;
