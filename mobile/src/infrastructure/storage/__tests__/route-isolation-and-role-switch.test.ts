import { localStore } from '../local-store';
import {
  findPotentialDuplicateCustomers,
  normalizeDocumentKey,
  scopeCustomersByRoute,
} from '../../../core/utils/customer-duplicates';
import {
  resolveAdminRoleToggle,
  resolveEffectiveRouteFilter,
} from '../../../core/utils/route-scope';
import { Customer, Route, User } from '../../../core/domain/types';

function assertEqual<T>(actual: T, expected: T, message: string): void {
  if (actual !== expected) {
    throw new Error(`${message} (actual=${String(actual)}, expected=${String(expected)})`);
  }
}

async function assertRejects(
  fn: () => Promise<unknown>,
  expectedSubstring: string,
  message: string
): Promise<void> {
  try {
    await fn();
  } catch (err: any) {
    const msg = String(err?.message || err);
    if (!msg.includes(expectedSubstring)) {
      throw new Error(`${message} (error inesperado="${msg}", esperado contiene "${expectedSubstring}")`);
    }
    return;
  }
  throw new Error(`${message} (no lanzó error)`);
}

async function runTests(): Promise<void> {
  const routes: Route[] = [
    {
      id: 'rt-1',
      name: 'Ruta Norte',
      code: 'R1',
      collectorId: 'usr-col-1',
      targetAdministrative: 1000000,
      initialCashBase: 500000,
      isActive: true,
      createdAt: '2026-12-01',
    },
    {
      id: 'rt-2',
      name: 'Ruta Sur',
      code: 'R2',
      collectorId: 'usr-col-2',
      targetAdministrative: 1000000,
      initialCashBase: 500000,
      isActive: true,
      createdAt: '2026-12-02',
    },
  ];

  const users: User[] = [
    {
      id: 'usr-adm-1',
      name: 'Admin',
      username: 'admin',
      email: 'admin@test.local',
      role: 'ADMIN',
      assignedRouteIds: ['rt-1', 'rt-2'],
      isActive: true,
      createdAt: '2026-12-01',
    },
    {
      id: 'usr-col-1',
      name: 'Cobrador 1',
      username: 'col1',
      email: 'col1@test.local',
      role: 'COBRADOR',
      routeId: 'rt-1',
      assignedRouteIds: ['rt-1'],
      isActive: true,
      createdAt: '2026-12-01',
    },
    {
      id: 'usr-col-2',
      name: 'Cobrador 2',
      username: 'col2',
      email: 'col2@test.local',
      role: 'COBRADOR',
      routeId: 'rt-2',
      assignedRouteIds: ['rt-2'],
      isActive: true,
      createdAt: '2026-12-02',
    },
  ];

  await localStore.restoreFullBackupJSON(
    JSON.stringify({
      version: 2,
      officeConfig: {
        officeId: 'off-route-isolation-test',
        companyName: 'Oficina Pruebas Rutas',
        defaultInterestRate: 0.2,
        paperworkFeeEnabled: false,
        allowRouteNewLoans: true,
        maxNewLoanLimit: 0,
        excludeSundays: true,
      },
      users,
      routes,
      customers: [],
      loans: [],
      installments: [],
      payments: [],
      renewals: [],
      settlements: [],
      promises: [],
      cashMovements: [],
      nonPaymentVisits: [],
      auditLogs: [],
    })
  );

  // 1. Normalización de cédula y unicidad por ruta (Opción A)
  assertEqual(
    normalizeDocumentKey('324 4659777'),
    normalizeDocumentKey('3244659777'),
    'Normalización debe ignorar espacios en la cédula'
  );

  const cRoute1: Customer = await localStore.createCustomer({
    fullName: 'Kevin Fuentes',
    documentNumber: '324 4659777',
    phone: '3001234567',
    address: 'Calle 10',
    neighborhood: 'Centro',
    routeId: 'rt-1',
    collectorId: 'usr-col-1',
    todayStr: '2026-12-30',
  });

  // Duplicado en la MISMA ruta (incluso sin espacios) debe rechazarse
  await assertRejects(
    () =>
      localStore.createCustomer({
        fullName: 'Kevin Fuentes Clon',
        documentNumber: '3244659777',
        phone: '3009998888',
        address: 'Calle 11',
        neighborhood: 'Centro',
        routeId: 'rt-1',
        collectorId: 'usr-col-1',
        todayStr: '2026-12-30',
      }),
    'en esta ruta',
    'No debe permitir duplicar cédula dentro de la misma ruta'
  );

  // Detección de duplicados en Ruta 2 NO debe sugerir a Kevin Fuentes de Ruta 1
  const dupsInRoute2 = findPotentialDuplicateCustomers(
    scopeCustomersByRoute(localStore.getCustomers(), 'rt-2', 'rt-1'),
    { fullName: 'Kevin Fuentes', documentNumber: '324 4659777', phone: '3001234567' }
  );
  assertEqual(dupsInRoute2.length, 0, 'Ruta 2 no debe ver sugerencias de clientes de Ruta 1');

  // Detección de duplicados en Ruta 1 y en ALL SÍ debe encontrar a Kevin Fuentes
  const dupsInRoute1 = findPotentialDuplicateCustomers(
    scopeCustomersByRoute(localStore.getCustomers(), 'rt-1', 'rt-1'),
    { documentNumber: '3244659777' }
  );
  assertEqual(dupsInRoute1.length, 1, 'Ruta 1 sí debe detectar su propio cliente duplicado');

  const dupsInAll = findPotentialDuplicateCustomers(
    scopeCustomersByRoute(localStore.getCustomers(), 'ALL', 'rt-1'),
    { documentNumber: '324 4659777' }
  );
  assertEqual(dupsInAll.length, 1, 'Modo ALL de Admin sí debe ver el cliente existente con su ruta');

  // Crear la misma cédula en Ruta 2 SÍ debe permitirse (Opción A)
  const cRoute2: Customer = await localStore.createCustomer({
    fullName: 'Kevin Fuentes',
    documentNumber: '324 4659777',
    phone: '3001234567',
    address: 'Calle 20',
    neighborhood: 'Sur',
    routeId: 'rt-2',
    collectorId: 'usr-col-2',
    todayStr: '2026-12-30',
  });
  assertEqual(cRoute2.routeId, 'rt-2', 'Segundo cliente debe quedar asignado a rt-2');

  // Cobrador en Ruta 2 NO puede crear crédito sobre cliente de Ruta 1
  await assertRejects(
    () =>
      localStore.createLoan({
        customerId: cRoute1.id,
        principal: 100000,
        frequency: 'DAILY',
        installmentCount: 20,
        routeId: 'rt-2',
        collectorId: 'usr-col-2',
        todayStr: '2026-12-30',
        callerRole: 'COBRADOR',
      }),
    'otra ruta',
    'Cobrador de rt-2 no puede desembolsar a cliente de rt-1'
  );

  // Cobrador en Ruta 2 SÍ puede crear crédito sobre su ficha de Ruta 2
  const loanRes = await localStore.createLoan({
    customerId: cRoute2.id,
    principal: 100000,
    frequency: 'DAILY',
    installmentCount: 20,
    routeId: 'rt-2',
    collectorId: 'usr-col-2',
    todayStr: '2026-12-30',
    callerRole: 'COBRADOR',
  });
  assertEqual(loanRes.loan.routeId, 'rt-2', 'Crédito creado debe pertenecer a rt-2');

  // 2. resolveEffectiveRouteFilter: Admin preview vs Cobrador real
  assertEqual(
    resolveEffectiveRouteFilter({
      activeViewRole: 'COBRADOR',
      isRealAdmin: true,
      selectedRouteId: 'rt-2',
      currentUser: users[0],
      routes,
    }),
    'rt-2',
    'Admin real viendo modo Cobrador debe respetar la ruta seleccionada (rt-2)'
  );
  assertEqual(
    resolveEffectiveRouteFilter({
      activeViewRole: 'COBRADOR',
      isRealAdmin: false,
      selectedRouteId: 'rt-2',
      currentUser: users[1],
      routes,
    }),
    'rt-1',
    'Cobrador real debe permanecer siempre bloqueado a su ruta asignada (rt-1)'
  );

  // 3. resolveAdminRoleToggle: conservación de ruta o selector cuando está en ALL
  const toggleFromRoute2 = resolveAdminRoleToggle({
    currentViewRole: 'ADMIN',
    selectedRouteId: 'rt-2',
    routes,
  });
  assertEqual(toggleFromRoute2.kind, 'SWITCH', 'Desde ruta específica debe alternar directo');
  if (toggleFromRoute2.kind === 'SWITCH') {
    assertEqual(toggleFromRoute2.nextRole, 'COBRADOR', 'Debe pasar a vista COBRADOR');
    assertEqual(toggleFromRoute2.nextRouteId, 'rt-2', 'Debe conservar rt-2 al pasar a COBRADOR');
  }

  const toggleFromAllMulti = resolveAdminRoleToggle({
    currentViewRole: 'ADMIN',
    selectedRouteId: 'ALL',
    routes,
  });
  assertEqual(
    toggleFromAllMulti.kind,
    'OPEN_ROUTE_PICKER',
    'Desde ALL con múltiples rutas debe abrir el selector de ruta en vez de saltar a routes[0]'
  );

  const toggleFromAllSingle = resolveAdminRoleToggle({
    currentViewRole: 'ADMIN',
    selectedRouteId: 'ALL',
    routes: [routes[0]],
  });
  assertEqual(toggleFromAllSingle.kind, 'SWITCH', 'Desde ALL con una sola ruta debe alternar directo');
  if (toggleFromAllSingle.kind === 'SWITCH') {
    assertEqual(toggleFromAllSingle.nextRouteId, 'rt-1', 'Debe seleccionar la única ruta activa');
  }

  const toggleBackToAdmin = resolveAdminRoleToggle({
    currentViewRole: 'COBRADOR',
    selectedRouteId: 'rt-2',
    routes,
  });
  assertEqual(toggleBackToAdmin.kind, 'SWITCH', 'Regresar a Admin debe alternar directo');
  if (toggleBackToAdmin.kind === 'SWITCH') {
    assertEqual(toggleBackToAdmin.nextRole, 'ADMIN', 'Debe regresar a ADMIN');
    assertEqual(toggleBackToAdmin.nextRouteId, 'rt-2', 'Debe conservar rt-2 al regresar a ADMIN');
  }

  console.log('✅ Todas las pruebas de aislamiento de duplicados por ruta y cambio de rol Admin->Cobrador pasaron.');
}

export const routeIsolationAndRoleSwitchTests = runTests();
