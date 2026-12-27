-- =========================================================================
-- Bugfix: anular-abono-no-reversa-base
-- 1. Inmutabilidad monotónica de anulaciones de pago en public.payments:
--    Una vez un pago pasa a REVERSED / ANNULLED, ningún upsert atrasado de
--    otro dispositivo con status='COMPLETED' puede devolverlo a COMPLETED ni
--    borrar su nota de auditoría. Preserva silenciosamente el estado terminal
--    REVERSED sin romper la sincronización del cliente con caché atrasada.
-- 2. Protección anti-resurrección de cuotas en public.installments:
--    Impide que un dispositivo con caché atrasada (< 1.2.45 / < 1.2.20)
--    vuelva a marcar como PAGADA una cuota de un crédito no migrado cuyo
--    único abono en esa fecha ya fue anulado (REVERSED / ANNULLED).
-- =========================================================================

CREATE OR REPLACE FUNCTION private.guard_payment_reversal_monotonic()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
BEGIN
  IF UPPER(COALESCE(OLD.status, '')) IN ('REVERSED', 'ANNULLED')
     AND UPPER(COALESCE(NEW.status, 'COMPLETED')) NOT IN ('REVERSED', 'ANNULLED') THEN
    NEW.status := OLD.status;
    IF COALESCE(NULLIF(TRIM(OLD.notes), ''), '') <> '' THEN
      NEW.notes := OLD.notes;
    END IF;
  END IF;

  RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION private.guard_payment_reversal_monotonic() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_payments_reversal_monotonic ON public.payments;
CREATE TRIGGER trg_payments_reversal_monotonic
  BEFORE UPDATE ON public.payments
  FOR EACH ROW
  EXECUTE FUNCTION private.guard_payment_reversal_monotonic();

CREATE OR REPLACE FUNCTION private.guard_installment_reversed_resurrection()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_today_bogota TEXT;
  v_is_migrated BOOLEAN := FALSE;
  v_loan_status TEXT := '';
  v_last_pay_date TEXT := LEFT(COALESCE(NEW.last_payment_date::TEXT, ''), 10);
  v_has_reversed_on_date BOOLEAN := FALSE;
  v_has_completed_on_date BOOLEAN := FALSE;
BEGIN
  -- Solo inspeccionar cuando un UPDATE intenta SUBIR paid_amount sobre una cuota existente
  IF COALESCE(NEW.paid_amount, 0) <= COALESCE(OLD.paid_amount, 0) THEN
    RETURN NEW;
  END IF;

  IF v_last_pay_date = '' THEN
    RETURN NEW;
  END IF;

  v_today_bogota := TO_CHAR(NOW() AT TIME ZONE 'America/Bogota', 'YYYY-MM-DD');

  -- Nunca interferir con cobros nuevos registrados en el día en curso
  IF v_last_pay_date >= v_today_bogota THEN
    RETURN NEW;
  END IF;

  SELECT
    (COALESCE(l.notes, '') ILIKE 'Migrado de cartulina f%'),
    UPPER(COALESCE(l.status, ''))
  INTO v_is_migrated, v_loan_status
  FROM public.loans l
  WHERE l.id = NEW.loan_id
    AND l.office_id = NEW.office_id;

  IF v_is_migrated OR v_loan_status IN ('RENEWED', 'CANCELLED') THEN
    RETURN NEW;
  END IF;

  SELECT EXISTS (
    SELECT 1
    FROM public.payments p
    WHERE p.office_id = NEW.office_id
      AND p.loan_id = NEW.loan_id
      AND UPPER(COALESCE(p.status, '')) IN ('REVERSED', 'ANNULLED')
      AND LEFT(COALESCE(p.local_created_at::TEXT, ''), 10) = v_last_pay_date
  ) INTO v_has_reversed_on_date;

  IF NOT v_has_reversed_on_date THEN
    RETURN NEW;
  END IF;

  SELECT EXISTS (
    SELECT 1
    FROM public.payments p
    WHERE p.office_id = NEW.office_id
      AND p.loan_id = NEW.loan_id
      AND UPPER(COALESCE(p.status, 'COMPLETED')) = 'COMPLETED'
      AND LEFT(COALESCE(p.local_created_at::TEXT, ''), 10) = v_last_pay_date
  ) INTO v_has_completed_on_date;

  -- Si en esa fecha pasada solo hubo pagos ANULADOS (0 pagos COMPLETED), es un upsert atrasado
  -- intentando resucitar la cuota revertida: conservar silenciosamente el estado revertido (OLD).
  IF NOT v_has_completed_on_date THEN
    NEW.paid_amount := OLD.paid_amount;
    NEW.pending_amount := OLD.pending_amount;
    NEW.status := OLD.status;
    NEW.last_payment_date := OLD.last_payment_date;
  END IF;

  RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION private.guard_installment_reversed_resurrection() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_installments_guard_reversed_resurrection ON public.installments;
CREATE TRIGGER trg_installments_guard_reversed_resurrection
  BEFORE UPDATE ON public.installments
  FOR EACH ROW
  EXECUTE FUNCTION private.guard_installment_reversed_resurrection();
