import { localStore, safeStorage } from '../../storage/local-store';
import { cloudSyncEngine } from '../cloud-sync';
import { supabaseSyncService } from '../supabase-client';
import { hashPassword, isHashedPassword, verifyPassword } from '../../../core/utils/security';

const assert = {
  equal<T>(actual: T, expected: T, msg?: string) {
    if (actual !== expected) {
      throw new Error(
        `${msg ? msg + ' — ' : ''}Expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`
      );
    }
  },
  deepEqual(actual: unknown, expected: unknown, msg?: string) {
    if (JSON.stringify(actual) !== JSON.stringify(expected)) {
      throw new Error(msg || `Expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
    }
  },
};

export const cloudSyncSafetyTests = (async () => {
  const origIsConnected = supabaseSyncService.isConnected.bind(supabaseSyncService);
  const origSetToken = supabaseSyncService.setSessionToken.bind(supabaseSyncService);
  const origCheckLicense = supabaseSyncService.checkOfficeLicense.bind(supabaseSyncService);
  const origUpsertOffice = supabaseSyncService.upsertOffice.bind(supabaseSyncService);
  const origSyncUsersRoutes = supabaseSyncService.syncUsersAndRoutes.bind(supabaseSyncService);
  const origPush = supabaseSyncService.pushFullPortfolio.bind(supabaseSyncService);
  const origPull = supabaseSyncService.pullFullPortfolio.bind(supabaseSyncService);
  const origReauth = supabaseSyncService.reauthenticateCloudSession.bind(supabaseSyncService);
  const origRefreshTop = supabaseSyncService.refreshCloudSession.bind(supabaseSyncService);
  const origFetchRouteIds = supabaseSyncService.fetchOfficeRouteIds.bind(supabaseSyncService);

  const restoreMocks = () => {
    supabaseSyncService.isConnected = origIsConnected;
    supabaseSyncService.setSessionToken = origSetToken;
    supabaseSyncService.checkOfficeLicense = origCheckLicense;
    supabaseSyncService.upsertOffice = origUpsertOffice;
    supabaseSyncService.syncUsersAndRoutes = origSyncUsersRoutes;
    supabaseSyncService.pushFullPortfolio = origPush;
    supabaseSyncService.pullFullPortfolio = origPull;
    supabaseSyncService.reauthenticateCloudSession = origReauth;
    supabaseSyncService.refreshCloudSession = origRefreshTop;
    supabaseSyncService.fetchOfficeRouteIds = origFetchRouteIds;
  };

  try {
    await localStore.initialize();
    await localStore.updateOfficeConfig({
      officeId: 'off-fbv-001',
      companyName: 'Inversiones FBV',
      licenseStatus: 'ACTIVE',
      cloudSessionToken: '',
      officeServerUrl: '',
    });
    await safeStorage.removeItem('@prestamos_remembered_credentials');

    // 1. Sin token y sin credenciales recordadas -> expone NEEDS_CLOUD_AUTH y NO marca SUSPENDED
    supabaseSyncService.isConnected = () => true;
    supabaseSyncService.refreshCloudSession = async () => ({ ok: true });
    supabaseSyncService.fetchOfficeRouteIds = async () => null;
    const syncedNoToken = await cloudSyncEngine.syncBidirectional('');
    assert.equal(syncedNoToken, false);
    assert.equal(cloudSyncEngine.getStatus().status, 'NEEDS_CLOUD_AUTH');
    assert.equal(cloudSyncEngine.getStatus().needsCloudAuth, true);
    assert.equal(localStore.getOfficeConfig().licenseStatus, 'ACTIVE');

    // 2. Token vencido (sessionInvalid: true) -> NO suspende licencia, expone NEEDS_CLOUD_AUTH
    await localStore.updateOfficeConfig({ cloudSessionToken: 'expired-tok' });
    supabaseSyncService.setSessionToken = () => {};
    supabaseSyncService.checkOfficeLicense = async () => ({
      active: false,
      status: 'ACTIVE',
      expiresAt: null,
      sessionInvalid: true,
    });
    const syncedExpired = await cloudSyncEngine.syncBidirectional('');
    assert.equal(syncedExpired, false);
    assert.equal(cloudSyncEngine.getStatus().status, 'NEEDS_CLOUD_AUTH');
    assert.equal(localStore.getOfficeConfig().licenseStatus, 'ACTIVE');

    // 3. Fallo en pushFullPortfolio ABORTA pullFullPortfolio/merge (protección anti-pérdida)
    let pullCalled = false;
    supabaseSyncService.checkOfficeLicense = async () => ({
      active: true,
      status: 'ACTIVE',
      expiresAt: null,
    });
    supabaseSyncService.upsertOffice = async () => true;
    supabaseSyncService.syncUsersAndRoutes = async () => ({ ok: true });
    supabaseSyncService.pushFullPortfolio = async () => ({ ok: false, error: 'Simulated network timeout' });
    supabaseSyncService.pullFullPortfolio = async () => {
      pullCalled = true;
      return null;
    };
    const syncedPushFail = await cloudSyncEngine.syncBidirectional('');
    assert.equal(syncedPushFail, false);
    assert.equal(pullCalled, false, 'pullFullPortfolio must NEVER execute when pushFullPortfolio fails');
    assert.equal(cloudSyncEngine.getStatus().status, 'ERROR');

    // 4. Recuperación silenciosa con credenciales recordadas de la MISMA oficina -> PUSH primero, luego PULL
    const callOrder: string[] = [];
    await localStore.updateOfficeConfig({ cloudSessionToken: '' });
    await safeStorage.setItem(
      '@prestamos_remembered_credentials',
      JSON.stringify({ username: 'admin-fbv', password: 'SecretPassword1!' })
    );
    supabaseSyncService.reauthenticateCloudSession = async () => {
      callOrder.push('reauth');
      return {
        ok: true,
        sessionToken: 'fresh-rls-token-123',
        officeId: 'off-fbv-001',
        activationCode: 'KRD-FBV1-2026',
        companyName: 'Inversiones FBV',
        licenseStatus: 'ACTIVE',
        licensePlan: 'LIFETIME',
        licenseExpiresAt: null,
        authenticatedUserId: 'usr-adm-1',
      };
    };
    supabaseSyncService.pushFullPortfolio = async () => {
      callOrder.push('push');
      return { ok: true };
    };
    supabaseSyncService.pullFullPortfolio = async () => {
      callOrder.push('pull');
      return {
        office: null,
        users: [],
        routes: [],
        customers: [],
        loans: [],
        installments: [],
        payments: [],
        renewals: [],
        settlements: [],
        cashMovements: [],
      };
    };
    const syncedRecovered = await cloudSyncEngine.syncBidirectional('');
    assert.equal(syncedRecovered, true);
    assert.deepEqual(callOrder, ['reauth', 'push', 'pull']);
    assert.equal(localStore.getOfficeConfig().cloudSessionToken, 'fresh-rls-token-123');
    assert.equal(cloudSyncEngine.getStatus().status, 'SUCCESS');
    assert.equal(cloudSyncEngine.getStatus().needsCloudAuth, false);

    // 5. Protección multi-oficina: reconectar con usuario de OTRA oficina debe rechazarse sin mezclar datos
    supabaseSyncService.reauthenticateCloudSession = async () => ({
      ok: true,
      sessionToken: 'other-office-token',
      officeId: 'off-otra-999',
      companyName: 'Otra Oficina',
      licenseStatus: 'ACTIVE',
    });
    const wrongOfficeRes = await cloudSyncEngine.reconnectCloudSession('otro', 'pass');
    assert.equal(wrongOfficeRes.ok, false);
    assert.equal(localStore.getOfficeConfig().officeId, 'off-fbv-001');

    // 6. Protección monotónica en mergeCloudPortfolio: no degradar crédito RENOVADO ni cuota más pagada
    await localStore.applyLinkedOfficeBundle({
      officeId: 'off-fbv-001',
      activationCode: 'KRD-FBV1-2026',
      companyName: 'Inversiones FBV',
      licenseStatus: 'ACTIVE',
      users: [],
      routes: [],
      portfolio: {
        customers: [],
        loans: [
          {
            id: 'loan-mono-1',
            loanNumber: '#001',
            customerId: 'c1',
            routeId: 'route-1',
            collectorId: 'usr-col-1',
            principal: 100000,
            interestRate: 0.2,
            interestType: 'FLAT_INITIAL_CAPITAL',
            interestAmount: 20000,
            totalAgreed: 120000,
            installmentCount: 10,
            installmentAmount: 12000,
            frequency: 'DAILY',
            startDate: '2026-11-20',
            endDate: '2026-11-30',
            status: 'RENEWED',
            createdAt: '2026-11-20',
            updatedAt: '2026-11-23',
          },
        ],
        installments: [
          {
            id: 'inst-mono-1',
            loanId: 'loan-mono-1',
            installmentNumber: 1,
            dueDate: '2026-11-21',
            expectedAmount: 12000,
            paidAmount: 12000,
            pendingAmount: 0,
            status: 'PAGADA',
          },
        ],
        payments: [],
        renewals: [],
        settlements: [],
        cashMovements: [],
      },
      preserveLocalPortfolio: false,
    });

    await localStore.mergeCloudPortfolio({
      users: [],
      routes: [],
      customers: [],
      loans: [
        {
          id: 'loan-mono-1',
          loanNumber: '#001',
          customerId: 'c1',
          routeId: 'route-1',
          collectorId: 'usr-col-1',
          principal: 100000,
          interestRate: 0.2,
          interestType: 'FLAT_INITIAL_CAPITAL',
          interestAmount: 20000,
          totalAgreed: 120000,
          installmentCount: 10,
          installmentAmount: 12000,
          frequency: 'DAILY',
          startDate: '2026-11-20',
          endDate: '2026-11-30',
          status: 'ACTIVE',
          createdAt: '2026-11-20',
          updatedAt: '2026-11-20',
        },
      ],
      installments: [
        {
          id: 'inst-mono-1',
          loanId: 'loan-mono-1',
          installmentNumber: 1,
          dueDate: '2026-11-21',
          expectedAmount: 12000,
          paidAmount: 0,
          pendingAmount: 12000,
          status: 'PENDIENTE',
        },
      ],
      payments: [],
      renewals: [],
      settlements: [],
      cashMovements: [],
    });

    assert.equal(localStore.getLoans()[0].status, 'RENEWED');
    assert.equal(localStore.getInstallments()[0].paidAmount, 12000);

    // 7. Sincronización bidireccional de Promesas y Visitas de No Pago (Desktop <-> Móvil en offices.settings)
    await localStore.recordPromise({
      customerId: 'c1',
      loanId: 'loan-mono-1',
      collectorId: 'usr-col-1',
      promisedAmount: 25000,
      promisedDate: '2026-11-26',
      todayStr: '2026-11-25',
      notes: 'Promesa móvil',
    });
    const localMobPromiseId = localStore.getPromises()[0].id;
    await localStore.recordNonPaymentVisit({
      customerId: 'c1',
      loanId: 'loan-mono-1',
      reason: 'LOCAL_CERRADO',
      reasonLabel: 'Negocio / local cerrado',
      notes: 'Cerrado a las 10am',
      date: '2026-11-25',
    });

    await localStore.mergeCloudPortfolio({
      office: {
        settings: {
          desktopPromises: [
            {
              id: 'prom-desktop-1',
              customerId: 'c1',
              loanId: 'loan-mono-1',
              amount: 40000,
              promisedDate: '2026-11-27',
              status: 'PENDIENTE',
              notes: 'Registrada desde computador',
              createdAt: '2026-11-25T15:00:00',
            },
            {
              id: localMobPromiseId,
              customerId: 'c1',
              loanId: 'loan-mono-1',
              amount: 25000,
              promisedDate: '2026-11-26',
              status: 'CUMPLIDA',
              notes: 'Promesa móvil',
              createdAt: '2026-11-25T14:00:00',
              updatedAt: '2026-11-25T16:00:00',
            },
          ],
          nonPaymentVisits: [
            {
              id: 'npv-desktop-1',
              customerId: 'c2',
              loanId: 'loan-mono-2',
              reason: 'NO_ESTABA',
              reasonLabel: 'No estaba en el domicilio',
              notes: 'Marcada en Desktop',
              date: '2026-11-25',
              createdAt: '2026-11-25T15:30:00Z',
            },
          ],
        },
      },
      users: [],
      routes: [],
      customers: [],
      loans: [],
      installments: [],
      payments: [],
      renewals: [],
      settlements: [],
      cashMovements: [],
    });

    const syncedDesktopPromise = localStore.getPromises().find((p) => p.id === 'prom-desktop-1');
    const resolvedLocalPromise = localStore.getPromises().find((p) => p.id === localMobPromiseId);
    const syncedDesktopVisit = localStore.getNonPaymentVisits('2026-11-25').find((v) => v.id === 'npv-desktop-1');
    const preservedMobileVisit = localStore.getNonPaymentVisits('2026-11-25').find((v) => v.customerId === 'c1');

    assert.equal(syncedDesktopPromise?.promisedAmount, 40000, 'Promesa creada en Desktop debe llegar al Móvil');
    assert.equal(resolvedLocalPromise?.status, 'CUMPLIDA', 'Estado terminal CUMPLIDA desde Desktop debe vencer a PENDIENTE');
    assert.equal(syncedDesktopVisit?.reason, 'NO_ESTABA', 'Visita No Pago creada en Desktop debe llegar al Móvil');
    assert.equal(preservedMobileVisit?.reason, 'LOCAL_CERRADO', 'Visita No Pago local del Móvil debe conservarse tras merge');

    // 8. Regresión mobile-route-credentials-sync:
    //    a) hashPassword es idempotente con PBKDF2 de escritorio (32hex$64hex) y sha256$
    const samplePbkdf2 = '0123456789abcdef0123456789abcdef$0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef';
    assert.equal(isHashedPassword(samplePbkdf2), true, 'Debe reconocer hash PBKDF2 de escritorio');
    assert.equal(hashPassword(samplePbkdf2), samplePbkdf2, 'hashPassword NO debe re-hashear PBKDF2 de escritorio');

    //    b) updateRouteWithCredentials conserva clave existente si viene vacía, normaliza COLLECTOR->COBRADOR,
    //       rechaza claves prohibidas (cobrador/000000) y actualiza correctamente con nueva clave verificable
    await localStore.saveUsersAndRoutes(
      [
        {
          id: 'usr-col-edit-1',
          name: 'Cobrador Viejo',
          username: 'viejo1',
          password: samplePbkdf2,
          email: 'viejo1@oficina.com',
          role: 'COLLECTOR',
          routeId: 'rt-edit-1',
          assignedRouteIds: ['rt-edit-1'],
          isActive: true,
          createdAt: '2026-11-25',
        },
      ],
      [
        {
          id: 'rt-edit-1',
          name: 'Ruta 1',
          code: 'R1',
          collectorId: 'usr-col-edit-1',
          isActive: true,
          createdAt: '2026-11-25',
        },
      ]
    );

    const keptPassRes = await localStore.updateRouteWithCredentials({
      routeId: 'rt-edit-1',
      routeName: 'Ruta Norte Nueva',
      collectorName: 'Ruta Norte Nueva',
      username: 'cobrador.norte',
      password: '',
    });
    assert.equal(keptPassRes.route.name, 'Ruta Norte Nueva');
    assert.equal(keptPassRes.collector.username, 'cobrador.norte');
    assert.equal(keptPassRes.collector.role, 'COBRADOR', 'Debe normalizar COLLECTOR -> COBRADOR');
    assert.equal(keptPassRes.collector.password, samplePbkdf2, 'Clave vacía al editar debe conservar el hash PBKDF2');

    let forbiddenRejected = false;
    try {
      await localStore.updateRouteWithCredentials({
        routeId: 'rt-edit-1',
        routeName: 'Ruta Norte Nueva',
        collectorName: 'Ruta Norte Nueva',
        username: 'cobrador.norte',
        password: 'cobrador',
      });
    } catch {
      forbiddenRejected = true;
    }
    assert.equal(forbiddenRejected, true, 'Debe rechazar contraseñas prohibidas igual que LoginView');

    const newCredsRes = await localStore.updateRouteWithCredentials({
      routeId: 'rt-edit-1',
      routeName: 'Ruta Sur Activa',
      collectorName: 'Ruta Sur Activa',
      username: 'sur.cobro1',
      password: 'ClaveSegura2026!',
    });
    assert.equal(verifyPassword('ClaveSegura2026!', newCredsRes.collector.password || ''), true);
    assert.equal(isHashedPassword(newCredsRes.collector.password), true);

    //    c) Si syncUsersAndRoutes falla (ej. usuario duplicado global), syncBidirectional NO debe ejecutar pull/merge
    await localStore.updateOfficeConfig({ cloudSessionToken: 'valid-tok-123' });
    let pullCalledOnUserErr = false;
    supabaseSyncService.checkOfficeLicense = async () => ({
      active: true,
      status: 'ACTIVE',
      expiresAt: null,
    });
    supabaseSyncService.syncUsersAndRoutes = async () => ({
      ok: false,
      usernameConflict: true,
      error: 'Ese nombre de usuario ya está registrado en otra cuenta.',
    });
    supabaseSyncService.pullFullPortfolio = async () => {
      pullCalledOnUserErr = true;
      return null;
    };
    const syncBlockedOnUserErr = await cloudSyncEngine.syncBidirectional('');
    assert.equal(syncBlockedOnUserErr, false);
    assert.equal(pullCalledOnUserErr, false, 'NO debe ejecutar pull/merge si syncUsersAndRoutes falló');

    //    d) syncUsersAndRoutesNow sube inmediatamente usuarios y rutas con token activo
    let pushedNowUsers: any[] = [];
    let pushedNowRoutes: any[] = [];
    supabaseSyncService.syncUsersAndRoutes = async (_oid, u, r) => {
      pushedNowUsers = u;
      pushedNowRoutes = r;
      return { ok: true };
    };
    const immediateRes = await cloudSyncEngine.syncUsersAndRoutesNow();
    assert.equal(immediateRes.ok, true);
    assert.equal(pushedNowUsers.some((u) => u.username === 'sur.cobro1'), true);
    assert.equal(pushedNowRoutes.some((r) => r.name === 'Ruta Sur Activa'), true);

    // 7. Regresión Bugfix credentials-sync-deadlock (Inversiones La Plancha / multi-oficina):
    //    a) setupOfficeAndRoutes en una oficina nueva NUNCA debe sobreescribir el ID del admin con 'usr-adm-1' ni rutas con 'route-norte'
    await localStore.applyLinkedOfficeBundle({
      officeId: 'off-c995615df9',
      activationCode: 'KRD-FXSG-TX4Z',
      companyName: 'Inversiones La Plancha',
      licenseStatus: 'ACTIVE',
      cloudSessionToken: '',
      users: [
        {
          id: 'usr-adm-a65ad54d',
          name: 'jefeplancha',
          username: 'plancha1',
          password: hashPassword('Plancha2026!'),
          email: 'plancha1@oficina.com',
          role: 'ADMIN',
          assignedRouteIds: ['ALL'],
          isActive: true,
          createdAt: '2026-11-21',
        },
      ],
      routes: [
        {
          id: 'rt-plancha-001',
          name: 'Ruta 1',
          code: 'R-01',
          collectorId: '',
          isActive: true,
          createdAt: '2026-11-21',
        },
      ],
      preserveLocalPortfolio: false,
    });

    const setupRes = await localStore.setupOfficeAndRoutes({
      companyName: 'Inversiones La Plancha',
      adminName: 'jefeplancha',
      adminUsername: 'kr0000',
      adminPassword: 'NuevaClave2026!',
      currentAdminPassword: 'Plancha2026!',
      cleanCustomersData: false,
      routesConfig: [
        {
          id: 'rt-plancha-001',
          name: 'Ruta 1',
          collectorName: 'Cobrador 1',
          username: 'plancha.r1',
          password: 'RutaClave2026!',
        },
      ],
    });
    assert.equal(
      setupRes.adminUser.id,
      'usr-adm-a65ad54d',
      'Debe preservar el ID cloud del admin y JAMÁS pisarlo con usr-adm-1'
    );
    assert.equal(setupRes.createdRoutes[0].id, 'rt-plancha-001', 'Debe preservar ID de ruta de la oficina');
    assert.equal(
      setupRes.createdUsers.find((u) => u.role === 'COBRADOR')?.id !== 'usr-col-1',
      true,
      'Cobrador de otra oficina JAMÁS debe recibir el ID global usr-col-1 de FBV'
    );

    //    b) Sin cloudSessionToken activo, syncUsersAndRoutesNow DEBE reportar sessionExpired: true
    await safeStorage.removeItem('@prestamos_remembered_credentials');
    const pausedSyncRes = await cloudSyncEngine.syncUsersAndRoutesNow();
    assert.equal(pausedSyncRes.ok, false);
    assert.equal(pausedSyncRes.sessionExpired, true, 'Debe reportar sessionExpired para permitir rollback limpio');

    //    c) Reconnect auto-sanea IDs heredados globales (usr-adm-1 / usr-col-1 / route-norte) en oficinas != off-fbv-001
    await localStore.saveUsersAndRoutes(
      [
        {
          id: 'usr-adm-1',
          name: 'jefeplancha',
          username: 'kr0000',
          password: hashPassword('NuevaClave2026!'),
          email: 'kr0000@oficina.com',
          role: 'ADMIN',
          assignedRouteIds: ['ALL'],
          isActive: true,
          createdAt: '2026-11-26',
        },
        {
          id: 'usr-col-1',
          name: 'Cobrador 1',
          username: 'plancha.r1',
          password: hashPassword('RutaClave2026!'),
          email: 'plancha.r1@oficina.com',
          role: 'COBRADOR',
          routeId: 'route-norte',
          assignedRouteIds: ['route-norte'],
          isActive: true,
          createdAt: '2026-11-26',
        },
      ],
      [
        {
          id: 'route-norte',
          name: 'Ruta 1',
          code: 'R-01',
          collectorId: 'usr-col-1',
          isActive: true,
          createdAt: '2026-11-26',
        },
      ]
    );
    // Crear cliente local en route-norte antes de reconectar para verificar remapeo en cascada sin pérdida
    const localCustOnLegacyRoute = await localStore.createCustomer({
      fullName: 'Cliente Plancha En Calle',
      documentNumber: '1099887766',
      phone: '3001112233',
      address: 'Calle 10',
      neighborhood: 'Centro',
      routeId: 'route-norte',
      todayStr: '2026-11-26',
    });
    assert.equal(localCustOnLegacyRoute.routeId, 'route-norte');

    supabaseSyncService.reauthenticateCloudSession = async () => ({
      ok: true,
      sessionToken: 'plancha-fresh-tok',
      officeId: 'off-c995615df9',
      activationCode: 'KRD-FXSG-TX4Z',
      companyName: 'Inversiones La Plancha',
      licenseStatus: 'ACTIVE',
      licensePlan: 'LIFETIME',
      authenticatedUserId: 'usr-adm-a65ad54d',
      authenticatedUsername: 'kr0000',
    });
    supabaseSyncService.pushFullPortfolio = async () => ({ ok: true });
    supabaseSyncService.pullFullPortfolio = async () => null;
    const healedReauth = await cloudSyncEngine.reconnectCloudSession('kr0000', 'Plancha2026!');
    assert.equal(healedReauth.ok, true);
    assert.equal(
      localStore.getUsers().some((u) => u.id === 'usr-adm-a65ad54d' && u.username === 'kr0000'),
      true,
      'Reconnect debe remapear usr-adm-1 al ID cloud real (usr-adm-a65ad54d) evitando choque RLS 42501'
    );
    assert.equal(
      localStore.getUsers().some((u) => u.id === 'usr-col-1'),
      false,
      'Reconnect debe sanear usr-col-1 en oficinas distintas a FBV'
    );
    assert.equal(
      localStore.getRoutes().some((r) => r.id === 'route-norte'),
      false,
      'Reconnect debe sanear route-norte en oficinas distintas a FBV'
    );
    const remappedCust = localStore.getCustomers().find((c) => c.id === localCustOnLegacyRoute.id);
    assert.equal(Boolean(remappedCust), true, 'Cliente creado antes de reconectar debe conservarse intacto');
    assert.equal(
      remappedCust?.routeId,
      localStore.getRoutes()[0]?.id,
      'Cliente debe remapearse en cascada al nuevo routeId aislado por oficina para respetar FK en Supabase'
    );

    const origRefresh = supabaseSyncService.refreshCloudSession.bind(supabaseSyncService);
    const origDeleteRoute = supabaseSyncService.deleteEmptyRoute.bind(supabaseSyncService);

    // 8. Regresión Spec 017 (cloud-first-silent-sync):
    //    a) Rutas fantasma vacías sin cobrador (ej. rt-plancha-001) NO se re-suben a Supabase
    //       y mergeCloudPortfolio las poda localmente sin perder ningún cliente ni préstamo.
    await localStore.applyLinkedOfficeBundle({
      officeId: 'off-c995615df9',
      activationCode: 'KRD-FXSG-TX4Z',
      companyName: 'Inversiones La Plancha',
      licenseStatus: 'ACTIVE',
      cloudSessionToken: 'plancha-365d-token',
      users: [
        {
          id: 'usr-adm-a65ad54d',
          name: 'jefeplancha',
          username: 'kr0000',
          password: hashPassword('DBZ000'),
          email: 'kr0000@oficina.com',
          role: 'ADMIN',
          assignedRouteIds: ['ALL'],
          isActive: true,
          createdAt: '2026-11-21',
        },
        {
          id: 'usr-col-c995615d-2',
          name: 'La plancha 1',
          username: 'plancha.r1',
          password: hashPassword('Clave2026!'),
          email: 'plancha.r1@oficina.com',
          role: 'COBRADOR',
          routeId: 'rt-c995615d-01',
          assignedRouteIds: ['rt-c995615d-01'],
          isActive: true,
          createdAt: '2026-11-26',
        },
      ],
      routes: [
        {
          id: 'rt-c995615d-01',
          name: 'La plancha 1',
          code: 'R-01',
          collectorId: 'usr-col-c995615d-2',
          isActive: true,
          createdAt: '2026-11-26',
        },
        {
          id: 'rt-plancha-001',
          name: 'Ruta 1',
          code: 'R-01',
          collectorId: '',
          isActive: true,
          createdAt: '2026-11-21',
        },
      ],
      portfolio: {
        customers: [
          {
            id: 'cust-plancha-keep',
            routeId: 'rt-c995615d-01',
            assignedCollectorId: 'usr-col-c995615d-2',
            fullName: 'Cliente Activo Plancha',
            documentNumber: '900112233',
            phone: '3001234567',
            whatsappPhone: '3001234567',
            address: 'Calle 1',
            neighborhood: 'Centro',
            city: 'Valledupar',
            occupation: 'Comerciante',
            orderIndex: 1,
            status: 'ACTIVE',
            references: [],
            createdAt: '2026-11-26',
            updatedAt: '2026-11-26',
          },
          {
            id: 'cust-orphan-on-ghost',
            routeId: 'rt-plancha-001',
            assignedCollectorId: '',
            fullName: 'Cliente Huérfano Protegido',
            documentNumber: '900445566',
            phone: '3007654321',
            whatsappPhone: '3007654321',
            address: 'Calle 2',
            neighborhood: 'Centro',
            city: 'Valledupar',
            occupation: 'Comerciante',
            orderIndex: 2,
            status: 'ACTIVE',
            references: [],
            createdAt: '2026-11-26',
            updatedAt: '2026-11-26',
          },
        ],
        loans: [],
        installments: [],
        payments: [],
        renewals: [],
        settlements: [],
        cashMovements: [],
      },
      preserveLocalPortfolio: false,
    });

    // Primero probar que si rt-plancha-001 está 100% vacía, syncBidirectional NO la re-sube
    let pushedRouteIds: string[] = [];
    supabaseSyncService.refreshCloudSession = async () => ({ ok: true, officeId: 'off-c995615df9' });
    supabaseSyncService.checkOfficeLicense = async () => ({
      active: true,
      status: 'ACTIVE',
      expiresAt: null,
    });
    supabaseSyncService.upsertOffice = async () => true;
    supabaseSyncService.syncUsersAndRoutes = async (_oid, _u, r) => {
      pushedRouteIds = r.map((item) => item.id);
      return { ok: true };
    };
    supabaseSyncService.pushFullPortfolio = async () => ({ ok: true });
    supabaseSyncService.pullFullPortfolio = async () => ({
      office: null,
      users: localStore.getUsers(),
      routes: [
        {
          id: 'rt-c995615d-01',
          name: 'La plancha 1',
          code: 'R-01',
          collectorId: 'usr-col-c995615d-2',
          isActive: true,
          createdAt: '2026-11-26',
        },
      ],
      customers: localStore.getCustomers(),
      loans: [],
      installments: [],
      payments: [],
      renewals: [],
      settlements: [],
      cashMovements: [],
    });

    // Al fusionar con el servidor que solo tiene rt-c995615d-01:
    // - rt-plancha-001 desaparece localmente
    // - cust-orphan-on-ghost se reasigna a rt-c995615d-01 (CERO pérdida de datos)
    let localMutationsDuringMerge = 0;
    const unsubMut = localStore.subscribeLocalMutations(() => {
      localMutationsDuringMerge++;
    });
    try {
      await cloudSyncEngine.syncBidirectional('');
      assert.equal(localStore.getRoutes().length, 1, 'Debe quedar únicamente la ruta real del servidor');
      assert.equal(localStore.getRoutes()[0].id, 'rt-c995615d-01');
      assert.equal(localStore.getCustomers().length, 2, 'CERO clientes perdidos al podar ruta fantasma');
      assert.equal(
        localStore.getCustomers().every((c) => c.routeId === 'rt-c995615d-01'),
        true,
        'Todo cliente de una ruta podada debe reasignarse automáticamente a la ruta activa'
      );
      assert.equal(
        localMutationsDuringMerge,
        0,
        'mergeCloudPortfolio y updateOfficeConfig(lastSyncedAt) NO deben disparar mutaciones locales (cero bucles)'
      );

      //    b) Una escritura local real SÍ dispara subscribeLocalMutations para sincronización en tiempo real
      await localStore.recordRouteExpense({
        amount: 5000,
        category: 'Gasolina',
        description: 'Tanqueo prueba',
        todayStr: '2026-11-26',
        routeId: 'rt-c995615d-01',
      });
      assert.equal(
        localMutationsDuringMerge >= 1,
        true,
        'Una mutación local real debe emitir evento de escritura en tiempo real'
      );

      //    c) Si una ruta fantasma está 100% vacía y sin cobrador, syncBidirectional NO la vuelve a subir
      await localStore.saveUsersAndRoutes(localStore.getUsers(), [
        ...localStore.getRoutes(),
        {
          id: 'rt-plancha-001',
          name: 'Ruta 1',
          code: 'R-01',
          collectorId: '',
          isActive: true,
          createdAt: '2026-11-21',
        },
      ]);
      await cloudSyncEngine.syncBidirectional('');
      assert.equal(
        pushedRouteIds.includes('rt-plancha-001'),
        false,
        'Ruta fantasma vacía sin cobrador jamás debe re-subirse a Supabase'
      );
      assert.equal(localStore.getRoutes().length, 1, 'Ruta fantasma debe auto-podarse tras pull');

      //    d) Bugfix ghost-route-resurrection: incluso si una ruta fantasma (route-norte / RN-01) tenía un cobrador
      //       falso sin contraseña (usr-col-2) o existía en caché vieja tras borrarse en servidor, jamás debe resucitar.
      supabaseSyncService.fetchOfficeRouteIds = async () => ['rt-c995615d-01'];
      await localStore.saveUsersAndRoutes(
        [
          ...localStore.getUsers(),
          {
            id: 'usr-col-2',
            name: 'Ruta Norte',
            username: 'ruta2',
            password: '',
            email: 'ruta2@oficina.com',
            role: 'COBRADOR',
            routeId: 'route-norte',
            assignedRouteIds: ['route-norte'],
            isActive: true,
            createdAt: '2026-11-26',
          },
        ],
        [
          ...localStore.getRoutes(),
          {
            id: 'route-norte',
            name: 'Ruta Norte',
            code: 'RN-01',
            collectorId: 'usr-col-2',
            isActive: true,
            createdAt: '2026-11-26',
          },
        ]
      );
      await cloudSyncEngine.syncBidirectional('');
      assert.equal(
        pushedRouteIds.includes('route-norte'),
        false,
        'route-norte eliminada del servidor JAMÁS debe resucitar aunque tenga cobrador fantasma usr-col-2'
      );
      assert.equal(
        localStore.getRoutes().some((r) => r.id === 'route-norte'),
        false,
        'route-norte debe desaparecer de la caché local inmediatamente tras pull'
      );
      supabaseSyncService.fetchOfficeRouteIds = async () => null;

      //    e) deleteRouteInCloud delega correctamente en RPC delete_empty_route
      let deletedRouteParam = '';
      supabaseSyncService.deleteEmptyRoute = async (rid) => {
        deletedRouteParam = rid;
        return { ok: true, deleted: true };
      };
      const delRes = await cloudSyncEngine.deleteRouteInCloud('rt-empty-99');
      assert.equal(delRes.ok, true);
      assert.equal(deletedRouteParam, 'rt-empty-99');

      //    f) Bugfix mobile-delete-customer:
      //       1) COBRADOR no puede eliminar clientes
      let collectorBlocked = false;
      try {
        await localStore.deleteCustomer('cust-plancha-keep', true, undefined, 'COBRADOR');
      } catch {
        collectorBlocked = true;
      }
      assert.equal(collectorBlocked, true, 'COBRADOR no debe poder eliminar clientes');

      //       2) ADMIN no puede borrar físicamente un cliente con abono activo; tras reversar el abono,
      //          ADMIN elimina cliente -> limpia caja (desembolso + pago reversado) + encola lápida -> mergeCloudPortfolio NO lo resucita
      const origDeleteCust = supabaseSyncService.deleteCustomerCompletely.bind(supabaseSyncService);
      try {
        const deletedLoan = await localStore.createLoan({
          customerId: 'cust-plancha-keep',
          principal: 100000,
          interestRate: 0.2,
          installmentCount: 10,
          frequency: 'DAILY',
          todayStr: '2026-11-28',
          routeId: 'rt-c995615d-01',
        });
        const recordedPay = await localStore.recordPayment({
          loanId: deletedLoan.loan.id,
          amountReceived: 12000,
          paymentMethod: 'CASH',
          collectorId: 'usr-col-c995615d-2',
          todayStr: '2026-11-28',
        });
        assert.equal(
          localStore.getCashMovements().some((cm) => cm.referenceId === recordedPay.payment.id),
          true,
          'El pago debe haber creado movimiento de caja asociado'
        );

        let blockedWithActivePayment = false;
        try {
          await localStore.deleteCustomer('cust-plancha-keep', true, undefined, 'ADMIN');
        } catch {
          blockedWithActivePayment = true;
        }
        assert.equal(
          blockedWithActivePayment,
          true,
          'No se debe permitir borrar un cliente con abono activo sin reversar primero el abono'
        );

        await localStore.reversePayment({
          paymentId: recordedPay.payment.id,
          reason: 'Reverso previo a borrado de cliente equivocado',
          userRole: 'ADMIN',
          userId: 'usr-adm-1',
          todayStr: '2026-11-28',
        });

        const delCustRes = await localStore.deleteCustomer('cust-plancha-keep', true, undefined, 'ADMIN');
        assert.equal(delCustRes.mode, 'HARD_DELETED', 'Sin abonos completados ni historial pagado debe eliminar definitivamente');
        assert.equal(
          localStore.getCustomers().some((c) => c.id === 'cust-plancha-keep'),
          false,
          'Cliente eliminado debe desaparecer localmente'
        );
        assert.equal(
          localStore.getCashMovements().some((cm) => cm.referenceId === recordedPay.payment.id),
          false,
          'Movimientos de caja ligados a payment.id del cliente eliminado deben limpiarse sin dejar huérfanos'
        );
        assert.equal(
          localStore.getPendingDeletedCustomerIds().includes('cust-plancha-keep'),
          true,
          'Debe quedar lápida local pendiente hasta confirmarse en Supabase'
        );

        // Simular fallo temporal de red en deleteCustomerCompletely -> merge NO debe resucitar al cliente
        let cloudDeletedCustId = '';
        supabaseSyncService.deleteCustomerCompletely = async (cid) => {
          cloudDeletedCustId = cid;
          return { ok: false, networkError: true, error: 'Offline' };
        };
        const staleCustomerSnapshot = {
          id: 'cust-plancha-keep',
          routeId: 'rt-c995615d-01',
          assignedCollectorId: 'usr-col-c995615d-2',
          fullName: 'Cliente Activo Plancha',
          documentNumber: '900112233',
          phone: '3001234567',
          whatsappPhone: '3001234567',
          address: 'Calle 1',
          neighborhood: 'Centro',
          city: 'Valledupar',
          occupation: 'Comerciante',
          orderIndex: 1,
          status: 'ACTIVE' as const,
          references: [],
          createdAt: '2026-11-26',
          updatedAt: '2026-11-26',
        };
        supabaseSyncService.pullFullPortfolio = async () => ({
          office: null,
          users: localStore.getUsers(),
          routes: localStore.getRoutes(),
          customers: [staleCustomerSnapshot, ...localStore.getCustomers()],
          loans: [deletedLoan.loan],
          installments: deletedLoan.installments,
          payments: [recordedPay.payment],
          renewals: [],
          settlements: [],
          cashMovements: [],
          deletedCustomerIds: [],
        });
        await cloudSyncEngine.syncBidirectional('');
        assert.equal(cloudDeletedCustId, 'cust-plancha-keep', 'syncBidirectional debe reintentar borrado pendiente');
        assert.equal(
          localStore.getCustomers().some((c) => c.id === 'cust-plancha-keep'),
          false,
          'Lápida local debe impedir que un pull viejo resucite al cliente eliminado'
        );

        // Cuando vuelve la señal y Supabase confirma el borrado -> la lápida pendiente se limpia
        supabaseSyncService.deleteCustomerCompletely = async () => ({ ok: true, deleted: true });
        await cloudSyncEngine.syncBidirectional('');
        assert.equal(
          localStore.getPendingDeletedCustomerIds().includes('cust-plancha-keep'),
          false,
          'Una vez confirmado en Supabase, la lápida pendiente debe limpiarse'
        );

        //       3) Lápida remota (cliente eliminado desde otro dispositivo) lo purga localmente
        await localStore.mergeCloudPortfolio({
          users: localStore.getUsers(),
          routes: localStore.getRoutes(),
          customers: localStore.getCustomers(),
          loans: [],
          installments: [],
          payments: [],
          renewals: [],
          settlements: [],
          cashMovements: [],
          deletedCustomerIds: ['cust-orphan-on-ghost'],
        });
        assert.equal(
          localStore.getCustomers().some((c) => c.id === 'cust-orphan-on-ghost'),
          false,
          'Lápida remota deletedCustomerIds debe eliminar el cliente también en otros dispositivos'
        );

        // 10. Regresión Spec 018 (Sincronización bidireccional en tiempo real de políticas + cursor sync_version):
        const origGetSyncVersion = supabaseSyncService.getOfficeSyncVersion.bind(supabaseSyncService);
        const origUpsertOfficeSpec18 = supabaseSyncService.upsertOffice;
        const origPushSpec18 = supabaseSyncService.pushFullPortfolio;
        const origPullSpec18 = supabaseSyncService.pullFullPortfolio;
        try {
          cloudSyncEngine.resetSyncCursorForTests();
          let upsertIncludePoliciesSeen: boolean | undefined;
          let upsertCount = 0;
          let pushCount = 0;
          let pullCount = 0;

          supabaseSyncService.upsertOffice = async (_id, _cfg, _followUp, options) => {
            upsertCount += 1;
            upsertIncludePoliciesSeen = options?.includePolicies;
            return true;
          };
          supabaseSyncService.pushFullPortfolio = async () => {
            pushCount += 1;
            return { ok: true };
          };
          supabaseSyncService.pullFullPortfolio = async () => {
            pullCount += 1;
            return {
              office: {
                id: 'off-c995615df9',
                company_name: 'Inversiones La Plancha Central',
                city: 'Valledupar',
                support_phone: '3009998877',
                sync_version: 42,
                updated_at: '2026-11-28T23:55:00.000Z',
                settings: {
                  allowRouteNewLoans: false,
                  allowCollectorExpenses: false,
                  allowRouteReorder: true,
                  allowPartialPayments: false,
                  maxNewLoanLimit: 250000,
                  defaultInterestRate: 0.18,
                  defaultInstallmentsCount: 24,
                  defaultFrequency: 'WEEKLY',
                  paperworkFeeEnabled: false,
                  paperworkRate: 3000,
                  excludeSundays: false,
                  graceDays: 2,
                  receiptFooterMessage: 'Gracias por su pago puntual',
                  settingsUpdatedAt: '2026-11-28T23:55:00.000Z',
                },
              },
              users: localStore.getUsers(),
              routes: localStore.getRoutes(),
              customers: localStore.getCustomers(),
              loans: localStore.getLoans(),
              installments: localStore.getInstallments(),
              payments: localStore.getPayments(),
              renewals: localStore.getRenewals(),
              settlements: localStore.getSettlements(),
              cashMovements: localStore.getCashMovements(),
              deletedCustomerIds: [],
            };
          };
          supabaseSyncService.getOfficeSyncVersion = async () => ({
            ok: true,
            syncVersion: 42,
            updatedAt: '2026-11-28T23:55:00.000Z',
          });

          // a) pollSyncCursor sin cambios locales hace PULL-ONLY (0 upserts / 0 pushes -> cero ping-pong)
          await localStore.clearSettingsLocalDirty();
          const pulledFromCursor = await cloudSyncEngine.pollSyncCursor();
          assert.equal(pulledFromCursor, true, 'pollSyncCursor debe descargar cuando sync_version avanza');
          assert.equal(pullCount, 1, 'Debe hacer exactamente 1 pullFullPortfolio');
          assert.equal(upsertCount, 0, 'Pull-only desde cursor JAMÁS debe disparar upsertOffice (cero ping-pong)');
          assert.equal(pushCount, 0, 'Pull-only desde cursor JAMÁS debe disparar pushFullPortfolio');
          assert.equal(cloudSyncEngine.getLastKnownSyncVersion(), 42);

          // b) Todas las políticas y datos de oficina de Desktop se fusionaron en el móvil
          const syncedCfg = localStore.getOfficeConfig();
          assert.equal(syncedCfg.companyName, 'Inversiones La Plancha Central');
          assert.equal(syncedCfg.supportPhone, '3009998877');
          assert.equal(syncedCfg.allowRouteNewLoans, false);
          assert.equal(syncedCfg.allowCollectorExpenses, false);
          assert.equal(syncedCfg.allowRouteReorder, true);
          assert.equal(syncedCfg.allowPartialPayments, false);
          assert.equal(syncedCfg.maxNewLoanLimit, 250000);
          assert.equal(syncedCfg.defaultInterestRate, 0.18);
          assert.equal(syncedCfg.defaultInstallmentsCount, 24);
          assert.equal(syncedCfg.defaultFrequency, 'WEEKLY');
          assert.equal(syncedCfg.graceDays, 2);
          assert.equal(syncedCfg.receiptFooterMessage, 'Gracias por su pago puntual');

          // c) Segundo poll con mismo sync_version (42) NO vuelve a descargar nada
          const secondPoll = await cloudSyncEngine.pollSyncCursor();
          assert.equal(secondPoll, false, 'Mismo sync_version no debe descargar de nuevo');
          assert.equal(pullCount, 1, 'pullCount debe mantenerse en 1');

          // d) Aplicación estricta en tiempo real para COBRADOR (préstamos bloqueados, gastos bloqueados, tope validado)
          const policyCustomer = await localStore.createCustomer({
            fullName: 'Cliente Prueba Políticas',
            documentNumber: '88776655',
            phone: '3001119999',
            address: 'Calle 5',
            neighborhood: 'Centro',
            routeId: localStore.getRoutes()[0]?.id || 'rt-c995615d-01',
            todayStr: '2026-11-28',
          });
          let collectorLoanBlocked = false;
          try {
            await localStore.createLoan({
              customerId: policyCustomer.id,
              principal: 100000,
              todayStr: '2026-11-28',
              callerRole: 'COBRADOR',
            });
          } catch {
            collectorLoanBlocked = true;
          }
          assert.equal(
            collectorLoanBlocked,
            true,
            'Cobrador debe quedar bloqueado para crear préstamos cuando allowRouteNewLoans=false'
          );

          let collectorExpenseBlocked = false;
          try {
            await localStore.recordRouteExpense({
              amount: 15000,
              category: 'GASOLINA',
              description: 'Moto',
              todayStr: '2026-11-28',
              callerRole: 'COBRADOR',
            });
          } catch {
            collectorExpenseBlocked = true;
          }
          assert.equal(
            collectorExpenseBlocked,
            true,
            'Cobrador debe quedar bloqueado para gastos cuando allowCollectorExpenses=false'
          );

          // Habilitar préstamos en ruta con tope $250.000: cobrador con $300.000 bloqueado, ADMIN permitido
          await localStore.updateOfficeConfig({ allowRouteNewLoans: true, maxNewLoanLimit: 250000 });
          assert.equal(
            localStore.isSettingsLocalDirty(),
            true,
            'Modificar políticas debe activar settingsLocalDirty'
          );
          let collectorOverLimitBlocked = false;
          try {
            await localStore.createLoan({
              customerId: policyCustomer.id,
              principal: 300000,
              todayStr: '2026-11-28',
              callerRole: 'COBRADOR',
            });
          } catch {
            collectorOverLimitBlocked = true;
          }
          assert.equal(
            collectorOverLimitBlocked,
            true,
            'Cobrador debe quedar bloqueado si supera maxNewLoanLimit'
          );

          // e) Dispositivo de COBRADOR JAMÁS sube políticas (includePolicies=false), ADMIN sí (includePolicies=true)
          cloudSyncEngine.setActiveUserRole('COBRADOR');
          upsertIncludePoliciesSeen = undefined;
          await cloudSyncEngine.syncBidirectional('');
          assert.equal(
            upsertIncludePoliciesSeen,
            false,
            'Un dispositivo con rol COBRADOR jamás debe sobrescribir políticas de la oficina'
          );

          // Re-marcar cambio local desde rol ADMIN -> debe subir con includePolicies=true y limpiar bandera dirty
          await localStore.updateOfficeConfig({ allowCollectorExpenses: true });
          cloudSyncEngine.setActiveUserRole('ADMIN');
          upsertIncludePoliciesSeen = undefined;
          await cloudSyncEngine.syncBidirectional('');
          assert.equal(
            upsertIncludePoliciesSeen,
            true,
            'Un ADMIN que edita políticas en móvil debe subirlas con includePolicies=true'
          );
          assert.equal(
            localStore.isSettingsLocalDirty(),
            false,
            'Tras subir políticas con éxito, settingsLocalDirty debe limpiarse'
          );
        } finally {
          supabaseSyncService.getOfficeSyncVersion = origGetSyncVersion;
          supabaseSyncService.upsertOffice = origUpsertOfficeSpec18;
          supabaseSyncService.pushFullPortfolio = origPushSpec18;
          supabaseSyncService.pullFullPortfolio = origPullSpec18;
        }
      } finally {
        supabaseSyncService.deleteCustomerCompletely = origDeleteCust;
      }
    } finally {
      unsubMut();
      supabaseSyncService.refreshCloudSession = origRefresh;
      supabaseSyncService.deleteEmptyRoute = origDeleteRoute;
    }

    // 14. Regresión paridad Base/Cartera: un reverso histórico viejo NO debe permitir que cuotas atrasadas
    // borren amortización de pagos posteriores ni descuadren Base en Caja vs Patrimonio Administrativo
    await localStore.applyLinkedOfficeBundle({
      officeId: 'off-parity-1',
      activationCode: 'KRD-PAR-2026',
      companyName: 'Parity Test',
      licenseStatus: 'ACTIVE',
      users: [{ id: 'usr-col-1', name: 'Cobrador', email: 'col1@kredia.app', username: 'col1', password: '', role: 'COBRADOR', isActive: true, assignedRouteIds: ['route-1'], createdAt: '2026-11-14' }],
      routes: [{ id: 'route-1', name: 'Ruta 1', code: 'R1', collectorId: 'usr-col-1', targetAdministrative: 0, initialCashBase: 0, isActive: true, createdAt: '2026-11-14' }],
      portfolio: {
        customers: [{
          id: 'cust-roiner', fullName: 'Roiner Diaz', documentNumber: '1001', phone: '300',
          address: '', neighborhood: '', city: '', occupation: '', businessName: '',
          references: [],
          assignedCollectorId: 'usr-col-1', routeId: 'route-1', status: 'ACTIVE', createdAt: '2026-11-14', updatedAt: '2026-11-14',
        }],
        loans: [{
          id: 'loan-roiner', loanNumber: '#00116', customerId: 'cust-roiner', routeId: 'route-1',
          collectorId: 'usr-col-1', principal: 300000, interestRate: 0.2, interestType: 'FLAT_INITIAL_CAPITAL',
          interestAmount: 60000, totalAgreed: 360000, installmentCount: 30, installmentAmount: 12000,
          frequency: 'DAILY', startDate: '2026-11-14', endDate: '2026-12-19', status: 'ACTIVE',
          createdAt: '2026-11-14', updatedAt: '2026-11-29',
        }],
        installments: Array.from({ length: 30 }, (_, idx) => {
          const n = idx + 1;
          // Simular estado corrupto en la nube: solo $42.000 pagados (cuotas 1..3 pagas, cuota 4 $6.000)
          const paid = n <= 3 ? 12000 : (n === 4 ? 6000 : 0);
          return {
            id: `loan-roiner-cuota-${n}`, loanId: 'loan-roiner', installmentNumber: n,
            dueDate: `2026-11-${String(Math.min(30, 14 + idx)).padStart(2, '0')}`,
            expectedAmount: 12000, paidAmount: paid, pendingAmount: 12000 - paid,
            status: paid === 12000 ? 'PAGADA' : (paid > 0 ? 'PARCIAL' : 'PENDIENTE'),
          };
        }),
        payments: [
          { id: 'p-rev-old', idempotencyKey: 'idem-rev-old', loanId: 'loan-roiner', customerId: 'cust-roiner', collectorId: 'usr-col-1', sessionId: 's1', amountReceived: 10000, paymentMethod: 'CASH', status: 'REVERSED', createdAt: '2026-11-14', installmentsBreakdown: [] },
          { id: 'p-1', idempotencyKey: 'idem-p-1', loanId: 'loan-roiner', customerId: 'cust-roiner', collectorId: 'usr-col-1', sessionId: 's1', amountReceived: 10000, paymentMethod: 'CASH', status: 'COMPLETED', createdAt: '2026-11-14', installmentsBreakdown: [] },
          { id: 'p-2', idempotencyKey: 'idem-p-2', loanId: 'loan-roiner', customerId: 'cust-roiner', collectorId: 'usr-col-1', sessionId: 's2', amountReceived: 12000, paymentMethod: 'CASH', status: 'COMPLETED', createdAt: '2026-11-18', installmentsBreakdown: [] },
          { id: 'p-3', idempotencyKey: 'idem-p-3', loanId: 'loan-roiner', customerId: 'cust-roiner', collectorId: 'usr-col-1', sessionId: 's3', amountReceived: 10000, paymentMethod: 'CASH', status: 'COMPLETED', createdAt: '2026-11-21', installmentsBreakdown: [] },
          { id: 'p-4', idempotencyKey: 'idem-p-4', loanId: 'loan-roiner', customerId: 'cust-roiner', collectorId: 'usr-col-1', sessionId: 's4', amountReceived: 10000, paymentMethod: 'CASH', status: 'COMPLETED', createdAt: '2026-11-25', installmentsBreakdown: [] },
          { id: 'p-5', idempotencyKey: 'idem-p-5', loanId: 'loan-roiner', customerId: 'cust-roiner', collectorId: 'usr-col-1', sessionId: 's5', amountReceived: 12000, paymentMethod: 'CASH', status: 'COMPLETED', createdAt: '2026-11-28', installmentsBreakdown: [] },
          { id: 'p-6', idempotencyKey: 'idem-p-6', loanId: 'loan-roiner', customerId: 'cust-roiner', collectorId: 'usr-col-1', sessionId: 's6', amountReceived: 10000, paymentMethod: 'CASH', status: 'COMPLETED', createdAt: '2026-11-29', installmentsBreakdown: [] },
        ],
        renewals: [],
        settlements: [],
        cashMovements: [
          { id: 'cm-inj', routeId: 'route-1', collectorId: 'usr-col-1', sessionId: 's1', type: 'INCOME', category: 'CAPITAL_INJECTION', amount: 300000, description: 'Base', createdAt: '2026-11-14T00:00:00' },
          { id: 'cm-disb', routeId: 'route-1', collectorId: 'usr-col-1', sessionId: 's1', type: 'EXPENSE', category: 'LOAN_DISBURSEMENT', amount: 300000, referenceId: 'loan-roiner', description: 'Desembolso', createdAt: '2026-11-14T01:00:00' },
        ],
      },
      preserveLocalPortfolio: false,
    });

    // También probar mergeCloudPortfolio trayendo cuotas viejas + reverso histórico antiguo: NO debe retroceder
    await localStore.mergeCloudPortfolio({
      users: [],
      routes: [],
      customers: [],
      loans: [],
      installments: [
        { id: 'loan-roiner-cuota-4', loanId: 'loan-roiner', installmentNumber: 4, dueDate: '2026-11-18', expectedAmount: 12000, paidAmount: 6000, pendingAmount: 6000, status: 'PARCIAL' },
        { id: 'loan-roiner-cuota-5', loanId: 'loan-roiner', installmentNumber: 5, dueDate: '2026-11-19', expectedAmount: 12000, paidAmount: 0, pendingAmount: 12000, status: 'PENDIENTE' },
        { id: 'loan-roiner-cuota-6', loanId: 'loan-roiner', installmentNumber: 6, dueDate: '2026-11-20', expectedAmount: 12000, paidAmount: 0, pendingAmount: 12000, status: 'PENDIENTE' },
      ],
      payments: [
        { id: 'p-rev-old', idempotencyKey: 'idem-rev-old', loanId: 'loan-roiner', customerId: 'cust-roiner', collectorId: 'usr-col-1', sessionId: 's1', amountReceived: 10000, paymentMethod: 'CASH', status: 'REVERSED', createdAt: '2026-11-14', installmentsBreakdown: [] },
      ],
      renewals: [],
      settlements: [],
      cashMovements: [],
    });

    const reconciledInsts = localStore.getInstallmentsByLoanId('loan-roiner');
    const reconciledPaidSum = reconciledInsts.reduce((s, i) => s + i.paidAmount, 0);
    const reconciledPendingSum = reconciledInsts.reduce((s, i) => s + i.pendingAmount, 0);
    assert.equal(reconciledPaidSum, 64000, 'Reconciliación FIFO debe restaurar los $64.000 completos de pagos COMPLETED');
    assert.equal(reconciledPendingSum, 296000, 'Saldo pendiente debe quedar exactamente en $296.000');
    const parityMetrics = localStore.getDailyRouteMetrics('2026-12-01', 'route-1');
    assert.equal(parityMetrics.cashAvailableInHand, 64000, 'Base en Caja debe coincidir exactamente con el efectivo cobrado ($64.000)');
    assert.equal(parityMetrics.activeCapitalInStreet, 296000, 'Cartera en Calle debe ser $296.000');
    assert.equal(parityMetrics.totalAdministrativeCapital, 360000, 'Administrativo = Cartera ($296.000) + Base ($64.000) = $360.000 exactos');

    // 15. Regresión Bugfix mobile-settlement-sync-immutable-trigger:
    // pushFullPortfolio debe enviar daily_settlements con ignoreDuplicates: true, tolerar 42501 IMMUTABLE_SETTLEMENT_VIOLATION
    // en filas históricas ya selladas y SIEMPRE continuar subiendo liquidaciones nuevas, cash_movements y financial_events.
    {
      const prevClient = (supabaseSyncService as any).client;
      const calls: Array<{ table: string; opts: any; count: number }> = [];
      let settlementBatchAttempt = 0;
      const insertedSettlementIds: string[] = [];
      const insertedCashIds: string[] = [];
      (supabaseSyncService as any).client = {
        from: (table: string) => ({
          upsert: async (rows: any, opts?: any) => {
            const list = Array.isArray(rows) ? rows : [rows];
            calls.push({ table, opts, count: list.length });
            if (table === 'daily_settlements') {
              settlementBatchAttempt += 1;
              if (Array.isArray(rows) && settlementBatchAttempt === 1) {
                return {
                  error: {
                    code: '42501',
                    message: 'IMMUTABLE_SETTLEMENT_VIOLATION: Las liquidaciones diarias cerradas son inmutables.',
                  },
                };
              }
              for (const r of list) {
                if (r.id === 'set-old-settled') {
                  return {
                    error: {
                      code: '42501',
                      message: 'IMMUTABLE_SETTLEMENT_VIOLATION: Las liquidaciones diarias cerradas son inmutables.',
                    },
                  };
                }
                insertedSettlementIds.push(r.id);
              }
            }
            if (table === 'cash_movements') {
              for (const r of list) insertedCashIds.push(r.id);
            }
            return { error: null };
          },
        }),
      };
      try {
        const res = await origPush('off-bugfix-set', {
          customers: [],
          loans: [],
          installments: [],
          payments: [],
          renewals: [],
          settlements: [
            {
              id: 'set-old-settled',
              sessionId: 'ses-2026-11-30',
              date: '2026-11-30',
              routeId: 'route-1',
              collectorId: 'usr-col-1',
              plenoCollection: 402000,
              expectedCollection: 674000,
              actualCollection: 402000,
              pendingCollection: 272000,
              salidasCount: 0,
              salidasCapitalPlaced: 0,
              salidasRefinancedBalance: 0,
              salidasNetCashDisbursed: 0,
              newLoansCount: 0,
              newLoansCapitalPlaced: 0,
              renewalsCount: 0,
              renewalsCapitalPlaced: 0,
              actualCashDisbursedTotal: 0,
              recoveredDelinquency: 0,
              collectedCash: 402000,
              collectedTransfers: 0,
              cashHandedOver: 402000,
              cashDifference: 0,
              status: 'SETTLED',
              settledAt: '2026-12-01T23:38:28.362Z',
            },
            {
              id: 'set-new-2026-12-03',
              sessionId: 'ses-2026-12-03',
              date: '2026-12-03',
              routeId: 'route-1',
              collectorId: 'usr-col-1',
              plenoCollection: 37000,
              expectedCollection: 50000,
              actualCollection: 37000,
              pendingCollection: 13000,
              salidasCount: 0,
              salidasCapitalPlaced: 0,
              salidasRefinancedBalance: 0,
              salidasNetCashDisbursed: 0,
              newLoansCount: 0,
              newLoansCapitalPlaced: 0,
              renewalsCount: 0,
              renewalsCapitalPlaced: 0,
              actualCashDisbursedTotal: 0,
              recoveredDelinquency: 0,
              collectedCash: 37000,
              collectedTransfers: 0,
              cashHandedOver: 37000,
              cashDifference: 0,
              status: 'SETTLED',
              settledAt: '2026-12-05T23:45:00.000Z',
            },
          ],
          cashMovements: [
            {
              id: 'cm-after-set-2026-12-03',
              routeId: 'route-1',
              collectorId: 'usr-col-1',
              sessionId: 'ses-2026-12-03',
              type: 'INCOME',
              category: 'COLLECTION',
              amount: 37000,
              description: 'Cobros sábado',
              createdAt: '2026-12-03T18:00:00',
            },
          ],
        });
        assert.equal(res.ok, true, `pushFullPortfolio debe completar sin abortar ante 42501 histórico: ${res.error || ''}`);
        const firstSetCall = calls.find((c) => c.table === 'daily_settlements');
        assert.equal(firstSetCall?.opts?.onConflict, 'id', 'daily_settlements debe usar onConflict: id');
        assert.equal(firstSetCall?.opts?.ignoreDuplicates, true, 'daily_settlements debe usar ignoreDuplicates: true');
        assert.equal(insertedSettlementIds.includes('set-new-2026-12-03'), true, 'La liquidación nueva del sábado debe subirse a Supabase');
        assert.equal(insertedCashIds.includes('cm-after-set-2026-12-03'), true, 'cash_movements debe ejecutarse tras daily_settlements sin abortarse');
      } finally {
        (supabaseSyncService as any).client = prevClient;
      }
    }

    // 16. Regresión Cobrador/Supervisor RLS: un COBRADOR NO debe llamar syncUsersAndRoutes (bloqueado por RLS admin),
    // debe subir directamente sus cobros/liquidaciones/caja con pushFullPortfolio.
    {
      let calledSyncUsersRoutes = false;
      let calledPushForCollector = false;
      supabaseSyncService.isConnected = () => true;
      supabaseSyncService.setSessionToken = () => {};
      supabaseSyncService.checkOfficeLicense = async () => ({ active: true, status: 'ACTIVE', expiresAt: null, sessionInvalid: false });
      supabaseSyncService.upsertOffice = async () => true;
      supabaseSyncService.syncUsersAndRoutes = async () => {
        calledSyncUsersRoutes = true;
        return { ok: false, sessionExpired: true, error: 'RLS admin only' };
      };
      supabaseSyncService.pushFullPortfolio = async () => {
        calledPushForCollector = true;
        return { ok: true };
      };
      supabaseSyncService.pullFullPortfolio = async () => null;
      await localStore.updateOfficeConfig({
        officeId: 'off-col-sync',
        cloudSessionToken: 'tok-col-valid',
      });
      cloudSyncEngine.setActiveUserRole('COBRADOR');
      const okCol = await cloudSyncEngine.syncBidirectional('');
      assert.equal(okCol, true, 'COBRADOR debe sincronizar sin tocar users/routes');
      assert.equal(calledSyncUsersRoutes, false, 'COBRADOR nunca debe invocar syncUsersAndRoutes');
      assert.equal(calledPushForCollector, true, 'COBRADOR debe ejecutar pushFullPortfolio');
      cloudSyncEngine.setActiveUserRole('ADMIN');
    }

    // 17. Regresión bloqueo isSyncing colgado (>30s en iOS Safari background): debe auto-liberarse y sincronizar
    {
      supabaseSyncService.syncUsersAndRoutes = async () => ({ ok: true });
      (cloudSyncEngine as any).isSyncing = true;
      (cloudSyncEngine as any).syncStartedAt = Date.now() - 45_000;
      const recovered = await cloudSyncEngine.syncBidirectional('');
      assert.equal(recovered, true, 'Bloqueo isSyncing colgado (>30s) debe auto-liberarse');
      assert.equal((cloudSyncEngine as any).isSyncing, false, 'isSyncing debe quedar en false al finalizar');
    }

    // 18. Regresión public.offices RLS UPDATE-only: upsertOffice debe usar .update().eq() cuando la oficina ya existe
    {
      const prevClient = (supabaseSyncService as any).client;
      let usedUpdateEq = false;
      let usedUpsert = false;
      (supabaseSyncService as any).client = {
        from: (table: string) => ({
          select: () => ({
            eq: () => ({
              maybeSingle: async () => ({
                data: {
                  id: 'off-upd-only',
                  company_name: 'Inversiones FBV',
                  settings: { paperworkFeeEnabled: false },
                },
                error: null,
              }),
            }),
          }),
          update: () => ({
            eq: async () => {
              if (table === 'offices') usedUpdateEq = true;
              return { error: null };
            },
          }),
          upsert: async () => {
            if (table === 'offices') usedUpsert = true;
            return { error: { code: '42501', message: 'RLS blocks INSERT on offices' } };
          },
        }),
      };
      try {
        const updatedOk = await origUpsertOffice(
          'off-upd-only',
          {
            ...localStore.getOfficeConfig(),
            paperworkFeeEnabled: true,
            activeOperatingDateByRoute: { 'route-1': '2026-12-07' },
          },
          undefined,
          { includePolicies: true }
        );
        assert.equal(updatedOk, true, 'upsertOffice debe actualizar oficina existente usando UPDATE');
        assert.equal(usedUpdateEq, true, 'upsertOffice debe usar .update().eq() sobre public.offices');
        assert.equal(usedUpsert, false, 'upsertOffice NO debe usar .upsert() sobre una oficina existente');
      } finally {
        (supabaseSyncService as any).client = prevClient;
      }
    }

    // 19. Regresión anular-abono-no-reversa-base:
    //     (a) Reverso de abono baja exactamente la Base incluso tras desembolso posterior con caja negativa
    //     (b) Carrera de mergeCloudPortfolio con snapshot remoto atrasado (COMPLETED + PAGADA) NO resucita pago ni cuota
    //     (c) Conflicto 23505/409 en lote de pagos reintenta con ignoreDuplicates:false y fallback UPDATE por idempotency_key
    //     (d) Bloqueo de reverso en jornada SETTLED y crédito RENEWED; abono digital del día baja collectedDigitalToday
    {
      await localStore.resetToCleanProduction();
      const revRouteId = 'rt-rev-base-test';
      const revColId = 'usr-col-rev-base';
      const revAdminId = 'usr-adm-rev-base';
      const revDay = '2026-12-26';
      await localStore.saveUsersAndRoutes(
        [
          {
            id: revAdminId,
            name: 'Admin Rev',
            username: 'admin-rev',
            password: 'hash',
            email: 'admin@rev.local',
            role: 'ADMIN',
            assignedRouteIds: ['ALL', revRouteId],
            isActive: true,
            createdAt: revDay,
          },
          {
            id: revColId,
            name: 'Cobrador Rev',
            username: 'col-rev',
            password: 'hash',
            email: 'col@rev.local',
            role: 'COLLECTOR',
            assignedRouteIds: [revRouteId],
            isActive: true,
            createdAt: revDay,
          },
        ],
        [
          {
            id: revRouteId,
            name: 'Ruta Reverso Base',
            code: 'REV-01',
            collectorId: revColId,
            isActive: true,
            initialCashBase: 50000,
            targetAdministrative: 0,
            expectedCustomersCount: 2,
            createdAt: revDay,
          },
        ]
      );
      await localStore.updateOfficeConfig({ paperworkFeeEnabled: false }, { markPoliciesDirty: false });

      const custA = await localStore.createCustomer({
        fullName: 'Cliente Abono Reversado',
        documentNumber: '90088001',
        phone: '3001110001',
        address: 'Calle 1',
        neighborhood: 'Centro',
        routeId: revRouteId,
        collectorId: revColId,
        todayStr: revDay,
      });
      await new Promise((r) => setTimeout(r, 5));
      const custB = await localStore.createCustomer({
        fullName: 'Cliente Prestamo Posterior',
        documentNumber: '90088002',
        phone: '3001110002',
        address: 'Calle 2',
        neighborhood: 'Centro',
        routeId: revRouteId,
        collectorId: revColId,
        todayStr: revDay,
      });

      const loanA = await localStore.createLoan({
        customerId: custA.id,
        principal: 100000,
        interestRate: 0.2,
        installmentCount: 12,
        frequency: 'DAILY',
        routeId: revRouteId,
        collectorId: revColId,
        todayStr: '2026-12-20',
        isCardMigration: true,
      });
      const payCash = await localStore.recordPayment({
        loanId: loanA.loan.id,
        amountReceived: 10000,
        paymentMethod: 'CASH',
        collectorId: revColId,
        todayStr: revDay,
        idempotencyKey: 'idem-rev-cash-1',
      });
      const payDigital = await localStore.recordPayment({
        loanId: loanA.loan.id,
        amountReceived: 10000,
        paymentMethod: 'NEQUI',
        collectorId: revColId,
        todayStr: revDay,
        idempotencyKey: 'idem-rev-digital-1',
      });

      // Desembolso regular el mismo día superior a la base disponible -> lleva Base a negativo (-$140k)
      await localStore.createLoan({
        customerId: custB.id,
        principal: 200000,
        interestRate: 0.2,
        installmentCount: 24,
        frequency: 'DAILY',
        routeId: revRouteId,
        collectorId: revColId,
        todayStr: revDay,
        isCardMigration: false,
      });

      const beforeRev = localStore.getDailyRouteMetrics(revDay, revRouteId);
      // Base esperada: 50k (inicial) + 10k (efectivo) - 200k (desembolso) = -140k; Digital = 10k
      assert.equal(beforeRev.cashAvailableInHand, -140000, 'Base antes de anular abono con préstamo posterior');
      assert.equal(beforeRev.collectedDigitalToday, 10000, 'Digital antes de anular abono digital');

      // Capturar snapshot remoto atrasado (antes del reverso) para simular carrera de pullOnlyFromCloud
      const staleRemotePayments = JSON.parse(JSON.stringify(localStore.getPayments()));
      const staleRemoteInstallments = JSON.parse(JSON.stringify(localStore.getInstallments()));
      const staleRemoteLoans = JSON.parse(JSON.stringify(localStore.getLoans()));

      // (a) Anular abono en efectivo -> Base debe bajar exactamente -$10.000 (-140k -> -150k)
      await localStore.reversePayment({
        paymentId: payCash.payment.id,
        reason: 'Error de digitacion',
        userRole: 'ADMIN',
        userId: revAdminId,
        todayStr: revDay,
      });
      const afterCashRev = localStore.getDailyRouteMetrics(revDay, revRouteId);
      assert.equal(
        afterCashRev.cashAvailableInHand,
        beforeRev.cashAvailableInHand - 10000,
        'Anular abono en efectivo debe bajar la Base en exactamente -$10.000 aunque haya desembolsos con caja negativa'
      );
      assert.equal(
        afterCashRev.activeCapitalInStreet,
        beforeRev.activeCapitalInStreet + 10000,
        'Anular abono en efectivo debe subir la Cartera en Calle en exactamente +$10.000'
      );
      assert.equal(
        afterCashRev.totalAdministrativeCapital,
        beforeRev.totalAdministrativeCapital,
        'Patrimonio administrativo debe permanecer inmutable tras anular abono'
      );
      const revCm = localStore
        .getCashMovements()
        .find((cm) => cm.category === 'PAYMENT_REVERSAL' && cm.referenceId === payCash.payment.id);
      assert.equal(Boolean(revCm), true, 'Debe existir movimiento PAYMENT_REVERSAL');
      assert.equal(revCm!.createdAt.endsWith('Z'), false, 'Timestamp de reverso no debe llevar sufijo Z sobre hora local');

      const revertedInst1 = localStore
        .getInstallments()
        .find((i) => i.loanId === loanA.loan.id && i.installmentNumber === 1);
      assert.equal(revertedInst1?.paidAmount, 0, 'Cuota 1 debe quedar en $0 pagado');
      assert.equal(revertedInst1?.lastPaymentDate, undefined, 'Cuota 1 revertida debe limpiar lastPaymentDate');

      // (b) Simular carrera de pullOnlyFromCloud con snapshot remoto atrasado (COMPLETED + cuota PAGADA)
      await localStore.mergeCloudPortfolio({
        office: null,
        users: localStore.getUsers(),
        routes: localStore.getRoutes(),
        customers: localStore.getCustomers(),
        loans: staleRemoteLoans,
        installments: staleRemoteInstallments,
        payments: staleRemotePayments,
        renewals: [],
        settlements: [],
        cashMovements: localStore.getCashMovements().filter((cm) => cm.category !== 'PAYMENT_REVERSAL'),
      });
      const payAfterStaleMerge = localStore.getPayments().find((p) => p.id === payCash.payment.id);
      const inst1AfterStaleMerge = localStore
        .getInstallments()
        .find((i) => i.loanId === loanA.loan.id && i.installmentNumber === 1);
      const metricsAfterStaleMerge = localStore.getDailyRouteMetrics(revDay, revRouteId);
      assert.equal(payAfterStaleMerge?.status, 'REVERSED', 'mergeCloudPortfolio JAMÁS debe resucitar pago REVERSED a COMPLETED');
      assert.equal(inst1AfterStaleMerge?.paidAmount, 0, 'mergeCloudPortfolio JAMÁS debe resucitar cuota revertida localmente');
      assert.equal(
        metricsAfterStaleMerge.cashAvailableInHand,
        -150000,
        'Base debe mantenerse exactamente en -$150.000 tras merge con snapshot remoto atrasado'
      );

      // (c) Anular abono digital del día -> baja collectedDigitalToday en -$10.000 y deja Base física intacta
      await localStore.reversePayment({
        paymentId: payDigital.payment.id,
        reason: 'Transferencia rechazada',
        userRole: 'ADMIN',
        userId: revAdminId,
        todayStr: revDay,
      });
      const afterDigitalRev = localStore.getDailyRouteMetrics(revDay, revRouteId);
      assert.equal(afterDigitalRev.collectedDigitalToday, 0, 'Anular abono Nequi de hoy debe bajar digital en -$10.000');
      assert.equal(afterDigitalRev.cashAvailableInHand, -150000, 'Anular abono Nequi de hoy no debe alterar efectivo base');

      // (d) Conflicto 23505/409 en lote de pagos -> debe reintentar con ignoreDuplicates:false y fallback UPDATE por idempotency_key
      const prevClient = (supabaseSyncService as any).client;
      const singleUpsertIgnoreFlags: boolean[] = [];
      let patchedReversedByIdem = false;
      (supabaseSyncService as any).client = {
        from: (table: string) => ({
          upsert: async (payload: any, opts?: any) => {
            if (table === 'payments') {
              if (Array.isArray(payload)) {
                return { error: { code: '23505', message: 'duplicate key value violates unique constraint uq_payments_office_idempotency' } };
              }
              singleUpsertIgnoreFlags.push(Boolean(opts?.ignoreDuplicates));
              return { error: { code: '23505', message: 'duplicate key value violates unique constraint uq_payments_office_idempotency' } };
            }
            return { error: null };
          },
          update: (vals: any) => ({
            eq: () => ({
              eq: async () => {
                if (table === 'payments' && vals?.status === 'REVERSED') {
                  patchedReversedByIdem = true;
                }
                return { error: null };
              },
            }),
          }),
        }),
      };
      try {
        const pushRes = await origPush('off-rev-409', {
          customers: [],
          loans: [],
          installments: [],
          payments: [payAfterStaleMerge!],
          renewals: [],
          settlements: [],
          cashMovements: [],
        });
        assert.equal(pushRes.ok, true, 'pushFullPortfolio debe tolerar 23505 sin perder reversos');
        assert.equal(singleUpsertIgnoreFlags.includes(false), true, 'Reintento individual debe usar ignoreDuplicates:false');
        assert.equal(patchedReversedByIdem, true, 'Pago REVERSED con 23505 debe propagar status=REVERSED vía UPDATE por idempotency_key');
      } finally {
        (supabaseSyncService as any).client = prevClient;
      }

      // (e) Bloqueo de reverso sobre jornada SETTLED
      const paySettled = await localStore.recordPayment({
        loanId: loanA.loan.id,
        amountReceived: 10000,
        paymentMethod: 'CASH',
        collectorId: revColId,
        todayStr: revDay,
        idempotencyKey: 'idem-rev-settled-1',
      });
      await localStore.mergeCloudPortfolio({
        office: null,
        users: [],
        routes: [],
        customers: [],
        loans: [],
        installments: [],
        payments: [],
        renewals: [],
        settlements: [
          {
            id: `set-locked-${revDay}`,
            sessionId: `ses-locked-${revDay}`,
            routeId: revRouteId,
            collectorId: revColId,
            date: revDay,
            plenoCollection: 10000,
            expectedCollection: 10000,
            actualCollection: 10000,
            pendingCollection: 0,
            salidasCount: 0,
            salidasCapitalPlaced: 0,
            salidasRefinancedBalance: 0,
            salidasNetCashDisbursed: 0,
            newLoansCount: 0,
            newLoansCapitalPlaced: 0,
            renewalsCount: 0,
            renewalsCapitalPlaced: 0,
            actualCashDisbursedTotal: 0,
            recoveredDelinquency: 0,
            collectedCash: 10000,
            collectedTransfers: 0,
            cashHandedOver: 10000,
            cashDifference: 0,
            status: 'SETTLED',
            settledAt: `${revDay}T22:00:00Z`,
          },
        ],
        cashMovements: [],
      });
      let blockedOnSettled = false;
      try {
        await localStore.reversePayment({
          paymentId: paySettled.payment.id,
          reason: 'Intento tras cierre sellado',
          userRole: 'ADMIN',
          userId: revAdminId,
          todayStr: revDay,
        });
      } catch {
        blockedOnSettled = true;
      }
      assert.equal(blockedOnSettled, true, 'reversePayment debe rechazar anulaciones sobre jornadas SETTLED cerradas');

      // (f) Auto-sanación en frío / merge cuando un cliente viejo ya había resucitado cuota-9 a PAGADA
      //     mientras el pago ya figuraba REVERSED (caso exacto #00149: 90k pagados en cuotas vs 80k en pagos COMPLETED)
      const nonMigCust = await localStore.createCustomer({
        fullName: 'Cliente AutoSaneamiento 00149',
        documentNumber: '1067600525',
        phone: '3005559999',
        address: 'Mayales',
        neighborhood: 'Mayales',
        routeId: revRouteId,
        collectorId: revColId,
        todayStr: revDay,
      });
      const nonMigLoan = await localStore.createLoan({
        customerId: nonMigCust.id,
        principal: 200000,
        interestRate: 0.2,
        installmentCount: 24,
        frequency: 'DAILY',
        routeId: revRouteId,
        collectorId: revColId,
        todayStr: '2026-12-10',
        isCardMigration: false,
      });
      const payKeep = await localStore.recordPayment({
        loanId: nonMigLoan.loan.id,
        amountReceived: 10000,
        paymentMethod: 'CASH',
        collectorId: revColId,
        todayStr: '2026-12-11',
        idempotencyKey: 'idem-heal-keep-1',
      });
      const payRev = await localStore.recordPayment({
        loanId: nonMigLoan.loan.id,
        amountReceived: 10000,
        paymentMethod: 'CASH',
        collectorId: revColId,
        todayStr: '2026-12-27',
        idempotencyKey: 'idem-heal-rev-2',
      });
      const baseWithTwoPaid = localStore.getDailyRouteMetrics('2026-12-27', revRouteId).cashAvailableInHand;
      // Simular estado corrupto en nube/caché: payRev = REVERSED, pero cuota #2 sigue PAGADA ($10k)
      const corruptedPayments = localStore.getPayments().map((p) =>
        p.id === payRev.payment.id ? { ...p, status: 'REVERSED' as const } : p
      );
      await localStore.mergeCloudPortfolio({
        office: null,
        users: localStore.getUsers(),
        routes: localStore.getRoutes(),
        customers: localStore.getCustomers(),
        loans: localStore.getLoans(),
        installments: localStore.getInstallments(), // cuota #1=$10k, cuota #2=$10k (exceso $10k)
        payments: corruptedPayments,
        renewals: [],
        settlements: localStore.getSettlements(),
        cashMovements: localStore.getCashMovements(),
      });
      const healedInst2 = localStore
        .getInstallments()
        .find((i) => i.loanId === nonMigLoan.loan.id && i.installmentNumber === 2);
      const baseAfterHeal = localStore.getDailyRouteMetrics('2026-12-27', revRouteId).cashAvailableInHand;
      assert.equal(healedInst2?.paidAmount, 0, 'Auto-sanación debe revertir cuota #2 excedente a $0 cuando payRev=REVERSED');
      assert.equal(
        baseAfterHeal,
        baseWithTwoPaid - 10000,
        'Base debe bajar exactamente -$10.000 tras auto-sanar la cuota excedente del pago anulado'
      );
      assert.equal(payKeep.payment.status, 'COMPLETED', 'Pago legítimo no anulado debe quedar intacto');
    }

    console.log('PASS cloud-sync-safety.test.ts (103/103 assertions)');
  } finally {
    restoreMocks();
  }
})();
