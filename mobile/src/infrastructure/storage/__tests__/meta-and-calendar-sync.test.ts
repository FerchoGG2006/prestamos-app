import { localStore } from '../local-store';
import { getLocalTodayStr, addDaysToDate } from '../../../core/domain/calculator';
import { Customer, Installment, Loan, Route } from '../../../core/domain/types';

function assertEqual<T>(actual: T, expected: T, message: string): void {
  if (actual !== expected) {
    throw new Error(`${message} (actual=${String(actual)}, expected=${String(expected)})`);
  }
}

async function runMetaAndCalendarSyncTests(): Promise<void> {
  const routeId = 'rt-spec026';
  const collectorId = 'usr-col-026';

  const route: Route = {
    id: routeId,
    name: 'Ruta Spec 026',
    code: 'R026',
    collectorId,
    targetAdministrative: 1000000,
    initialCashBase: 200000,
    isActive: true,
    createdAt: '2026-12-01',
  };

  // Clientes:
  // 1) Adelantado total: pagó la cuota del 2026-12-16 el 2026-12-13 ($10.000, ADELANTADA)
  // 2) Adelantado parcial: abonó $4.000 el 2026-12-14 a la cuota del 2026-12-16 ($10.000 -> pending $6.000)
  // 3) Normal hoy: cuota del 2026-12-16 ($15.000) sin pagar -> luego se paga hoy y debe seguir en Meta
  // 4) Diario adelantado al futuro (sin cuota hoy, próxima pendiente 2026-12-18) -> aporta $0
  const mkCust = (id: string, name: string): Customer => ({
    id,
    fullName: name,
    documentNumber: `DOC-${id}`,
    phone: '3001112233',
    address: 'Calle 1',
    neighborhood: 'Centro',
    city: 'Valledupar',
    occupation: 'Comerciante',
    routeId,
    assignedCollectorId: collectorId,
    status: 'ACTIVE',
    createdAt: '2026-12-01',
    updatedAt: '2026-12-01',
    references: [],
  });

  const customers: Customer[] = [
    mkCust('c-full-pre', 'Bryan Adelantado Total'),
    mkCust('c-part-pre', 'Ana Adelantada Parcial'),
    mkCust('c-due-today', 'Carlos Normal Hoy'),
    mkCust('c-future-daily', 'Pedro Futuro Diario'),
  ];

  const loans: Loan[] = [
    {
      id: 'l-full-pre',
      loanNumber: '#02601',
      customerId: 'c-full-pre',
      routeId,
      collectorId,
      principal: 100000,
      interestRate: 0.2,
      interestType: 'FLAT_INITIAL_CAPITAL',
      interestAmount: 20000,
      totalAgreed: 120000,
      installmentCount: 12,
      installmentAmount: 10000,
      frequency: 'DAILY',
      startDate: '2026-12-10',
      endDate: '2026-12-24',
      status: 'ACTIVE',
      createdAt: '2026-12-10',
      updatedAt: '2026-12-13',
    },
    {
      id: 'l-part-pre',
      loanNumber: '#02602',
      customerId: 'c-part-pre',
      routeId,
      collectorId,
      principal: 100000,
      interestRate: 0.2,
      interestType: 'FLAT_INITIAL_CAPITAL',
      interestAmount: 20000,
      totalAgreed: 120000,
      installmentCount: 12,
      installmentAmount: 10000,
      frequency: 'DAILY',
      startDate: '2026-12-10',
      endDate: '2026-12-24',
      status: 'ACTIVE',
      createdAt: '2026-12-10',
      updatedAt: '2026-12-14',
    },
    {
      id: 'l-due-today',
      loanNumber: '#02603',
      customerId: 'c-due-today',
      routeId,
      collectorId,
      principal: 150000,
      interestRate: 0.2,
      interestType: 'FLAT_INITIAL_CAPITAL',
      interestAmount: 30000,
      totalAgreed: 180000,
      installmentCount: 12,
      installmentAmount: 15000,
      frequency: 'DAILY',
      startDate: '2026-12-10',
      endDate: '2026-12-24',
      status: 'ACTIVE',
      createdAt: '2026-12-10',
      updatedAt: '2026-12-15',
    },
    {
      id: 'l-future-daily',
      loanNumber: '#02604',
      customerId: 'c-future-daily',
      routeId,
      collectorId,
      principal: 100000,
      interestRate: 0.2,
      interestType: 'FLAT_INITIAL_CAPITAL',
      interestAmount: 20000,
      totalAgreed: 120000,
      installmentCount: 12,
      installmentAmount: 10000,
      frequency: 'DAILY',
      startDate: '2026-12-10',
      endDate: '2026-12-24',
      status: 'ACTIVE',
      createdAt: '2026-12-10',
      updatedAt: '2026-12-15',
    },
  ];

  const evalDate = '2026-12-16';
  const installments: Installment[] = [
    // 1) Adelantado total: cuota de hoy ya pagada el 12-13 ($0 esperado hoy)
    {
      id: 'l-full-pre-c1',
      loanId: 'l-full-pre',
      installmentNumber: 1,
      dueDate: evalDate,
      expectedAmount: 10000,
      paidAmount: 10000,
      pendingAmount: 0,
      status: 'ADELANTADA',
      lastPaymentDate: '2026-12-13',
    },
    {
      id: 'l-full-pre-c2',
      loanId: 'l-full-pre',
      installmentNumber: 2,
      dueDate: '2026-12-17',
      expectedAmount: 10000,
      paidAmount: 0,
      pendingAmount: 10000,
      status: 'PENDIENTE',
    },
    // 2) Adelantado parcial: cuota de hoy $10k con $4k adelantados el 12-14 -> solo $6k esperados hoy
    {
      id: 'l-part-pre-c1',
      loanId: 'l-part-pre',
      installmentNumber: 1,
      dueDate: evalDate,
      expectedAmount: 10000,
      paidAmount: 4000,
      pendingAmount: 6000,
      status: 'PARCIAL',
      lastPaymentDate: '2026-12-14',
    },
    // 3) Normal hoy: cuota de hoy $15k pendiente -> $15k esperados hoy
    {
      id: 'l-due-today-c1',
      loanId: 'l-due-today',
      installmentNumber: 1,
      dueDate: evalDate,
      expectedAmount: 15000,
      paidAmount: 0,
      pendingAmount: 15000,
      status: 'PENDIENTE',
    },
    // 4) Diario sin cuota hoy cuya próxima pendiente es futura (2026-12-18) -> $0 esperado hoy
    {
      id: 'l-future-daily-c1',
      loanId: 'l-future-daily',
      installmentNumber: 1,
      dueDate: '2026-12-18',
      expectedAmount: 10000,
      paidAmount: 0,
      pendingAmount: 10000,
      status: 'PENDIENTE',
    },
  ];

  await localStore.restoreFullBackupJSON(
    JSON.stringify({
      officeConfig: {
        ...localStore.getOfficeConfig(),
        officeId: 'off-spec026',
        companyName: 'Oficina Spec 026',
        excludeSundays: true,
        paperworkFeeEnabled: false,
      },
      routes: [route],
      customers,
      loans,
      installments,
      payments: [],
      renewals: [],
      settlements: [],
      promises: [],
      cashMovements: [],
    })
  );
  await localStore.renewCollectionDayAfterSettlement(evalDate, { routeId, collectorId });

  // 1) Antes de cobrar hoy: Meta = $0 (full-pre) + $6.000 (part-pre) + $15.000 (due-today) + $0 (future-daily) = $21.000
  const metricsBefore = localStore.getDailyRouteMetrics(evalDate, routeId);
  assertEqual(
    metricsBefore.expectedDailyGoal,
    21000,
    `Meta antes de cobrar debe ser exactamente $21.000 (actual: ${metricsBefore.expectedDailyGoal})`
  );

  // 2) Cobrar los $15.000 de Carlos y los $6.000 restantes de Ana HOY -> Meta sigue en $21.000 y progreso = 100%!
  await localStore.recordPayment({
    loanId: 'l-due-today',
    amountReceived: 15000,
    paymentMethod: 'CASH',
    collectorId,
    todayStr: evalDate,
  });
  await localStore.recordPayment({
    loanId: 'l-part-pre',
    amountReceived: 6000,
    paymentMethod: 'CASH',
    collectorId,
    todayStr: evalDate,
  });

  const metricsAfter = localStore.getDailyRouteMetrics(evalDate, routeId);
  assertEqual(
    metricsAfter.expectedDailyGoal,
    21000,
    'Cobrar cuotas exigibles hoy debe mantener la Meta en $21.000 sin encogerla'
  );
  assertEqual(metricsAfter.collectedToday, 21000, 'Recaudado hoy debe ser $21.000');
  assertEqual(metricsAfter.progressPercentage, 100, 'Progreso real debe llegar exactamente al 100%');

  // 3) Si Bryan paga por adelantado su cuota del 12-17 HOY, la Meta del 12-17 mañana debe ser $0
  await localStore.recordPayment({
    loanId: 'l-full-pre',
    amountReceived: 10000,
    paymentMethod: 'CASH',
    collectorId,
    todayStr: evalDate,
  });
  const tomorrowMetrics = localStore.getDailyRouteMetrics('2026-12-17', routeId);
  assertEqual(
    tomorrowMetrics.expectedDailyGoal,
    0,
    'Cuota del 2026-12-17 adelantada el 2026-12-16 debe aportar $0 a la Meta del 2026-12-17'
  );

  // 4) Calendario operativo: cerrar sábado 2026-12-26 (excludeSundays=true) salta domingo 12-27 y abre lunes 12-28
  const nextAfterSat = localStore.computeNextOperatingDateAfterSettlement('2026-12-26', routeId, '2026-12-26');
  assertEqual(nextAfterSat, '2026-12-28', 'Cerrar sábado con excludeSundays=true debe saltar domingo y abrir lunes');

  // 5) Cerrar una fecha pasada (2026-12-15) cuando hoy real es 2026-12-25 y 12-16..12-24 están vacíos -> salta directo a 2026-12-25
  //    (En este store 2026-12-16 SÍ tiene pagos de prueba, así que primero debe abrir 2026-12-16; y tras cerrar 2026-12-16 con 12-17..12-24 vacíos, salta a 2026-12-25!)
  const nextWhen16HasPayments = localStore.computeNextOperatingDateAfterSettlement('2026-12-15', routeId, '2026-12-25');
  assertEqual(
    nextWhen16HasPayments,
    '2026-12-16',
    'Si 2026-12-16 tiene cobros sin liquidar, debe abrir 2026-12-16 para no perder caja'
  );
  const nextWhen17to24Empty = localStore.computeNextOperatingDateAfterSettlement('2026-12-16', routeId, '2026-12-25');
  assertEqual(
    nextWhen17to24Empty,
    '2026-12-25',
    'Si 2026-12-17..12-24 están vacíos sin movimientos, debe saltar directo al calendario real (2026-12-25)'
  );

  // 6) Auto-reconciliación al abrir app con jornada pasada vacía (ej. 9 días atrás sin movimientos): auto-alinea a hoy real
  const realToday = getLocalTodayStr();
  const nineDaysAgo = addDaysToDate(realToday, -9);
  await localStore.restoreFullBackupJSON(
    JSON.stringify({
      officeConfig: {
        ...localStore.getOfficeConfig(),
        officeId: 'off-fbv-heal',
        companyName: 'Inversiones FBV Simulado',
        excludeSundays: true,
        activeOperatingDateByRoute: { [routeId]: nineDaysAgo },
      },
      routes: [route],
      customers: [],
      loans: [],
      installments: [],
      payments: [],
      renewals: [],
      settlements: [],
      promises: [],
      cashMovements: [],
    })
  );
  await localStore.renewCollectionDayAfterSettlement(nineDaysAgo, { routeId, collectorId });
  await localStore.reconcileSessionForActiveRoute(routeId);
  assertEqual(
    localStore.getActiveSession().date,
    realToday,
    `Jornada pasada vacía (${nineDaysAgo}) debe auto-alinearse a hoy real (${realToday})`
  );

  console.log('✅ Todas las pruebas de Spec 026 (Meta sin adelantadas + calendario sin desfase) pasaron al 100%.');
}

export const metaAndCalendarSyncTests = runMetaAndCalendarSyncTests();
