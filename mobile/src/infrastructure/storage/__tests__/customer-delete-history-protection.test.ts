import { localStore } from '../local-store';
import { Customer, Installment, Loan, Payment, Route, User } from '../../../core/domain/types';

function assertEqual(actual: any, expected: any, label: string) {
  if (actual !== expected) {
    throw new Error(`[FAIL] ${label}: esperado ${JSON.stringify(expected)}, recibido ${JSON.stringify(actual)}`);
  }
}

async function assertRejects(fn: () => Promise<any>, expectedSubstring: string, label: string) {
  let threw = false;
  try {
    await fn();
  } catch (err: any) {
    threw = true;
    const msg = String(err?.message || err || '');
    if (!msg.includes(expectedSubstring)) {
      throw new Error(`[FAIL] ${label}: mensaje esperado contenía "${expectedSubstring}", recibido "${msg}"`);
    }
  }
  if (!threw) {
    throw new Error(`[FAIL] ${label}: se esperaba rechazo con "${expectedSubstring}", pero completó sin error`);
  }
}

/**
 * Reproduce el escenario exacto de producción en Inversiones FBV (Isabella Bermúdez):
 * - Cliente con 2 créditos históricos pagados:
 *   #00108 (MIGRACION, $300k -> $360k: $180k cartulina + $90k + $90k = +$360k en Base)
 *   #00128 (NUEVO, $100k -> $120k: -$100k + $120k = +$20k neto en Base)
 *   Total aporte histórico real = +$380.000.
 * - Más un déficit operativo previo de -$237.000 (Base real antes del nuevo crédito = +$143.000).
 * - Se desembolsa nuevo crédito #00153 por $400.000 DIARIO (Base baja a -$257.000).
 * - Caso A: Anular solo #00153 -> Base vuelve EXACTAMENTE a +$143.000 y cliente sigue ACTIVO.
 * - Caso B: "Eliminar Cliente" sobre un cliente con historial pagado -> Archiva INACTIVE,
 *   anula solo #00153, NO borra #00108 ni #00128 ni sus pagos, y Base vuelve EXACTAMENTE a +$143.000.
 * - Caso C: "Eliminar Cliente" sobre un cliente NUEVO sin historial pagado -> Hard-delete limpio
 *   que devuelve el 100% del desembolso a la Base en oficina.
 */
