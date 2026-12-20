-- =========================================================================
-- MIGRACIÓN: PROTECCIÓN DE HISTORIAL FINANCIERO AL ELIMINAR CLIENTES
-- Y TRIGGER ANTI-RESURRECCIÓN EN public.cash_movements
-- =========================================================================
-- 1. Actualiza public.delete_customer_completely(p_customer_id, p_reason):
--    - Si el cliente posee historial financiero consolidado (créditos PAID/RENEWED,
--      pagos COMPLETED, renovaciones o cartulina migrada con abonos previos),
--      JAMÁS destruye sus créditos ni pagos históricos (evitando abrir huecos
--      negativos en Base en oficina y romper cierres diarios inmutables).
--      En su lugar, anula únicamente créditos activos sin abonos (reintegrando
--      su desembolso con LOAN_CANCELLATION) y archiva al cliente como INACTIVE.
--    - Solo ejecuta borrado físico en cascada + lápidas cuando el cliente no tiene
--      ningún historial financiero consolidado.
-- 2. Extiende private.prevent_deleted_customer_resurrection() e instala trigger
--    BEFORE INSERT en public.cash_movements para impedir que desembolsos/pagos
--    de clientes o créditos eliminados resuciten desde dispositivos con caché vieja.
-- =========================================================================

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
  v_unpaid_active_loan_ids TEXT[] := ARRAY[]::TEXT[];
  v_existed BOOLEAN := FALSE;
  v_has_history BOOLEAN := FALSE;
  v_has_blocked_active BOOLEAN := FALSE;
  v_settings JSONB;
  v_active_loan RECORD;
  v_orig_disb NUMERIC;
  v_now_bogota TEXT;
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

  -- Verificar si el cliente tiene historial financiero consolidado (pagos o créditos históricos)
  SELECT (
    EXISTS (
      SELECT 1 FROM public.loans l
      WHERE l.office_id = v_actor.office_id
        AND l.customer_id = v_cust_id
        AND upper(COALESCE(l.status, '')) IN ('PAID', 'RENEWED')
    )
    OR EXISTS (
      SELECT 1 FROM public.payments p
      WHERE p.office_id = v_actor.office_id
        AND (p.customer_id = v_cust_id OR p.loan_id = ANY(v_loan_ids))
        AND upper(COALESCE(p.status, 'COMPLETED')) = 'COMPLETED'
    )
    OR COALESCE(array_length(v_renewal_ids, 1), 0) > 0
    OR EXISTS (
      SELECT 1
      FROM public.loans l
      JOIN public.installments i ON i.loan_id = l.id AND i.office_id = l.office_id
      WHERE l.office_id = v_actor.office_id
        AND l.customer_id = v_cust_id
        AND COALESCE(l.notes, '') ILIKE 'Migrado de cartulina%'
        AND COALESCE(i.paid_amount, 0) > 0
    )
  ) INTO v_has_history;

  -- RAMA PROTEGIDA: Si tiene historial financiero consolidado, JAMÁS borrar físicamente créditos/pagos históricos.
  IF v_has_history THEN
    -- Bloquear si existe algún crédito activo con abonos aplicados, renovación o cartulina migrada cobrada
    SELECT EXISTS (
      SELECT 1 FROM public.loans l
      WHERE l.office_id = v_actor.office_id
        AND l.customer_id = v_cust_id
        AND upper(COALESCE(l.status, '')) IN ('ACTIVE', 'DEFAULTED')
        AND (
          l.previous_loan_id IS NOT NULL
          OR EXISTS (
            SELECT 1 FROM public.payments p
            WHERE p.office_id = v_actor.office_id
              AND p.loan_id = l.id
              AND upper(COALESCE(p.status, 'COMPLETED')) = 'COMPLETED'
          )
          OR (
            COALESCE(l.notes, '') ILIKE 'Migrado de cartulina%'
            AND EXISTS (
              SELECT 1 FROM public.installments i
              WHERE i.office_id = v_actor.office_id
                AND i.loan_id = l.id
                AND COALESCE(i.paid_amount, 0) > 0
            )
          )
        )
    ) INTO v_has_blocked_active;

    IF v_has_blocked_active THEN
      RETURN jsonb_build_object(
        'ok', false,
        'error', 'Este cliente tiene un crédito activo con abonos o renovación. Reverse primero los abonos antes de archivar al cliente.'
      );
    END IF;

    v_now_bogota := to_char(NOW() AT TIME ZONE 'America/Bogota', 'YYYY-MM-DD HH24:MI:SS');

    -- Anular limpiamente únicamente los créditos activos sin abonos, reintegrando su desembolso exacto
    FOR v_active_loan IN
      SELECT l.id, l.loan_number, l.route_id, l.collector_id, l.principal, COALESCE(l.notes, '') AS notes
      FROM public.loans l
      WHERE l.office_id = v_actor.office_id
        AND l.customer_id = v_cust_id
        AND upper(COALESCE(l.status, '')) IN ('ACTIVE', 'DEFAULTED')
    LOOP
      v_unpaid_active_loan_ids := array_append(v_unpaid_active_loan_ids, v_active_loan.id);

      UPDATE public.loans
      SET status = 'CANCELLED',
          notes = CASE
            WHEN COALESCE(notes, '') = '' THEN '[ANULADO por archivo de cliente: ' || v_reason || ']'
            ELSE notes || ' | [ANULADO por archivo de cliente: ' || v_reason || ']'
          END,
          updated_at = NOW()
      WHERE office_id = v_actor.office_id AND id = v_active_loan.id;

      UPDATE public.installments
      SET pending_amount = 0
      WHERE office_id = v_actor.office_id AND loan_id = v_active_loan.id;

      IF NOT (v_active_loan.notes ILIKE 'Migrado de cartulina%')
         AND NOT EXISTS (
           SELECT 1 FROM public.cash_movements cm
           WHERE cm.office_id = v_actor.office_id
             AND cm.reference_id = v_active_loan.id
             AND cm.category = 'LOAN_CANCELLATION'
         ) THEN
        SELECT cm.amount INTO v_orig_disb
        FROM public.cash_movements cm
        WHERE cm.office_id = v_actor.office_id
          AND cm.reference_id = v_active_loan.id
          AND cm.type = 'EXPENSE'
          AND cm.category = 'LOAN_DISBURSEMENT'
        ORDER BY cm.created_at ASC
        LIMIT 1;

        v_orig_disb := COALESCE(v_orig_disb, v_active_loan.principal, 0);
        IF v_orig_disb > 0 THEN
          INSERT INTO public.cash_movements (
            id, office_id, route_id, collector_id, session_id,
            type, category, amount, reference_id, description, local_created_at, created_at
          ) VALUES (
            'csm-can-' || v_active_loan.id,
            v_actor.office_id,
            v_active_loan.route_id,
            COALESCE(v_active_loan.collector_id, v_actor.user_id),
            NULL,
            'INCOME',
            'LOAN_CANCELLATION',
            v_orig_disb,
            v_active_loan.id,
            'Reintegro a caja por anulación de crédito ' || COALESCE(v_active_loan.loan_number, v_active_loan.id) || ': ' || v_reason,
            v_now_bogota,
            NOW()
          )
          ON CONFLICT (id) DO NOTHING;
        END IF;
      END IF;
    END LOOP;

    IF COALESCE(array_length(v_unpaid_active_loan_ids, 1), 0) > 0 THEN
      PERFORM set_config('kredia.allow_receipt_void', 'true', true);
      UPDATE public.official_receipts
      SET status = 'CANCELLED'
      WHERE office_id = v_actor.office_id
        AND status = 'APPROVED'
        AND receipt_type = 'LOAN'
        AND entity_id = ANY(v_unpaid_active_loan_ids);
    END IF;

    UPDATE public.customers
    SET status = 'INACTIVE', updated_at = NOW()
    WHERE office_id = v_actor.office_id AND id = v_cust_id;

    -- Registrar hecho auditable en el libro mayor inmutable
    INSERT INTO public.financial_events (
      id, office_id, idempotency_key, event_type, entity_type, entity_id,
      route_id, customer_id, actor_user_id, amount, cash_delta, digital_delta, portfolio_delta,
      payload, occurred_at
    ) VALUES (
      'evt-arch-cust-' || v_cust_id,
      v_actor.office_id,
      'customer-archived:' || v_cust_id,
      'ADJUSTMENT_ENTRY',
      'CUSTOMER',
      v_cust_id,
      NULL,
      v_cust_id,
      v_actor.user_id,
      0, 0, 0, 0,
      jsonb_build_object(
        'action', 'CUSTOMER_ARCHIVED_HISTORY_PRESERVED',
        'reason', v_reason,
        'cancelledUnpaidLoansCount', COALESCE(array_length(v_unpaid_active_loan_ids, 1), 0)
      ),
      NOW()
    )
    ON CONFLICT (office_id, idempotency_key) DO NOTHING;

    RETURN jsonb_build_object(
      'ok', true,
      'deleted', false,
      'archived', true,
      'mode', 'ARCHIVED_HISTORY_PRESERVED',
      'already_deleted', NOT v_existed,
      'customer_id', v_cust_id,
      'cancelled_loans', COALESCE(array_length(v_unpaid_active_loan_ids, 1), 0)
    );
  END IF;

  -- RAMA BORRADO DEFINITIVO: Solo para clientes sin ningún historial pagado ni abonos aplicados
  INSERT INTO public.deleted_entities (office_id, entity_type, entity_id, deleted_by, reason)
  VALUES (v_actor.office_id, 'CUSTOMER', v_cust_id, v_actor.user_id, v_reason)
  ON CONFLICT (office_id, entity_type, entity_id) DO NOTHING;

  IF COALESCE(array_length(v_loan_ids, 1), 0) > 0 THEN
    INSERT INTO public.deleted_entities (office_id, entity_type, entity_id, deleted_by, reason)
    SELECT v_actor.office_id, 'LOAN', lid, v_actor.user_id, v_reason
    FROM unnest(v_loan_ids) AS lid
    ON CONFLICT (office_id, entity_type, entity_id) DO NOTHING;
  END IF;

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

  v_ref_ids := ARRAY[v_cust_id] || v_loan_ids || v_payment_ids || v_renewal_ids;
  DELETE FROM public.cash_movements
  WHERE office_id = v_actor.office_id
    AND reference_id IS NOT NULL
    AND reference_id = ANY(v_ref_ids);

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
    'archived', false,
    'mode', 'HARD_DELETED',
    'already_deleted', NOT v_existed,
    'customer_id', v_cust_id,
    'deleted_loans', COALESCE(array_length(v_loan_ids, 1), 0)
  );
END;
$$;

GRANT EXECUTE ON FUNCTION public.delete_customer_completely(TEXT, TEXT) TO anon, authenticated;

-- 2. Ampliar trigger anti-resurrección para cubrir también public.cash_movements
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
  ELSIF TG_TABLE_NAME = 'cash_movements' THEN
    IF NEW.reference_id IS NOT NULL AND EXISTS (
      SELECT 1 FROM public.deleted_entities de
      WHERE de.office_id = NEW.office_id
        AND de.entity_type IN ('CUSTOMER', 'LOAN')
        AND de.entity_id = NEW.reference_id
    ) THEN
      RETURN NULL;
    END IF;
  END IF;

  RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION private.prevent_deleted_customer_resurrection() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_prevent_deleted_cash_movement_resurrection ON public.cash_movements;
CREATE TRIGGER trg_prevent_deleted_cash_movement_resurrection
  BEFORE INSERT ON public.cash_movements
  FOR EACH ROW EXECUTE FUNCTION private.prevent_deleted_customer_resurrection();
