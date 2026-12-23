import { localStore } from '../local-store';
import {
  computeDefaultFirstDueDate,
  getNextAgreedWeekdayDate,
  validateAgreedFirstDueDate,
} from '../../../core/domain/calculator';
import { findPotentialDuplicateCustomers } from '../../../core/utils/customer-duplicates';
import { Customer, Route, User } from '../../../core/domain/types';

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

async function setupBasePortfolio(today = '2026-12-16') {
  // 2026-12-16 es Miércoles
  const routeId = 'route-spec025';
  const adminId = 'usr-adm-025';
  const collectorId = 'usr-col-025';

  const admin: User = {
    id: adminId,
    name: 'Admin 025',
    username: 'admin025',
    email: 'admin025@test.local',
    role: 'ADMIN',
    isActive: true,
    assignedRouteIds: [routeId],
    createdAt: today,
  };
  const collector: User = {
    id: collectorId,
    name: 'Cobrador 025',
    username: 'col025',
    email: 'col025@test.local',
    role: 'COBRADOR',
    routeId,
    isActive: true,
    assignedRouteIds: [routeId],
    createdAt: today,
  };
  const route: Route = {
    id: routeId,
    name: 'Ruta 025',
    code: 'R-025',
    collectorId,
    isActive: true,
    initialCashBase: 0,
    targetAdministrative: 0,
    expectedCustomersCount: 10,
    createdAt: today,
  };
  const customer: Customer = {
    id: 'cust-isabella-025',
    fullName: 'Isabella Bermúdez',
    documentNumber: '100331786',
    phone: '3046482271',
    whatsappPhone: '573046482271',
    address: 'Centro',
    neighborhood: 'Galería',
    city: 'Barranquilla',
    occupation: 'Comerciante',
    status: 'ACTIVE',
    routeId,
    assignedCollectorId: collectorId,
    references: [],
    createdAt: today,
    updatedAt: today,
  };

  await localStore.restoreFullBackupJSON(
    JSON.stringify({
      version: 2,
      officeConfig: {
        officeId: 'off-spec025-test',
        companyName: 'Oficina Test 025',
        paperworkFeeEnabled: false,
        paperworkRate: 5000,
        excludeSundays: true,
        allowRouteNewLoans: true,
        maxNewLoanLimit: 1000000,
      },
      users: [admin, collector],
      routes: [route],
      customers: [customer],
      loans: [],
      installments: [],
      payments: [],
      renewals: [],
      settlements: [],
      promises: [],
      cashMovements: [
        {
          id: 'cm-init-base-025',
          routeId,
          collectorId: adminId,
          type: 'INCOME',
          category: 'CAPITAL_INJECTION',
          amount: 1000000,
          description: 'Base inicial de prueba',
          createdAt: `${today} 08:00:00`,
        },
      ],
      nonPaymentVisits: [],
      auditLogs: [],
      activeSession: {
        id: `ses-${today}`,
        routeId,
        collectorId,
        date: today,
        status: 'OPEN',
        startTime: '08:00:00',
        expectedCollection: 0,
        collectedAmount: 0,
        expectedCustomersCount: 1,
        visitedCustomersCount: 0,
      },
    })
  );

  return { routeId, adminId, collectorId, customer, today };
}