async function setupIsabellaProductionScenario() {
  const routeId = 'route-fbv-iso';
  const adminId = 'usr-adm-1';
  const collectorId = 'usr-col-1';
  const today = '2026-12-13';

  const admin: User = {
    id: adminId,
    name: 'Admin FBV',
    username: 'admin',
    email: 'admin@fbv.test',
    role: 'ADMIN',
    isActive: true,
    assignedRouteIds: [routeId],
    createdAt: '2026-11-12',
  };

  const route: Route = {
    id: routeId,
    name: 'Galeria',
    code: 'R-01',
    collectorId,
    isActive: true,
    initialCashBase: 0,
    targetAdministrative: 0,
    expectedCustomersCount: 10,
    createdAt: '2026-11-12',
  };

  const isabella: Customer = {
    id: 'cust-isabella-hist',
    fullName: 'Isabella Bermúdez',
    documentNumber: '100331786',
    phone: '3046482271',
    address: 'Centro',
    neighborhood: 'Galeria',
    city: 'Barranquilla',
    occupation: 'Comerciante',
    status: 'ACTIVE',
    routeId,
    assignedCollectorId: collectorId,
    references: [],
    createdAt: '2026-11-12',
    updatedAt: '2026-11-12',
  };

  // Crédito migrado #00108 ($300k -> $360k, 100% pagado: $180k papel + $90k + $90k = +$360.000 en Base)
  const loan108: Loan = {
    id: 'loan-108',
    loanNumber: '#00108',
    customerId: isabella.id,
    routeId,
    collectorId,
    principal: 300000,
    interestRate: 0.2,
    interestType: 'FLAT_INITIAL_CAPITAL',
    interestAmount: 60000,
    totalAgreed: 360000,
    installmentCount: 4,
    installmentAmount: 90000,
    frequency: 'WEEKLY',
    startDate: '2026-10-29',
    endDate: '2026-11-26',
    status: 'PAID',
    notes: 'Migrado de cartulina física a digital (2/4 cuotas pagadas en papel)',
    createdAt: '2026-10-29',
    updatedAt: '2026-11-23',
  };

  const insts108: Installment[] = [1, 2, 3, 4].map((n) => ({
    id: `inst-108-${n}`,
    loanId: loan108.id,
    installmentNumber: n,
    dueDate: `2026-11-0${n}`,
    expectedAmount: 90000,
    paidAmount: 90000,
    pendingAmount: 0,
    status: 'PAGADA',
  }));

  // Crédito regular #00128 ($100k -> $120k, 100% pagado: -$100k + $120k = +$20.000 neto en Base)
  const loan128: Loan = {
    id: 'loan-128',
    loanNumber: '#00128',
    customerId: isabella.id,
    routeId,
    collectorId,
    principal: 100000,
    interestRate: 0.2,
    interestType: 'FLAT_INITIAL_CAPITAL',
    interestAmount: 20000,
    totalAgreed: 120000,
    installmentCount: 1,
    installmentAmount: 120000,
    frequency: 'FIXED_DATE',
    startDate: '2026-11-23',
    endDate: '2026-11-29',
    status: 'PAID',
    createdAt: '2026-11-23',
    updatedAt: '2026-11-29',
  };

  const insts128: Installment[] = [
    {
      id: 'inst-128-1',
      loanId: loan128.id,
      installmentNumber: 1,
      dueDate: '2026-11-29',
      expectedAmount: 120000,
      paidAmount: 120000,
      pendingAmount: 0,
      status: 'PAGADA',
    },
  ];

  const payments: Payment[] = [
    {
      id: 'pay-108-1',
      idempotencyKey: 'idem-108-1',
      loanId: loan108.id,
      customerId: isabella.id,
      collectorId,
      sessionId: 'ses-2026-11-15',
      amountReceived: 90000,
      paymentMethod: 'CASH',
      installmentsBreakdown: [
        {
          installmentId: 'inst-108-3',
          installmentNumber: 3,
          amountApplied: 90000,
          previousPending: 90000,
          newPending: 0,
          resultingStatus: 'PAGADA',
        },
      ],
      status: 'COMPLETED',
      createdAt: '2026-11-15 10:00:00',
    },
    {
      id: 'pay-108-2',
      idempotencyKey: 'idem-108-2',
      loanId: loan108.id,
      customerId: isabella.id,
      collectorId,
      sessionId: 'ses-2026-11-23',
      amountReceived: 90000,
      paymentMethod: 'CASH',
      installmentsBreakdown: [
        {
          installmentId: 'inst-108-4',
          installmentNumber: 4,
          amountApplied: 90000,
          previousPending: 90000,
          newPending: 0,
          resultingStatus: 'PAGADA',
        },
      ],
      status: 'COMPLETED',
      createdAt: '2026-11-23 11:00:00',
    },
    {
      id: 'pay-128-1',
      idempotencyKey: 'idem-128-1',
      loanId: loan128.id,
      customerId: isabella.id,
      collectorId,
      sessionId: 'ses-2026-11-29',
      amountReceived: 120000,
      paymentMethod: 'CASH',
      installmentsBreakdown: [
        {
          installmentId: 'inst-128-1',
          installmentNumber: 1,
          amountApplied: 120000,
          previousPending: 120000,
          newPending: 0,
          resultingStatus: 'PAGADA',
        },
      ],
      status: 'COMPLETED',
      createdAt: '2026-11-29 14:00:00',
    },
  ];

  // Retiro previo de oficina de $237.000 para reproducir Base inicial exacta = +$143.000 ($380k - $237k)
  await localStore.restoreFullBackupJSON(
    JSON.stringify({
      users: [admin],
      routes: [route],
      customers: [isabella],
      loans: [loan108, loan128],
      installments: [...insts108, ...insts128],
      payments,
      renewals: [],
      settlements: [
        {
          id: 'set-2026-11-15',
          sessionId: 'ses-2026-11-15',
          routeId,
          date: '2026-11-15',
          collectorId,
          status: 'SETTLED',
          settledAt: '2026-11-15T21:00:00Z',
        },
      ],
      promises: [],
      cashMovements: [
        {
          id: 'cm-disb-128',
          routeId,
          collectorId,
          type: 'EXPENSE',
          category: 'LOAN_DISBURSEMENT',
          amount: 100000,
          referenceId: loan128.id,
          description: 'Desembolso #00128',
          createdAt: '2026-11-23 12:00:00',
        },
        {
          id: 'cm-inj-prev',
          routeId,
          collectorId: adminId,
          type: 'INCOME',
          category: 'CAPITAL_INJECTION',
          amount: 500000,
          description: 'Capital histórico previo en ruta',
          createdAt: '2026-11-12 08:00:00',
        },
        {
          id: 'cm-retiro-prev',
          routeId,
          collectorId: adminId,
          type: 'EXPENSE',
          category: 'RECAUDO_OFICINA',
          amount: 737000,
          description: 'Retiros previos de oficina (neto -237k -> Base inicial +143k)',
          createdAt: '2026-12-01 10:00:00',
        },
      ],
      nonPaymentVisits: [],
      auditLogs: [],
      officeConfig: { ...localStore.getOfficeConfig(), paperworkFeeEnabled: false },
    })
  );

  return { routeId, adminId, collectorId, today, isabella };
}

