import { localStore } from '../local-store';
import { Customer, Installment, Loan, Payment, Route } from '../../../core/domain/types';

function assertEqual<T>(actual: T, expected: T, message: string): void {
  if (actual !== expected) {
    throw new Error(`${message} (actual=${String(actual)}, expected=${String(expected)})`);
  }
}

async function runMultiRouteMetricsAndCardsTests(): Promise<void> {
  const calendarSunday = '2026-12-27';
  const monday = '2026-12-28';

  const routes: Route[] = [
    {
      id: 'route-galeria',
      name: 'Galería',
      code: 'R1',
      collectorId: 'usr-col-1',
      targetAdministrative: 2000000,
      initialCashBase: 211000,
      isActive: true,
      createdAt: '2026-12-01',
    },
    {
      id: 'route-pello',
      name: 'pello',
      code: 'R2',
      collectorId: 'usr-col-2',
      targetAdministrative: 500000,
      initialCashBase: 400000,
      isActive: true,
      createdAt: '2026-12-27',
    },
    {
      id: 'route-vacia',
      name: 'Ruta Nueva Vacía',
      code: 'R3',
      collectorId: 'usr-col-3',
      targetAdministrative: 0,
      initialCashBase: 0,
      isActive: true,
      createdAt: '2026-12-27',
    },
  ];

  const customers: Customer[] = [
    {
      id: 'c-gal-1',
      fullName: 'Melissa Mora',
      documentNumber: 'DOC-G1',
      phone: '3001111111',
      address: 'Calle 1',
      neighborhood: 'Centro',
      city: 'Valledupar',
      occupation: 'Comerciante',
      routeId: 'route-galeria',
      assignedCollectorId: 'usr-col-1',
      status: 'ACTIVE',
      createdAt: '2026-12-10',
      updatedAt: '2026-12-10',
      references: [],
    },
    {
      id: 'c-pel-1',
      fullName: 'Cliente Pello',
      documentNumber: 'DOC-P1',
      phone: '3002222222',
      address: 'Calle 2',
      neighborhood: 'Norte',
      city: 'Valledupar',
      occupation: 'Tendero',
      routeId: 'route-pello',
      assignedCollectorId: 'usr-col-2',
      status: 'ACTIVE',
      createdAt: '2026-12-27',
      updatedAt: '2026-12-27',
      references: [],
    },
  ];

  // Ruta 1 (Galería): 1 préstamo migrado ($120k total, $90k pendiente tras cobro $30k el lunes 2026-12-28)
  // Ruta 2 (pello): 1 préstamo nuevo de $100k al 20% ($120k total pendiente) desembolsado el 2026-12-27 -> Base = 400k - 100k = 300k
  // Ruta 3 (vacía): 0 préstamos, 0 base -> todo exactamente $0
  const loans: Loan[] = [
    {
      id: 'loan-gal-1',
      loanNumber: '#00144',
      customerId: 'c-gal-1',
      routeId: 'route-galeria',
      collectorId: 'usr-col-1',
      principal: 100000,
      interestRate: 0.2,
      interestType: 'FLAT_INITIAL_CAPITAL',
      interestAmount: 20000,
      totalAgreed: 120000,
      installmentCount: 4,
      installmentAmount: 30000,
      frequency: 'DAILY',
      startDate: '2026-12-20',
      endDate: '2026-12-30',
      status: 'ACTIVE',
      notes: 'Migrado de cartulina física',
      createdAt: '2026-12-20',
      updatedAt: '2026-12-28',
    },
    {
      id: 'loan-pel-1',
      loanNumber: '#00201',
      customerId: 'c-pel-1',
      routeId: 'route-pello',
      collectorId: 'usr-col-2',
      principal: 100000,
      interestRate: 0.2,
      interestType: 'FLAT_INITIAL_CAPITAL',
      interestAmount: 20000,
      totalAgreed: 120000,
      installmentCount: 4,
      installmentAmount: 30000,
      frequency: 'DAILY',
      startDate: calendarSunday,
      endDate: '2026-12-31',
      status: 'ACTIVE',
      createdAt: `${calendarSunday}T18:00:00`,
      updatedAt: `${calendarSunday}T18:00:00`,
    },
  ];

  const installments: Installment[] = [
    {
      id: 'inst-gal-1',
      loanId: 'loan-gal-1',
      installmentNumber: 1,
      dueDate: monday,
      expectedAmount: 30000,
      paidAmount: 30000,
      pendingAmount: 0,
      status: 'PAGADA',
      lastPaymentDate: monday,
    },
    {
      id: 'inst-gal-2',
      loanId: 'loan-gal-1',
      installmentNumber: 2,
      dueDate: '2026-12-29',
      expectedAmount: 90000,
      paidAmount: 0,
      pendingAmount: 90000,
      status: 'PENDIENTE',
    },
    {
      id: 'inst-pel-1',
      loanId: 'loan-pel-1',
      installmentNumber: 1,
      dueDate: monday,
      expectedAmount: 120000,
      paidAmount: 0,
      pendingAmount: 120000,
      status: 'PENDIENTE',
    },
  ];

  const payments: Payment[] = [
    {
      id: 'pay-gal-mon',
      loanId: 'loan-gal-1',
      customerId: 'c-gal-1',
      collectorId: 'usr-col-1',
      sessionId: `session-${monday}-route-galeria`,
      amountReceived: 30000,
      paymentMethod: 'CASH',
      status: 'COMPLETED',
      idempotencyKey: 'idem-pay-gal-mon',
      createdAt: `${monday} 10:01:07`,
      installmentsBreakdown: [
        {
          installmentId: 'inst-gal-1',
          installmentNumber: 1,
          amountApplied: 30000,
          previousPending: 30000,
          newPending: 0,
          resultingStatus: 'PAGADA',
        },
      ],
    },
  ];

  await localStore.restoreFullBackupJSON(
    JSON.stringify({
      version: '1.0',
      officeConfig: {
        ...localStore.getOfficeConfig(),
        officeId: 'off-fbv-multi-test',
        companyName: 'Inversiones FBV Test',
        excludeSundays: true,
        paperworkFeeEnabled: false,
        activeOperatingDateByRoute: {
          'route-galeria': monday,
        },
        activeOperatingDateMeta: {
          'route-galeria': { date: monday, updatedAt: '2026-12-27T14:55:15.725Z' },
        },
      },
      routes,
      customers,
      loans,
      installments,
      payments,
      cashMovements: [
        {
          id: 'cm-pel-disb',
          routeId: 'route-pello',
          type: 'EXPENSE',
          category: 'LOAN_DISBURSEMENT',
          amount: 100000,
          description: 'Desembolso nuevo crédito #00201',
          referenceId: 'loan-pel-1',
          createdAt: `${calendarSunday}T18:00:00`,
        },
      ],
      settlements: [
        {
          id: 'set-gal-sat',
          routeId: 'route-galeria',
          collectorId: 'usr-col-1',
          date: '2026-12-26',
          status: 'SETTLED',
          totalCollected: 155000,
          totalCash: 155000,
          totalDigital: 0,
          totalDisbursed: 0,
          totalExpenses: 0,
          netBalance: 155000,
          createdAt: '2026-12-27T09:55:15.716',
        },
      ],
      promises: [],
      renewals: [],
      nonPaymentVisits: [],
      auditLogs: [],
      activeSession: {
        id: `session-${monday}-route-galeria`,
        routeId: 'route-galeria',
        date: monday,
        collectorId: 'usr-col-1',
        status: 'OPEN',
        startTime: '07:30:00',
        expectedCollection: 30000,
        collectedAmount: 30000,
        expectedCustomersCount: 1,
        visitedCustomersCount: 1,
      },
    })
  );

  // 1. Verificar jornadas independientes por ruta
  assertEqual(
    localStore.getOperatingDateForRoute('route-galeria', calendarSunday),
    monday,
    'Galería debe conservar su jornada del lunes 2026-12-28'
  );
  assertEqual(
    localStore.getOperatingDateForRoute('route-pello', calendarSunday),
    calendarSunday,
    'pello recién creada debe operar en 2026-12-27'
  );
  assertEqual(
    localStore.getOperatingDateForRoute('route-vacia', calendarSunday),
    calendarSunday,
    'Ruta vacía debe operar en 2026-12-27'
  );

  // 1b. Antes de cambiar la sesión de pello al reloj actual, Galería (cobro lunes) y pello (desembolso domingo) están pendientes
  const pendingBeforeSwitch = localStore.getPendingSettlementsSummary(calendarSunday, 'ALL');
  assertEqual(
    pendingBeforeSwitch.pendingRoutesCount,
    2,
    'Galería (cobro $30k lunes) y pello (desembolso $100k domingo) tienen movimientos sin liquidar; ruta vacía no cuenta'
  );
  const pendingVaciaBefore = localStore.getPendingSettlementsSummary(calendarSunday, 'route-vacia');
  assertEqual(pendingVaciaBefore.pendingRoutesCount, 0, 'Ruta vacía sin movimientos debe reportar 0 pendientes');

  // 2. Cambiar a pello y volver a Galería: NUNCA pisar la fecha 2026-12-28 de Galería
  await localStore.reconcileSessionForActiveRoute('route-pello');
  assertEqual(
    localStore.getOperatingDateForRoute('route-galeria', calendarSunday),
    monday,
    'Seleccionar pello no debe alterar la jornada guardada de Galería'
  );

  await localStore.reconcileSessionForActiveRoute('route-galeria');
  assertEqual(
    localStore.getActiveSession().date,
    monday,
    'Al volver a seleccionar Galería desde pello, debe restaurar su jornada 2026-12-28'
  );

  // 3. Verificar que cada ruta devuelve sus métricas reales independientes (sin copiar valores de otra ruta)
  const mGal = localStore.getDailyRouteMetrics(
    localStore.getOperatingDateForRoute('route-galeria', calendarSunday),
    'route-galeria'
  );
  const mPel = localStore.getDailyRouteMetrics(
    localStore.getOperatingDateForRoute('route-pello', calendarSunday),
    'route-pello'
  );
  const mVac = localStore.getDailyRouteMetrics(
    localStore.getOperatingDateForRoute('route-vacia', calendarSunday),
    'route-vacia'
  );

  assertEqual(mGal.activeCapitalInStreet, 90000, 'Galería cartera en calle debe ser $90.000');
  assertEqual(mGal.cashAvailableInHand, 241000, 'Galería base en caja debe ser $211.000 + $30.000 = $241.000');
  assertEqual(mGal.totalAdministrativeCapital, 331000, 'Galería patrimonio debe ser $331.000');
  assertEqual(mGal.collectedToday, 30000, 'Galería cobrado hoy debe ser $30.000');

  assertEqual(mPel.activeCapitalInStreet, 120000, 'pello cartera en calle debe ser $120.000');
  assertEqual(mPel.cashAvailableInHand, 300000, 'pello base en caja debe ser $400.000 - $100.000 = $300.000');
  assertEqual(mPel.totalAdministrativeCapital, 420000, 'pello patrimonio debe ser $420.000');
  assertEqual(mPel.collectedToday, 0, 'pello cobrado hoy debe ser $0');

  assertEqual(mVac.activeCapitalInStreet, 0, 'Ruta vacía cartera debe ser $0 (nunca copiar total)');
  assertEqual(mVac.cashAvailableInHand, 0, 'Ruta vacía base debe ser $0');
  assertEqual(mVac.totalAdministrativeCapital, 0, 'Ruta vacía patrimonio debe ser $0');
  assertEqual(mVac.collectedToday, 0, 'Ruta vacía cobrado hoy debe ser $0');

  // 4. Consolidado "Todas las Rutas" debe sumar cada ruta en su propia jornada activa:
  // Incluso cuando fallbackTodayStr es domingo 2026-12-27, NO pierde los $30.000 cobrados en Galería (lunes 2026-12-28)
  const consolidated = localStore.getConsolidatedActiveMetrics(calendarSunday);
  assertEqual(consolidated.collectedToday, 30000, 'Consolidado Cobrado hoy debe incluir $30.000 de Galería');
  assertEqual(consolidated.activeCapitalInStreet, 210000, 'Consolidado Cartera en calle = 90k + 120k + 0');
  assertEqual(consolidated.cashAvailableInHand, 541000, 'Consolidado Base en oficina = 241k + 300k + 0');
  assertEqual(consolidated.totalAdministrativeCapital, 751000, 'Consolidado Patrimonio = 331k + 420k + 0');

  // 5. Verificar resumen por período (Hoy / Ayer / 7 días / Este mes / Histórico) y liquidaciones pendientes reales
  const todayGlobal = localStore.getCollectedSummaryForPeriod('TODAY', calendarSunday, 'ALL');
  assertEqual(todayGlobal.amount, 30000, 'Período TODAY consolidado debe sumar $30.000 de Galería');
  assertEqual(todayGlobal.count, 1, 'Período TODAY consolidado debe contar 1 cobro');

  const todayPello = localStore.getCollectedSummaryForPeriod('TODAY', calendarSunday, 'route-pello');
  assertEqual(todayPello.amount, 0, 'Período TODAY para pello debe ser $0');

  const weekGaleria = localStore.getCollectedSummaryForPeriod('WEEK', monday, 'route-galeria');
  assertEqual(weekGaleria.amount, 30000, 'Período WEEK para Galería (ref lunes) incluye pago del lunes');

  const monthAll = localStore.getCollectedSummaryForPeriod('MONTH', monday, 'ALL');
  assertEqual(monthAll.amount, 30000, 'Período MONTH consolidado suma pagos del mes');

  const allTime = localStore.getCollectedSummaryForPeriod('ALL', calendarSunday, 'ALL');
  assertEqual(allTime.amount, 30000, 'Período ALL consolidado suma histórico');

  const pendingGaleria = localStore.getPendingSettlementsSummary(monday, 'route-galeria');
  assertEqual(pendingGaleria.pendingRoutesCount, 1, 'Galería con abono de $30k sin liquidar debe reportar 1 pendiente');
  const pendingVacia = localStore.getPendingSettlementsSummary(monday, 'route-vacia');
  assertEqual(pendingVacia.pendingRoutesCount, 0, 'Ruta vacía sin movimientos debe reportar 0 pendientes');

  console.log('✅ multi-route-metrics-and-cards.test.ts: ALL PASSED (per-route isolation + cross-date consolidated totals + period/settlements summary)');
}

export const multiRouteMetricsAndCardsTests = runMultiRouteMetricsAndCardsTests();