async function runTests() {
  // 1. US1 — Fecha acordada Miércoles -> Sábados en Semanal (Admin y Cobrador)
  {
    const { routeId, collectorId, customer, today } = await setupBasePortfolio('2026-12-16');
    // 2026-12-16 es Miércoles (dow=3); Sábado (dow=6) de la misma semana es 2026-12-19
    const agreedSat = getNextAgreedWeekdayDate(today, 6);
    assertEqual(agreedSat, '2026-12-19', 'Miércoles 16 + chip Sáb debe dar Sábado 19');
    // Si hoy fuera Sábado 19, chip Sáb salta +7 días al Sábado 26
    assertEqual(getNextAgreedWeekdayDate('2026-12-19', 6), '2026-12-26', 'Sábado 19 + chip Sáb debe dar Sábado 26');

    // Cobrador crea préstamo el Miércoles 16 para pagar todos los Sábados iniciando Sáb 19
    const res = await localStore.createLoan({
      customerId: customer.id,
      principal: 400000,
      interestRate: 0.2,
      installmentCount: 4,
      frequency: 'WEEKLY',
      firstDueDate: agreedSat,
      routeId,
      collectorId,
      todayStr: today,
      callerRole: 'COBRADOR',
    });

    assertEqual(res.loan.startDate, '2026-12-16', 'startDate conserva la fecha real de desembolso (Miércoles)');
    assertEqual(res.installments.length, 4, 'Debe generar 4 cuotas semanales');
    assertEqual(res.installments[0].dueDate, '2026-12-19', 'Cuota #1 debe caer Sábado 19 dic');
    assertEqual(res.installments[1].dueDate, '2026-12-26', 'Cuota #2 debe caer Sábado 26 dic');
    assertEqual(res.installments[2].dueDate, '2027-01-02', 'Cuota #3 debe caer Sábado 2 ene');
    assertEqual(res.installments[3].dueDate, '2027-01-09', 'Cuota #4 debe caer Sábado 9 ene');
    assertEqual(res.loan.endDate, '2027-01-09', 'endDate coincide con última cuota');

    // Validación de rango seguro para Cobrador (> 45 días bloqueado; anterior a hoy bloqueado)
    const capCheck = validateAgreedFirstDueDate({
      firstDueDateStr: '2027-03-01',
      minDateStr: today,
      isCollector: true,
      excludeSundays: true,
    });
    assertEqual(capCheck.valid, false, 'Cobrador no puede fijar primera cuota a más de 45 días');

    // Domingo ajustado a Lunes si excludeSundays está activo (2026-12-20 es Domingo -> 2026-12-21 Lunes)
    const sundayCheck = validateAgreedFirstDueDate({
      firstDueDateStr: '2026-12-20',
      minDateStr: today,
      isCollector: true,
      excludeSundays: true,
    });
    assertEqual(sundayCheck.valid, true, 'Domingo se normaliza válidamente');
    assertEqual(
      sundayCheck.normalizedDate,
      '2026-12-21',
      'Domingo se ajusta al lunes siguiente con excludeSundays=true'
    );

    // Renovación respetando firstDueDate acordada (Sábado)
    await localStore.recordPayment({
      loanId: res.loan.id,
      collectorId,
      amountReceived: 240000,
      paymentMethod: 'CASH',
      todayStr: today,
    });
    const ren = await localStore.recordRenewal({
      previousLoanId: res.loan.id,
      newPrincipal: 400000,
      interestRate: 0.2,
      installmentCount: 4,
      frequency: 'WEEKLY',
      firstDueDate: '2026-12-19',
      collectorId,
      callerRole: 'COBRADOR',
      todayStr: today,
    });
    const renInsts = localStore.getInstallmentsByLoanId(ren.newLoan.id);
    assertEqual(renInsts[0].dueDate, '2026-12-19', 'Renovación respeta primera cuota acordada (Sábado 19)');
    assertEqual(renInsts[1].dueDate, '2026-12-26', 'Renovación cuota #2 cae Sábado 26');
  }

  // 2. US2 — Editar crédito sin abonos (30 Diario -> 4 Semanal Sábado) con $0 drift en Base + cambio de capital
  {
    const { routeId, adminId, collectorId, customer, today } = await setupBasePortfolio('2026-12-16');
    const created = await localStore.createLoan({
      customerId: customer.id,
      principal: 400000,
      interestRate: 0.2,
      installmentCount: 30,
      frequency: 'DAILY',
      routeId,
      collectorId,
      todayStr: today,
      callerRole: 'ADMIN',
    });

    const baseBeforeEdit = localStore.getDailyRouteMetrics(today, routeId).cashAvailableInHand;
    assertEqual(baseBeforeEdit, 600000, 'Base antes de editar: $1.000.000 - $400.000 = $600.000');

    // Cobrador NO puede editar un crédito
    await assertRejects(
      () =>
        localStore.editUnpaidLoan({
          loanId: created.loan.id,
          principal: 400000,
          interestRate: 0.2,
          installmentCount: 4,
          frequency: 'WEEKLY',
          firstDueDate: '2026-12-19',
          userRole: 'COBRADOR',
          userId: collectorId,
          todayStr: today,
        }),
      'Acceso denegado',
      'Cobrador no puede ejecutar editUnpaidLoan'
    );

    // Admin edita de 30 diarias a 4 semanales los sábados (mismo capital $400k -> $0 drift en Base)
    const edited = await localStore.editUnpaidLoan({
      loanId: created.loan.id,
      principal: 400000,
      interestRate: 0.2,
      installmentCount: 4,
      frequency: 'WEEKLY',
      firstDueDate: '2026-12-19',
      reason: 'Se ingresó diario por error; corresponde semanal sábados',
      userRole: 'ADMIN',
      userId: adminId,
      todayStr: today,
    });

    assertEqual(edited.loan.frequency, 'WEEKLY', 'Modalidad actualizada a WEEKLY');
    assertEqual(edited.loan.installmentCount, 4, 'Cantidad de cuotas actualizada a 4');
    assertEqual(edited.installments.length, 4, 'Solo 4 cuotas activas en el store');
    assertEqual(edited.prunedSurplus, true, 'Debe marcar prunedSurplus=true al bajar de 30 a 4 cuotas');
    assertEqual(
      localStore.getPendingPrunedLoanIds().includes(created.loan.id),
      true,
      'Debe encolar loanId en pendingPrunedLoanIds para poda en Supabase'
    );
    assertEqual(edited.installments[0].dueDate, '2026-12-19', 'Cuota #1 editada cae Sábado 19');
    assertEqual(edited.installments[0].expectedAmount, 120000, 'Valor cuota semanal = $480.000 / 4 = $120.000');
    assertEqual(
      localStore.getDailyRouteMetrics(today, routeId).cashAvailableInHand,
      600000,
      'Base en caja tiene $0 drift cuando capital no cambia'
    );

    // Editar ahora el capital de $400k a $300k -> Base sube exactamente +$100k ($700k)
    await localStore.editUnpaidLoan({
      loanId: created.loan.id,
      principal: 300000,
      interestRate: 0.2,
      installmentCount: 4,
      frequency: 'WEEKLY',
      firstDueDate: '2026-12-19',
      reason: 'Ajuste de capital a $300k',
      userRole: 'ADMIN',
      userId: adminId,
      todayStr: today,
    });
    assertEqual(
      localStore.getDailyRouteMetrics(today, routeId).cashAvailableInHand,
      700000,
      'Al bajar capital de $400k a $300k, Base en caja sube exactamente a $700.000'
    );

    // Registrar 1 abono -> editUnpaidLoan debe bloquearse
    await localStore.recordPayment({
      loanId: created.loan.id,
      collectorId,
      amountReceived: 90000,
      paymentMethod: 'CASH',
      todayStr: today,
    });
    await assertRejects(
      () =>
        localStore.editUnpaidLoan({
          loanId: created.loan.id,
          principal: 300000,
          interestRate: 0.2,
          installmentCount: 6,
          frequency: 'WEEKLY',
          firstDueDate: '2026-12-19',
          userRole: 'ADMIN',
          userId: adminId,
          todayStr: today,
        }),
      'abono(s) aplicado(s)',
      'Crédito con abono aplicado bloquea editUnpaidLoan'
    );

    // US4 — Reprogramar día de pago solo mueve cuotas pendientes (#2..#4), cuota #1 pagada intacta y Base intacta
    const baseBeforeResched = localStore.getDailyRouteMetrics(today, routeId).cashAvailableInHand;
    const inst1Before = localStore.getInstallmentsByLoanId(created.loan.id).find((i) => i.installmentNumber === 1)!;

    await assertRejects(
      () =>
        localStore.rescheduleLoanDueDates({
          loanId: created.loan.id,
          nextDueDate: '2026-12-28',
          userRole: 'COBRADOR',
          userId: collectorId,
        }),
      'Acceso denegado',
      'Cobrador no puede reprogramar fechas'
    );

    const resched = await localStore.rescheduleLoanDueDates({
      loanId: created.loan.id,
      nextDueDate: '2026-12-28', // Lunes 28 dic
      reason: 'Cliente pidió pasar cuotas pendientes a los lunes',
      userRole: 'ADMIN',
      userId: adminId,
    });

    assertEqual(resched.updatedCount, 3, 'Solo se reprograman las 3 cuotas pendientes (#2, #3, #4)');
    const instsAfter = localStore.getInstallmentsByLoanId(created.loan.id);
    assertEqual(instsAfter[0].dueDate, inst1Before.dueDate, 'Cuota #1 pagada conserva fecha original');
    assertEqual(instsAfter[0].pendingAmount, 0, 'Cuota #1 sigue completamente saldada (pendingAmount=0)');
    assertEqual(
      instsAfter[0].status === 'PAGADA' || instsAfter[0].status === 'ADELANTADA',
      true,
      'Cuota #1 conserva estado saldado (PAGADA/ADELANTADA)'
    );
    assertEqual(instsAfter[1].dueDate, '2026-12-28', 'Cuota #2 movida al Lunes 28 dic');
    assertEqual(instsAfter[2].dueDate, '2027-01-04', 'Cuota #3 movida al Lunes 4 ene');
    assertEqual(instsAfter[3].dueDate, '2027-01-11', 'Cuota #4 movida al Lunes 11 ene');
    assertEqual(
      localStore.getDailyRouteMetrics(today, routeId).cashAvailableInHand,
      baseBeforeResched,
      'Reprogramar fechas nunca modifica la Base en caja'
    );
  }

  // 3. US3 + US4 — Detección de duplicados (Isabela vs Isabella + archivados) y Reactivación de cliente
  {
    const { adminId, collectorId, customer } = await setupBasePortfolio('2026-12-16');

    // Archivar cliente manualmente como INACTIVE
    await localStore.updateCustomer(customer.id, { status: 'INACTIVE' });

    const dupsByName = findPotentialDuplicateCustomers(localStore.getCustomers(), {
      fullName: 'Isabela Bermudez', // sin doble 'l' y sin tilde
    });
    assertEqual(dupsByName.length, 1, 'Debe detectar "Isabela Bermudez" como duplicado de "Isabella Bermúdez"');
    assertEqual(dupsByName[0].isArchived, true, 'Debe indicar que el duplicado encontrado está archivado');

    const dupsByPhone = findPotentialDuplicateCustomers(localStore.getCustomers(), {
      phone: '+57 304-648-2271',
    });
    assertEqual(dupsByPhone.length, 1, 'Debe detectar duplicado por teléfono con prefijo +57 y guiones');

    // Cobrador NO puede reactivar clientes archivados
    await assertRejects(
      () => localStore.reactivateCustomer(customer.id, 'COBRADOR', collectorId),
      'Solo el Administrador',
      'Cobrador no puede reactivar cliente archivado'
    );

    // Admin reactiva al cliente -> vuelve a ACTIVE con auditoría
    const reactivated = await localStore.reactivateCustomer(customer.id, 'ADMIN', adminId, 'Regresó a operar');
    assertEqual(reactivated.status, 'ACTIVE', 'Cliente reactivado vuelve a status ACTIVE');
    assertEqual(
      computeDefaultFirstDueDate('2026-12-19', 'DAILY', true),
      '2026-12-21',
      'Default diario desde sábado salta domingo y cae lunes'
    );
  }

  console.log('✅ Todas las pruebas de Spec 025 (fecha acordada, edición sin abonos, reprogramación, duplicados y reactivación) pasaron.');
}

export const loanGuardrailsAndEditingTests = runTests();