async function testCancelUnpaidLoanRestoresExactBaseAndPreservesCustomer() {
  const { routeId, adminId, collectorId, today, isabella } = await setupIsabellaProductionScenario();

  const before = localStore.getDailyRouteMetrics(today, routeId);
  assertEqual(before.cashAvailableInHand, 143000, 'Base antes del préstamo erróneo ($380k - $237k)');
  assertEqual(before.activeCapitalInStreet, 0, 'Cartera antes del préstamo erróneo');
  assertEqual(before.totalAdministrativeCapital, 143000, 'Patrimonio antes del préstamo erróneo');

  // 1. Crear préstamo erróneo de $400.000 DIARIO
  const wrong = await localStore.createLoan({
    customerId: isabella.id,
    principal: 400000,
    interestRate: 0.2,
    installmentCount: 30,
    frequency: 'DAILY',
    routeId,
    collectorId,
    todayStr: today,
    callerRole: 'ADMIN',
  });
  assertEqual(wrong.loan.loanNumber, '#00129', 'Consecutivo monotónico #00129 (max #00128 + 1)');

  const afterWrong = localStore.getDailyRouteMetrics(today, routeId);
  assertEqual(afterWrong.cashAvailableInHand, -257000, 'Base baja exactamente $400k (+$143k -> -$257k)');
  assertEqual(afterWrong.activeCapitalInStreet, 480000, 'Cartera sube $480k');
  assertEqual(afterWrong.totalAdministrativeCapital, 223000, 'Patrimonio sube $80k de interés');

  // 2. Anular únicamente el crédito erróneo sin borrar al cliente
  await localStore.cancelLoan({
    loanId: wrong.loan.id,
    reason: 'Modalidad errónea: debía ser semanal',
    userRole: 'ADMIN',
    userId: adminId,
    todayStr: today,
  });

  const afterCancel = localStore.getDailyRouteMetrics(today, routeId);
  assertEqual(afterCancel.cashAvailableInHand, 143000, 'Base vuelve EXACTAMENTE a +$143.000 al anular crédito');
  assertEqual(afterCancel.activeCapitalInStreet, 0, 'Cartera vuelve a $0');
  assertEqual(afterCancel.totalAdministrativeCapital, 143000, 'Patrimonio vuelve a $143.000');
  assertEqual(afterCancel.disbursedToday, 0, 'Desembolsos netos de hoy vuelven a $0');

  const cancelMov = localStore
    .getCashMovements()
    .find((cm) => cm.category === 'LOAN_CANCELLATION' && cm.referenceId === wrong.loan.id);
  assertEqual(cancelMov?.amount, 400000, 'Movimiento LOAN_CANCELLATION exacto por $400.000 para paridad Desktop');

  // 3. Re-crear el crédito correctamente como SEMANAL sobre el mismo cliente
  const right = await localStore.createLoan({
    customerId: isabella.id,
    principal: 400000,
    interestRate: 0.2,
    installmentCount: 4,
    frequency: 'WEEKLY',
    routeId,
    collectorId,
    todayStr: today,
    callerRole: 'ADMIN',
  });
  assertEqual(right.loan.loanNumber, '#00130', 'Consecutivo monotónico #00130 sin repetir #00129');

  const afterRight = localStore.getDailyRouteMetrics(today, routeId);
  assertEqual(afterRight.cashAvailableInHand, -257000, 'Base real tras corregir a semanal = -$257.000 (jamás -$637.000)');
  assertEqual(afterRight.activeCapitalInStreet, 480000, 'Cartera = $480.000');
  assertEqual(afterRight.totalAdministrativeCapital, 223000, 'Patrimonio = $223.000');
}

async function testDeleteCustomerWithPaidHistoryArchivesAndPreservesBase() {
  const { routeId, collectorId, today, isabella } = await setupIsabellaProductionScenario();

  const wrong = await localStore.createLoan({
    customerId: isabella.id,
    principal: 400000,
    interestRate: 0.2,
    installmentCount: 30,
    frequency: 'DAILY',
    routeId,
    collectorId,
    todayStr: today,
    callerRole: 'ADMIN',
  });

  // Incluso si el usuario pulsa "Eliminar Cliente" en lugar de "Anular Crédito":
  const res = await localStore.deleteCustomer(isabella.id, true, undefined, 'ADMIN');
  assertEqual(res.mode, 'ARCHIVED_HISTORY_PRESERVED', 'Cliente con historial pagado se archiva (NO hard-delete)');
  assertEqual(res.cancelledLoanIds?.length, 1, 'Anula únicamente el crédito activo sin abonos');
  assertEqual(res.cancelledLoanIds?.[0], wrong.loan.id, 'Crédito anulado es #00129');

  const storedCust = localStore.getCustomers().find((c) => c.id === isabella.id);
  assertEqual(storedCust?.status, 'INACTIVE', 'Cliente queda archivado INACTIVE');
  assertEqual(
    localStore.getPendingDeletedCustomerIds().includes(isabella.id),
    false,
    'Cliente archivado NO entra en lápidas de borrado físico'
  );

  // Historial pagado (#00108, #00128 y 3 pagos) 100% intacto
  assertEqual(localStore.getLoans().filter((l) => l.status === 'PAID').length, 2, 'Los 2 créditos pagados siguen intactos');
  assertEqual(localStore.getPayments().filter((p) => p.status === 'COMPLETED').length, 3, 'Los 3 pagos históricos siguen intactos');

  const afterArchive = localStore.getDailyRouteMetrics(today, routeId);
  assertEqual(afterArchive.cashAvailableInHand, 143000, 'Base en oficina vuelve EXACTAMENTE a +$143.000 (jamás -$237.000)');
  assertEqual(afterArchive.activeCapitalInStreet, 0, 'Cartera vuelve a $0');
  assertEqual(afterArchive.totalAdministrativeCapital, 143000, 'Patrimonio operativo vuelve a $143.000');
}

async function testDeleteFreshCustomerWithoutHistoryStillHardDeletesCleanly() {
  const { routeId, collectorId, today } = await setupIsabellaProductionScenario();

  const fresh = await localStore.createCustomer({
    fullName: 'Cliente Nuevo Equivocado',
    documentNumber: '999888777',
    phone: '3001112233',
    address: 'Calle 1',
    neighborhood: 'Centro',
    routeId,
    todayStr: today,
  });

  await localStore.createLoan({
    customerId: fresh.id,
    principal: 200000,
    interestRate: 0.2,
    installmentCount: 20,
    frequency: 'DAILY',
    routeId,
    collectorId,
    todayStr: today,
    callerRole: 'ADMIN',
  });

  const withLoan = localStore.getDailyRouteMetrics(today, routeId);
  assertEqual(withLoan.cashAvailableInHand, -57000, 'Base con préstamo nuevo $200k = -$57.000');

  const res = await localStore.deleteCustomer(fresh.id, true, undefined, 'ADMIN');
  assertEqual(res.mode, 'HARD_DELETED', 'Cliente nuevo sin pagos históricos sí hace borrado definitivo');
  assertEqual(localStore.getCustomers().some((c) => c.id === fresh.id), false, 'Cliente nuevo removido por completo');

  const afterDel = localStore.getDailyRouteMetrics(today, routeId);
  assertEqual(afterDel.cashAvailableInHand, 143000, 'Base restaurada exactamente a +$143.000');
  assertEqual(afterDel.activeCapitalInStreet, 0, 'Cartera en $0');
}

async function testCancelLoanGuardsAgainstPaymentsAndClosedSettlement() {
  const { routeId, adminId, collectorId, today, isabella } = await setupIsabellaProductionScenario();

  const loanRes = await localStore.createLoan({
    customerId: isabella.id,
    principal: 100000,
    interestRate: 0.2,
    installmentCount: 4,
    frequency: 'WEEKLY',
    routeId,
    collectorId,
    todayStr: today,
    callerRole: 'ADMIN',
  });

  await localStore.recordPayment({
    loanId: loanRes.loan.id,
    amountReceived: 30000,
    paymentMethod: 'CASH',
    collectorId,
    todayStr: today,
    idempotencyKey: 'pay-guard-test',
  });

  await assertRejects(
    () =>
      localStore.cancelLoan({
        loanId: loanRes.loan.id,
        reason: 'Intento con abono',
        userRole: 'ADMIN',
        userId: adminId,
        todayStr: today,
      }),
    'abono(s) aplicado(s)',
    'cancelLoan bloquea crédito con abonos aplicados'
  );

  await assertRejects(
    () => localStore.deleteCustomer(isabella.id, true, undefined, 'ADMIN'),
    'crédito activo con abonos',
    'deleteCustomer bloquea archivar si el crédito activo tiene abonos'
  );
}

export const customerDeleteHistoryProtectionTests = testCancelUnpaidLoanRestoresExactBaseAndPreservesCustomer()
  .then(() => testDeleteCustomerWithPaidHistoryArchivesAndPreservesBase())
  .then(() => testDeleteFreshCustomerWithoutHistoryStillHardDeletesCleanly())
  .then(() => testCancelLoanGuardsAgainstPaymentsAndClosedSettlement())
  .then(() => {
    console.log('✅ Test de protección de historial pagado, anulación limpia de crédito y consecutivo monotónico superado al 100%');
  });
