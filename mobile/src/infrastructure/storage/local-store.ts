/**
 * ALMACENAMIENTO LOCAL OFFLINE-FIRST (AsyncStorage + Memoria Reactiva)
 *
 * Permite que el cobrador en la calle opere 100% sin conexión a Internet.
 * Todas las operaciones se persisten inmediatamente en almacenamiento local con claves de idempotencia
 * y pueden exportarse como paquetes JSON compatibles con cartera.db (SQLite).
 */

import AsyncStorage from '@react-native-async-storage/async-storage';
import {
  User,
  UserRole,
  Customer,
  Route,
  Loan,
  Installment,
  Payment,
  Renewal,
  CollectionSession,
  DailySettlement,
  PaymentPromise,
  CashMovement,
  AuditLog,
  PaymentMethod,
  LoanFrequency,
  DailyRouteMetrics,
  MobileSyncPackage,
  NonPaymentVisit,
  NonPaymentReason,
  OfficeCompanyConfig,
} from '../../core/domain/types';
import {
  INITIAL_USERS,
  INITIAL_ROUTES,
  INITIAL_CUSTOMERS,
  INITIAL_LOANS,
  INITIAL_INSTALLMENTS,
  INITIAL_SESSION,
  INITIAL_PROMISES,
  INITIAL_CASH_MOVEMENTS,
} from './initial-data';
import {
  applyPaymentToLoan,
  calculateDailyCashReconciliation,
  calculateDelinquencyMetrics,
  calculateLoanSummary,
  calculatePaperworkFee,
  calculateRenewalDisbursement,
  generateAnchoredMigrationSchedule,
  generateInstallments,
  getLocalTodayStr,
  addDaysToDate,
  reschedulePendingInstallmentDates,
  validateAgreedFirstDueDate,
} from '../../core/domain/calculator';
import {
  hashPassword,
  verifyPassword,
  isHashedPassword,
  validateSecurePassword,
  encryptBackupData,
  decryptBackupData,
} from '../../core/utils/security';
import { perfMonitor } from '../telemetry/perf-monitor';

export const DEFAULT_OFFICE_CONFIG: OfficeCompanyConfig = {
  companyName: '',
  taxId: '',
  city: '',
  address: '',
  supportPhone: '',
  receiptFooterMessage: 'Gracias por su puntualidad • Conserve este comprobante',
  defaultInterestRate: 0.20,
  defaultInstallmentsCount: 30,
  defaultFrequency: 'DAILY',
  excludeSundays: true,
  paperworkFeeEnabled: true,
  paperworkRate: 5000,
  graceDays: 0,
  maxNewLoanLimit: 500000,
  routeInitialCashBase: 0,
  allowRouteNewLoans: true,
  allowCollectorExpenses: true,
  allowRouteReorder: false,
  allowPartialPayments: true,
  officeServerUrl: 'http://192.168.1.10:8765',
  recoveryPin: '',
  autoCloudSyncEnabled: true,
  isSetupCompleted: false,
  officeId: '',
  activationCode: '',
  licenseStatus: 'ACTIVE',
  licensePlan: 'LIFETIME',
  licenseExpiresAt: null,
};

const STORAGE_KEYS = {
  USERS: '@prestamos_mobile_users_v1',
  ROUTES: '@prestamos_mobile_routes_v1',
  CUSTOMERS: '@prestamos_mobile_customers_v1',
  LOANS: '@prestamos_mobile_loans_v1',
  INSTALLMENTS: '@prestamos_mobile_installments_v1',
  SESSION: '@prestamos_mobile_session_v1',
  PAYMENTS: '@prestamos_mobile_payments_v1',
  RENEWALS: '@prestamos_mobile_renewals_v1',
  SETTLEMENTS: '@prestamos_mobile_settlements_v1',
  PROMISES: '@prestamos_mobile_promises_v1',
  CASH_MOVEMENTS: '@prestamos_mobile_cash_v1',
  NON_PAYMENT_VISITS: '@prestamos_mobile_non_payments_v1',
  AUDIT_LOGS: '@prestamos_mobile_audit_v1',
  OFFICE_CONFIG: '@prestamos_mobile_office_config_v1',
  ARCHIVED_LEDGER: '@prestamos_mobile_archived_ledger_v1',
  DELETED_CUSTOMERS: '@prestamos_mobile_deleted_customers_v1',
  PRUNED_LOANS: '@prestamos_mobile_pruned_loans_v1',
};

/**
 * Adaptador de almacenamiento seguro: Conecta AsyncStorage con window.localStorage en Web
 * Garantiza persistencia instantánea contra recargas accidentales (F5) o cierres de pestaña.
 */
const safeStorage = {
  getItem: async (key: string): Promise<string | null> => {
    let result: string | null = null;
    try {
      result = await AsyncStorage.getItem(key);
    } catch (e) {
      console.warn(`[safeStorage] AsyncStorage.getItem failed for ${key}:`, e);
    }
    if (!result && typeof window !== 'undefined' && window.localStorage) {
      try {
        result = window.localStorage.getItem(key);
      } catch (e) {
        console.warn(`[safeStorage] localStorage.getItem failed for ${key}:`, e);
      }
    }
    return result;
  },
  setItem: async (key: string, value: string): Promise<void> => {
    try {
      await AsyncStorage.setItem(key, value);
    } catch (e) {
      console.warn(`[safeStorage] AsyncStorage.setItem failed for ${key}:`, e);
    }
    if (typeof window !== 'undefined' && window.localStorage) {
      try {
        window.localStorage.setItem(key, value);
      } catch (e) {
        console.warn(`[safeStorage] localStorage.setItem failed for ${key}:`, e);
      }
    }
  },
  removeItem: async (key: string): Promise<void> => {
    try {
      await AsyncStorage.removeItem(key);
    } catch (e) {
      console.warn(`[safeStorage] AsyncStorage.removeItem failed for ${key}:`, e);
    }
    if (typeof window !== 'undefined' && window.localStorage) {
      try {
        window.localStorage.removeItem(key);
      } catch (e) {
        console.warn(`[safeStorage] localStorage.removeItem failed for ${key}:`, e);
      }
    }
  },
};

class LocalStore {
  private users: User[] = [...INITIAL_USERS];
  private routes: Route[] = [...INITIAL_ROUTES];
  private customers: Customer[] = [];
  private loans: Loan[] = [];
  private installments: Installment[] = [];
  private activeSession: CollectionSession | null = null;
  private payments: Payment[] = [];
  private renewals: Renewal[] = [];
  private settlements: DailySettlement[] = [];
  private promises: PaymentPromise[] = [];
  private cashMovements: CashMovement[] = [];
  private nonPaymentVisits: NonPaymentVisit[] = [];
  private auditLogs: AuditLog[] = [];
  private officeConfig: OfficeCompanyConfig = { ...DEFAULT_OFFICE_CONFIG };
  private pendingDeletedCustomerIds: string[] = [];
  private pendingPrunedLoanIds: string[] = [];

  // Índices en memoria O(1) y caché estilo Redis para los datos más consultados (Puntos 03, 08, 10 y 17)
  private installmentsByLoanId = new Map<string, Installment[]>();
  private paymentsByLoanId = new Map<string, Payment[]>();
  private activeLoanByCustomerId = new Map<string, Loan>();
  private metricsCache = new Map<string, DailyRouteMetrics>();
  private inFlightRequests = new Map<string, Promise<any>>();

  private isInitialized = false;
  private listeners: Array<() => void> = [];
  private localMutationListeners: Array<() => void> = [];

  private rebuildIndexes(): void {
    this.metricsCache.clear();
    this.installmentsByLoanId.clear();
    for (let i = 0; i < this.installments.length; i++) {
      const inst = this.installments[i];
      const bucket = this.installmentsByLoanId.get(inst.loanId);
      if (bucket) {
        bucket.push(inst);
      } else {
        this.installmentsByLoanId.set(inst.loanId, [inst]);
      }
    }

    this.paymentsByLoanId.clear();
    for (let i = 0; i < this.payments.length; i++) {
      const pay = this.payments[i];
      const bucket = this.paymentsByLoanId.get(pay.loanId);
      if (bucket) {
        bucket.push(pay);
      } else {
        this.paymentsByLoanId.set(pay.loanId, [pay]);
      }
    }

    this.activeLoanByCustomerId.clear();
    for (let i = 0; i < this.loans.length; i++) {
      const loan = this.loans[i];
      if (loan.status === 'ACTIVE' && !this.activeLoanByCustomerId.has(loan.customerId)) {
        this.activeLoanByCustomerId.set(loan.customerId, loan);
      }
    }
  }

  public subscribe(listener: () => void): () => void {
    this.listeners.push(listener);
    return () => {
      this.listeners = this.listeners.filter((l) => l !== listener);
    };
  }

  /**
   * Suscripción exclusiva para mutaciones locales (clientes, créditos, cobros, gastos, rutas)
   * excluyendo fusiones entrantes de nube y metadatos de sincronización para evitar bucles.
   */
  public subscribeLocalMutations(listener: () => void): () => void {
    this.localMutationListeners.push(listener);
    return () => {
      this.localMutationListeners = this.localMutationListeners.filter((l) => l !== listener);
    };
  }

  private notify(emitLocalMutation: boolean = true) {
    this.rebuildIndexes();
    this.listeners.forEach((l) => l());
    if (emitLocalMutation) {
      this.localMutationListeners.forEach((l) => {
        try {
          l();
        } catch {}
      });
    }
  }

  public async initialize(): Promise<void> {
    if (this.isInitialized) return;

    try {
      const [
        savedUsers,
        savedRoutes,
        savedCustomers,
        savedLoans,
        savedInstallments,
        savedSession,
        savedOperatingDate,
        savedPayments,
        savedRenewals,
        savedSettlements,
        savedPromises,
        savedCash,
        savedNonPayments,
        savedAudit,
        savedOfficeConfig,
        savedDeletedCustomers,
        savedPrunedLoans,
      ] = await Promise.all([
        safeStorage.getItem(STORAGE_KEYS.USERS),
        safeStorage.getItem(STORAGE_KEYS.ROUTES),
        safeStorage.getItem(STORAGE_KEYS.CUSTOMERS),
        safeStorage.getItem(STORAGE_KEYS.LOANS),
        safeStorage.getItem(STORAGE_KEYS.INSTALLMENTS),
        safeStorage.getItem(STORAGE_KEYS.SESSION),
        safeStorage.getItem('@prestamos_operating_date'),
        safeStorage.getItem(STORAGE_KEYS.PAYMENTS),
        safeStorage.getItem(STORAGE_KEYS.RENEWALS),
        safeStorage.getItem(STORAGE_KEYS.SETTLEMENTS),
        safeStorage.getItem(STORAGE_KEYS.PROMISES),
        safeStorage.getItem(STORAGE_KEYS.CASH_MOVEMENTS),
        safeStorage.getItem(STORAGE_KEYS.NON_PAYMENT_VISITS),
        safeStorage.getItem(STORAGE_KEYS.AUDIT_LOGS),
        safeStorage.getItem(STORAGE_KEYS.OFFICE_CONFIG),
        safeStorage.getItem(STORAGE_KEYS.DELETED_CUSTOMERS),
        safeStorage.getItem(STORAGE_KEYS.PRUNED_LOANS),
      ]);

      // Cargar cada colección de forma independiente y segura.
      // En instalaciones nuevas (limpias) NO se precargan usuarios ni rutas de "Inversiones FBV".
      if (savedUsers) {
        try { this.users = JSON.parse(savedUsers); } catch {}
      } else {
        this.users = [];
      }

      if (savedRoutes) {
        try { this.routes = JSON.parse(savedRoutes); } catch {}
      } else {
        this.routes = [];
      }

      if (savedCustomers) {
        try { this.customers = JSON.parse(savedCustomers); } catch {}
      } else {
        this.customers = [];
      }

      if (savedLoans) {
        try { this.loans = JSON.parse(savedLoans); } catch {}
      } else {
        this.loans = [];
      }

      if (savedInstallments) {
        try { this.installments = JSON.parse(savedInstallments); } catch {}
      } else {
        this.installments = [];
      }

      let parsedSavedSession: CollectionSession | null = null;
      if (savedSession) {
        try {
          const parsed = JSON.parse(savedSession);
          if (parsed && typeof parsed === 'object' && typeof parsed.date === 'string' && parsed.date.trim()) {
            parsedSavedSession = parsed;
          }
        } catch {}
      }
      if (parsedSavedSession) {
        this.activeSession = parsedSavedSession;
      } else {
        const calendarToday = getLocalTodayStr();
        const fallbackOpDate =
          typeof savedOperatingDate === 'string' &&
          /^\d{4}-\d{2}-\d{2}$/.test(savedOperatingDate.trim()) &&
          savedOperatingDate.trim() >= calendarToday
            ? savedOperatingDate.trim()
            : calendarToday;
        this.activeSession = {
          id: fallbackOpDate > calendarToday
            ? `session-${fallbackOpDate}-${this.routes[0]?.id || 'ruta'}`
            : `ses-${fallbackOpDate}`,
          routeId: this.routes[0]?.id || '',
          date: fallbackOpDate,
          collectorId: this.routes[0]?.collectorId || this.users.find((u) => u.role === 'COBRADOR')?.id || '',
          status: 'OPEN',
          startTime: '07:30:00',
          expectedCollection: 0,
          collectedAmount: 0,
          expectedCustomersCount: 0,
          visitedCustomersCount: 0,
          notes: 'Inicio de operación Kredia',
        };
      }

      if (savedPayments) {
        try { this.payments = JSON.parse(savedPayments); } catch {}
      } else {
        this.payments = [];
      }

      if (savedRenewals) {
        try { this.renewals = JSON.parse(savedRenewals); } catch {}
      } else {
        this.renewals = [];
      }

      if (savedSettlements) {
        try { this.settlements = JSON.parse(savedSettlements); } catch {}
      } else {
        this.settlements = [];
      }

      if (savedPromises) {
        try { this.promises = JSON.parse(savedPromises); } catch {}
      } else {
        this.promises = [];
      }

      if (savedCash) {
        try { this.cashMovements = JSON.parse(savedCash); } catch {}
      } else {
        this.cashMovements = [];
      }

      if (savedNonPayments) {
        try { this.nonPaymentVisits = JSON.parse(savedNonPayments); } catch {}
      } else {
        this.nonPaymentVisits = [];
      }

      if (savedAudit) {
        try { this.auditLogs = JSON.parse(savedAudit); } catch {}
      } else {
        this.auditLogs = [];
      }

      if (savedOfficeConfig) {
        try {
          this.officeConfig = { ...DEFAULT_OFFICE_CONFIG, ...JSON.parse(savedOfficeConfig) };
        } catch {
          this.officeConfig = { ...DEFAULT_OFFICE_CONFIG };
        }
      } else {
        this.officeConfig = { ...DEFAULT_OFFICE_CONFIG };
      }

      if (savedDeletedCustomers) {
        try {
          const parsed = JSON.parse(savedDeletedCustomers);
          this.pendingDeletedCustomerIds = Array.isArray(parsed)
            ? parsed.map((id) => String(id || '').trim()).filter(Boolean)
            : [];
        } catch {
          this.pendingDeletedCustomerIds = [];
        }
      } else {
        this.pendingDeletedCustomerIds = [];
      }

      if (savedPrunedLoans) {
        try {
          const parsed = JSON.parse(savedPrunedLoans);
          this.pendingPrunedLoanIds = Array.isArray(parsed)
            ? parsed.map((id) => String(id || '').trim()).filter(Boolean)
            : [];
        } catch {
          this.pendingPrunedLoanIds = [];
        }
      } else {
        this.pendingPrunedLoanIds = [];
      }

      // Compatibilidad con dispositivos antiguos que ya tenían datos reales locales antes de la vinculación multi-oficina
      const hasLegacyLocalPortfolio =
        this.customers.length > 0 ||
        this.loans.length > 0 ||
        this.payments.length > 0 ||
        Boolean(this.officeConfig.companyName?.trim());
      if (hasLegacyLocalPortfolio && !this.officeConfig.isSetupCompleted) {
        this.officeConfig.isSetupCompleted = true;
      }

      // Eliminar contraseñas predeterminadas heredadas ('123')
      let sanitizedLegacyPasswords = false;
      this.users = this.users.map((u) => {
        if (u.password === '123') {
          sanitizedLegacyPasswords = true;
          return { ...u, password: '' };
        }
        return u;
      });

      // Sanear usuarios y rutas fantasma heredadas (sin fabricar jamás cobradores vacíos ni rutas falsas)
      let usersOrRoutesHealed = sanitizedLegacyPasswords;
      const referencedUserIds = new Set<string>([
        ...this.customers.map((c) => c.assignedCollectorId).filter(Boolean),
        ...this.loans.map((l) => l.collectorId).filter(Boolean),
        ...this.payments.map((p) => p.collectorId).filter(Boolean),
      ]);
      const cleanedUsers = this.users.filter((u) => {
        const hasPassword = Boolean((u.password || '').trim());
        const isGhostPlaceholder =
          !hasPassword &&
          u.role === 'COBRADOR' &&
          (/^usr-col-\d+$/.test(u.id) || /^ruta\d+$/i.test((u.username || '').trim())) &&
          !referencedUserIds.has(u.id);
        return !isGhostPlaceholder;
      });
      if (cleanedUsers.length !== this.users.length) {
        this.users = cleanedUsers;
        usersOrRoutesHealed = true;
      }

      const validUserIdsWithPass = new Set(
        this.users
          .filter((u) => Boolean((u.username || '').trim()) && Boolean((u.password || '').trim()))
          .map((u) => u.id)
      );
      const referencedRouteIds = new Set<string>([
        ...this.customers.map((c) => c.routeId).filter(Boolean),
        ...this.loans.map((l) => l.routeId).filter(Boolean),
      ]);

      // Limpiar referencias a cobradores fantasma borrados en rutas existentes
      this.routes = this.routes.map((rt) => {
        if (rt.collectorId && !this.users.some((u) => u.id === rt.collectorId)) {
          usersOrRoutesHealed = true;
          return { ...rt, collectorId: '' };
        }
        return rt;
      });

      // Si hay más de 1 ruta local, podar rutas fantasma vacías sin cobrador real (ej. route-norte / RN-01)
      if (this.routes.length > 1) {
        const realRoutes = this.routes.filter(
          (r) =>
            (Boolean((r.collectorId || '').trim()) && validUserIdsWithPass.has(r.collectorId)) ||
            referencedRouteIds.has(r.id)
        );
        if (realRoutes.length > 0 && realRoutes.length < this.routes.length) {
          this.routes = realRoutes;
          usersOrRoutesHealed = true;
        }
      }

      if (usersOrRoutesHealed) {
        safeStorage.setItem(STORAGE_KEYS.USERS, JSON.stringify(this.users));
        safeStorage.setItem(STORAGE_KEYS.ROUTES, JSON.stringify(this.routes));
      }

        // =========================================================================
        // MIGRACIÓN Y AUTO-SANACIÓN V1 -> V2 (Teléfonos con versión anterior)
        // =========================================================================
        // 1. Purgar únicamente movimientos obsoletos de 'Base sugerida' ($200.000) heredados de v1.
        // NUNCA tocar inyecciones reales de capital (CAPITAL_INJECTION) ni movimientos válidos que mencionen "Base".
        const isLegacySuggestedBase = (cm: any): boolean => {
          if (!cm || cm.category === 'CAPITAL_INJECTION') return false;
          const desc = typeof cm.description === 'string' ? cm.description.toLowerCase() : '';
          const notes = typeof cm.notes === 'string' ? cm.notes.toLowerCase() : '';
          return (
            desc.includes('base sugerida') ||
            notes.includes('base sugerida') ||
            (cm.category === 'ADJUSTMENT' && cm.amount === 200000 && desc.includes('base'))
          );
        };
        const legacyBaseMovs = this.cashMovements.filter(isLegacySuggestedBase);
        if (legacyBaseMovs.length > 0) {
          this.cashMovements = this.cashMovements.filter((cm: any) => !isLegacySuggestedBase(cm));
          await safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements));
        }

        // 1b. Auto-recuperación idempotente de conciliación auditada del 2026-11-19 si fue purgada por el filtro v1 anterior
        const hasConciliationAudit = this.auditLogs.some(
          (a) =>
            a.id === 'audit-conciliacion-2026-11-19' &&
            a.entityId === 'csm-inj-conciliacion-2026-11-19'
        );
        const hasConciliationReversal = this.auditLogs.some(
          (a) =>
            a.entityId === 'csm-inj-conciliacion-2026-11-19' &&
            (a.action === 'DELETE' || a.action === 'ANNUL')
        );
        const hasConciliationMov = this.cashMovements.some(
          (cm) => cm.id === 'csm-inj-conciliacion-2026-11-19'
        );
        if (hasConciliationAudit && !hasConciliationReversal && !hasConciliationMov) {
          this.cashMovements.push({
            id: 'csm-inj-conciliacion-2026-11-19',
            routeId: 'route-1',
            collectorId: 'usr-adm-1',
            type: 'INCOME',
            category: 'CAPITAL_INJECTION',
            amount: 210000,
            description: 'Conciliación de capital inicial en caja de ruta (confirmada 2026-11-19)',
            createdAt: '2026-11-12T00:00:00',
          });
          await safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements));
        }

        const hasDemoMovs = this.cashMovements.some((cm) => cm.id === 'cm-001' || cm.routeId === 'route-centro' || cm.routeId === 'route-sur');
        if (hasDemoMovs) {
          this.cashMovements = this.cashMovements.filter((cm) => cm.id !== 'cm-001' && cm.routeId !== 'route-centro' && cm.routeId !== 'route-sur');
          safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements));
        }

        // 2. Auto-migrar rutas asegurando valores numéricos sin fabricar rutas demo en instalaciones vacías
        if (!Array.isArray(this.routes)) {
          this.routes = [];
        }
        let routesMigrated = false;
        this.routes = this.routes.map((r, idx) => {
          if (r.targetAdministrative === undefined || r.targetAdministrative === null) {
            routesMigrated = true;
            return {
              ...r,
              targetAdministrative: 0,
              expectedCustomersCount: r.expectedCustomersCount ?? 0,
              initialCashBase: r.initialCashBase ?? 0,
            };
          }
          return r;
        });
        if (routesMigrated) {
          safeStorage.setItem(STORAGE_KEYS.ROUTES, JSON.stringify(this.routes));
        }

        // Purgar rutas y cobradores genéricos demo si se habían cargado
        const hasDemoRoutes = this.routes.some((r) => r.id === 'route-centro' || r.id === 'route-sur');
        if (hasDemoRoutes) {
          this.routes = this.routes.filter((r) => r.id !== 'route-centro' && r.id !== 'route-sur');
          if (this.routes.length === 0) {
            this.routes = [...INITIAL_ROUTES];
          }
          this.users = this.users.filter(
            (u) =>
              u.id !== 'usr-col-2' &&
              u.id !== 'usr-col-3' &&
              u.id !== 'usr-sup-1' &&
              u.id !== 'usr-adm-2' &&
              u.username !== 'ruta2' &&
              u.username !== 'ruta3' &&
              u.username !== 'supervisor'
          );
          safeStorage.setItem(STORAGE_KEYS.ROUTES, JSON.stringify(this.routes));
          safeStorage.setItem(STORAGE_KEYS.USERS, JSON.stringify(this.users));
        }

        // Purgar datos genéricos de oficina heredados
        if (this.officeConfig.taxId === '901.458.789-1') this.officeConfig.taxId = '';
        if (this.officeConfig.address === 'Calle 72 # 48-25, Oficina 302') this.officeConfig.address = '';
        if (this.officeConfig.supportPhone === '+57 300 123 4567') this.officeConfig.supportPhone = '';
        if (this.officeConfig.city === 'Barranquilla') this.officeConfig.city = '';

        // Siempre mantener oficina configurada
        this.officeConfig.isSetupCompleted = true;
        safeStorage.setItem(STORAGE_KEYS.OFFICE_CONFIG, JSON.stringify(this.officeConfig));
        safeStorage.setItem(STORAGE_KEYS.USERS, JSON.stringify(this.users));

        // Si la cartera aún contiene clientes o préstamos demo de prueba antiguos ('cust-1'), limpiarla para inicio real
        if (this.customers.some((c) => c.id === 'cust-1' || c.fullName?.includes('Ana María Gómez'))) {
          this.customers = [];
          this.loans = [];
          this.installments = [];
          this.payments = [];
          this.renewals = [];
          this.settlements = [];
          this.promises = [];
          this.cashMovements = [];
          this.nonPaymentVisits = [];
          await Promise.all([
            safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify([])),
            safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify([])),
            safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify([])),
            safeStorage.setItem(STORAGE_KEYS.PAYMENTS, JSON.stringify([])),
            safeStorage.setItem(STORAGE_KEYS.RENEWALS, JSON.stringify([])),
            safeStorage.setItem(STORAGE_KEYS.SETTLEMENTS, JSON.stringify([])),
            safeStorage.setItem(STORAGE_KEYS.PROMISES, JSON.stringify([])),
            safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify([])),
            safeStorage.setItem(STORAGE_KEYS.NON_PAYMENT_VISITS, JSON.stringify([])),
          ]);
        }

      this.alignScenarioDatesIfNeeded();
      const installmentsReconciled = this.reconcileInstallmentsWithCompletedPayments();
      const dedupedSettlements = this.deduplicateSettlements(this.settlements);
      const settlementsChanged = dedupedSettlements.length !== this.settlements.length;
      if (settlementsChanged) {
        this.settlements = dedupedSettlements;
      }
      const sessionReconciled = this.reconcileActiveSessionWithSettlements(undefined, false);
      if (installmentsReconciled) {
        await Promise.all([
          safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
          safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
        ]);
      }
      if (settlementsChanged) {
        await safeStorage.setItem(STORAGE_KEYS.SETTLEMENTS, JSON.stringify(this.settlements));
      }
      if (sessionReconciled && this.activeSession) {
        await Promise.all([
          safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession)),
          safeStorage.setItem('@prestamos_operating_date', this.activeSession.date),
        ]);
      }
      this.isInitialized = true;
      this.notify(false);
    } catch (error) {
      console.error('Error al inicializar LocalStore:', error);
      this.users = [];
      this.routes = [];
      this.customers = [];
      this.loans = [];
      this.installments = [];
      this.activeSession = null;
      this.promises = [];
      this.cashMovements = [];
      this.officeConfig = { ...DEFAULT_OFFICE_CONFIG };
      this.alignScenarioDatesIfNeeded();
      this.isInitialized = true;
      this.notify(false);
    }
  }

  /**
   * Alínea las fechas operativas del almacén a la fecha de hoy si estaban ancladas
   * a la fecha estática inicial (2026-09-19). Preserva intactos saldos, cuotas e importes.
   */
  public alignScenarioDatesIfNeeded(targetDateStr: string = getLocalTodayStr()): void {
    if (this.installments.length === 0) return;
    const refDateStr = '2026-09-19';
    if (targetDateStr === refDateStr) return;

    // Verificar si las cuotas tienen fechas ancladas a 2026-09-19
    const sampleInst = this.installments.find((i) => i.dueDate === refDateStr);
    if (!sampleInst) return; // Ya están alineadas a otra fecha de operación

    const refDate = new Date(refDateStr + 'T00:00:00');
    const targetDate = new Date(targetDateStr + 'T00:00:00');
    const diffTime = targetDate.getTime() - refDate.getTime();
    const diffDays = Math.round(diffTime / (1000 * 60 * 60 * 24));
    if (diffDays === 0) return;

    this.installments = this.installments.map((inst) => ({
      ...inst,
      dueDate: addDaysToDate(inst.dueDate, diffDays),
      lastPaymentDate: inst.lastPaymentDate ? addDaysToDate(inst.lastPaymentDate, diffDays) : undefined,
    }));

    this.loans = this.loans.map((loan) => ({
      ...loan,
      startDate: addDaysToDate(loan.startDate, diffDays),
      endDate: addDaysToDate(loan.endDate, diffDays),
      createdAt: addDaysToDate(loan.createdAt, diffDays),
      updatedAt: targetDateStr,
    }));

    this.promises = this.promises.map((p) => ({
      ...p,
      promisedDate: addDaysToDate(p.promisedDate, diffDays),
    }));

    if (this.activeSession) {
      this.activeSession = {
        ...this.activeSession,
        date: targetDateStr,
      };
    }

    safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments));
    safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans));
    safeStorage.setItem(STORAGE_KEYS.PROMISES, JSON.stringify(this.promises));
    if (this.activeSession) {
      safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession));
    }
  }

  /**
   * Renovación del Día de Cobro Posterior a la Liquidación del Día:
   * REGLA DE NEGOCIO: La renovación del día se efectúa ÚNICAMENTE después de liquidar la jornada.
   * - Las cuotas que vencían en la fecha liquidada o antes que no fueron pagadas pasan a estado de mora.
   * - Las cuotas programadas para la nueva fecha pasan a 'Cobrar hoy'.
   * - El total cobrado hoy arranca en $0 para la nueva jornada.
   * - Se abre una nueva sesión de recaudo para el día siguiente.
   */
  public async renewCollectionDayAfterSettlement(
    nextTodayStr?: string,
    context?: { routeId?: string; collectorId?: string }
  ): Promise<DailyRouteMetrics> {
    const currentSessionDate = this.activeSession?.date || getLocalTodayStr();
    const nextDate = nextTodayStr || addDaysToDate(currentSessionDate, 1);
    const targetRouteId =
      (context?.routeId && context.routeId !== 'ALL' ? context.routeId : '') ||
      this.activeSession?.routeId ||
      this.routes[0]?.id ||
      '';
    const targetRouteObj = this.routes.find((r) => r.id === targetRouteId);
    const targetCollectorId =
      context?.collectorId ||
      targetRouteObj?.collectorId ||
      this.activeSession?.collectorId ||
      this.users.find((u) => u.role === 'COBRADOR')?.id ||
      '';

    const routeMetrics = this.getDailyRouteMetrics(nextDate, targetRouteId || undefined);
    this.activeSession = {
      id: `session-${nextDate}-${targetRouteId || 'ruta'}`,
      date: nextDate,
      routeId: targetRouteId,
      collectorId: targetCollectorId,
      status: 'OPEN',
      startTime: '07:00:00',
      expectedCollection: routeMetrics.expectedDailyGoal,
      collectedAmount: 0,
      expectedCustomersCount: routeMetrics.expectedCustomersCount || this.customers.length,
      visitedCustomersCount: 0,
      notes: `Nueva jornada iniciada tras la liquidación exitosa del día ${currentSessionDate}.`,
    };

    const log: AuditLog = {
      id: `audit-renew-${Date.now()}`,
      userId: 'SISTEMA_LIQUIDACION',
      timestamp: new Date().toISOString(),
      entity: 'SESSION',
      entityId: this.activeSession.id,
      action: 'CREATE',
      reason: `Renovación del día de cobro para ${nextDate} realizada tras liquidar la jornada del día ${currentSessionDate}.`,
    };
    this.auditLogs.unshift(log);

    this.syncOperatingDateInConfig(targetRouteId, nextDate);

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession)),
      safeStorage.setItem(STORAGE_KEYS.OFFICE_CONFIG, JSON.stringify(this.officeConfig)),
      safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
      safeStorage.setItem('@prestamos_operating_date', nextDate),
    ]);

    this.notify();
    return routeMetrics;
  }

  // --- GETTERS ---
  public getUsers(): User[] { return this.users; }
  public getRoutes(): Route[] { return this.routes; }

  /**
   * Obtiene el nombre legible de una ruta para comprobantes, arqueos y vistas.
   * Si no tiene nombre comercial o tiene ID técnico, asigna secuencialmente 'Ruta 1', 'Ruta 2', etc.
   */
  public getRouteDisplayName(routeId?: string): string {
    if (!routeId) return 'Ruta 1';
    const idx = this.routes.findIndex((r) => r.id === routeId);
    if (idx !== -1) {
      const r = this.routes[idx];
      const name = (r.name || '').trim();
      if (name && !name.toLowerCase().startsWith('route-')) {
        return name;
      }
      return `Ruta ${idx + 1}`;
    }
    const matchNum = routeId.match(/\d+/);
    if (matchNum) {
      return `Ruta ${matchNum[0]}`;
    }
    if (routeId.toLowerCase() === 'route-norte') {
      return 'Ruta 1';
    }
    return routeId.replace(/^route-/, 'Ruta ');
  }

  /**
   * Obtiene el nombre comercial/humano del cobrador en vez de IDs crudos como 'usr-col-1'.
   */
  public getCollectorDisplayName(collectorId?: string): string {
    if (!collectorId) return 'Cobrador';
    const user = this.users.find((u) => u.id === collectorId);
    if (user && user.name && user.name.trim() !== '') {
      return user.name.trim();
    }
    if (user && user.username && user.username.trim() !== '') {
      return user.username.trim();
    }
    const route = this.routes.find((r) => r.collectorId === collectorId);
    if (route && route.collectorName && route.collectorName.trim() !== '') {
      return route.collectorName.trim();
    }
    if (collectorId === 'usr-col-1' || collectorId === 'col-1') {
      return 'Cobrador 1';
    }
    if (collectorId === 'usr-admin-1') {
      return 'Administrador';
    }
    return collectorId;
  }
  public getCustomers(): Customer[] { return this.customers; }
  public getLoans(): Loan[] { return this.loans; }
  public getInstallments(): Installment[] { return this.installments; }
  public getInstallmentsByLoanId(loanId: string): Installment[] {
    if (this.installmentsByLoanId.size === 0 && this.installments.length > 0) {
      this.rebuildIndexes();
    }
    return this.installmentsByLoanId.get(loanId) || [];
  }
  public getPaymentsByLoanId(loanId: string): Payment[] {
    if (this.paymentsByLoanId.size === 0 && this.payments.length > 0) {
      this.rebuildIndexes();
    }
    return this.paymentsByLoanId.get(loanId) || [];
  }
  public getActiveLoanByCustomerId(customerId: string): Loan | undefined {
    if (this.activeLoanByCustomerId.size === 0 && this.loans.length > 0) {
      this.rebuildIndexes();
    }
    return this.activeLoanByCustomerId.get(customerId);
  }
  /**
   * Deduplica liquidaciones cerradas por (routeId, date) conservando el cierre canónico
   * (prioriza ID remoto si coincide en fecha/ruta o el cierre sellado más antiguo).
   */
  private deduplicateSettlements(
    list: DailySettlement[],
    preferredIds?: Set<string>
  ): DailySettlement[] {
    const fallbackRouteId = this.routes[0]?.id || '';
    const settledByRouteDate = new Map<string, DailySettlement>();
    const nonSettledById = new Map<string, DailySettlement>();

    for (const s of list) {
      if (!s || !s.id) continue;
      if (s.status !== 'SETTLED') {
        nonSettledById.set(s.id, s);
        continue;
      }
      const normalizedRoute = (s.routeId || fallbackRouteId || '').trim();
      const normalizedDate = (s.date || '').trim();
      if (!normalizedDate) {
        nonSettledById.set(s.id, s);
        continue;
      }
      const key = `${normalizedRoute}::${normalizedDate}`;
      const existing = settledByRouteDate.get(key);
      if (!existing) {
        settledByRouteDate.set(key, s);
        continue;
      }
      const curPreferred = Boolean(preferredIds?.has(s.id));
      const extPreferred = Boolean(preferredIds?.has(existing.id));
      if (curPreferred && !extPreferred) {
        settledByRouteDate.set(key, s);
      } else if (curPreferred === extPreferred) {
        const curTs = (s.settledAt || '').trim();
        const extTs = (existing.settledAt || '').trim();
        if (curTs && (!extTs || curTs < extTs || (curTs === extTs && s.id < existing.id))) {
          settledByRouteDate.set(key, s);
        }
      }
    }

    return [
      ...Array.from(settledByRouteDate.values()),
      ...Array.from(nonSettledById.values()),
    ].sort((a, b) => (b.settledAt || '').localeCompare(a.settledAt || '') || b.id.localeCompare(a.id));
  }

  /**
   * Retorna la liquidación SETTLED registrada para la ruta y fecha indicadas (fuente única de verdad).
   */
  public getSettlementForRouteDate(
    routeId: string | undefined,
    dateStr: string
  ): DailySettlement | undefined {
    const cleanDate = (dateStr || '').trim();
    if (!cleanDate) return undefined;
    const cleanRoute = routeId && routeId !== 'ALL' ? routeId.trim() : '';
    const fallbackRouteId = this.routes[0]?.id || '';

    if (cleanRoute) {
      return this.settlements.find(
        (s) =>
          s.status === 'SETTLED' &&
          s.date === cleanDate &&
          ((s.routeId || fallbackRouteId || '').trim() === cleanRoute)
      );
    }

    if (this.routes.length <= 1) {
      return this.settlements.find(
        (s) =>
          s.status === 'SETTLED' &&
          s.date === cleanDate &&
          (!fallbackRouteId || !s.routeId || s.routeId === fallbackRouteId)
      );
    }

    return undefined;
  }

  public hasSettledRouteDate(routeId: string | undefined, dateStr: string): boolean {
    const cleanDate = (dateStr || '').trim();
    if (!cleanDate) return false;
    if (routeId && routeId !== 'ALL') {
      return Boolean(this.getSettlementForRouteDate(routeId, cleanDate));
    }
    if (this.routes.length <= 1) {
      return Boolean(this.getSettlementForRouteDate(this.routes[0]?.id, cleanDate));
    }
    return this.routes.every((r) => Boolean(this.getSettlementForRouteDate(r.id, cleanDate)));
  }

  /**
   * Sincroniza la jornada operativa activa en `officeConfig` para compartirla con Escritorio vía `offices.settings`.
   */
  private syncOperatingDateInConfig(
    routeId: string | undefined,
    dateIso: string | undefined,
    updatedAt?: string
  ): boolean {
    const cleanRoute = (routeId || '').trim();
    const cleanDate = (dateIso || '').trim();
    if (!cleanRoute || cleanRoute === 'ALL' || !/^\d{4}-\d{2}-\d{2}$/.test(cleanDate)) {
      return false;
    }
    const curMap = this.officeConfig.activeOperatingDateByRoute || {};
    const curMeta = this.officeConfig.activeOperatingDateMeta || {};
    if (curMap[cleanRoute] === cleanDate && curMeta[cleanRoute]?.date === cleanDate) {
      return false;
    }
    const ts = updatedAt || new Date().toISOString();
    this.officeConfig = {
      ...this.officeConfig,
      activeOperatingDateByRoute: { ...curMap, [cleanRoute]: cleanDate },
      activeOperatingDateMeta: { ...curMeta, [cleanRoute]: { date: cleanDate, updatedAt: ts } },
    };
    return true;
  }

  private matchesRouteFilter(recordRouteId: string | undefined, targetRouteId: string): boolean {
    const cleanRec = (recordRouteId || '').trim();
    if (cleanRec) return cleanRec === targetRouteId;
    const fallbackRouteId = this.routes[0]?.id || '';
    return Boolean(fallbackRouteId && fallbackRouteId === targetRouteId);
  }

  /**
   * Resuelve de forma pura (sin mutar `activeSession` ni `officeConfig`) la jornada operativa
   * activa de una ruta específica, respetando su fecha sincronizada, liquidaciones cerradas y
   * auto-alineación de jornadas pasadas vacías (Spec 026).
   */
  public getOperatingDateForRoute(
    routeId: string,
    calendarTodayStr: string = getLocalTodayStr()
  ): string {
    const cleanRoute = (routeId || '').trim();
    if (!cleanRoute || cleanRoute === 'ALL') {
      return this.activeSession?.date || calendarTodayStr;
    }
    const excludeSundays = this.officeConfig.excludeSundays ?? true;
    const syncedRaw = String(this.officeConfig.activeOperatingDateByRoute?.[cleanRoute] || '').trim();
    const validSyncedDate = /^\d{4}-\d{2}-\d{2}$/.test(syncedRaw) ? syncedRaw : '';

    let candidateDate = validSyncedDate;
    if (!candidateDate && this.activeSession?.routeId === cleanRoute && this.activeSession?.date) {
      candidateDate = this.activeSession.date;
    }
    if (!candidateDate) {
      // Buscar última fecha con pagos aplicados posteriores a la última liquidación cerrada de esta ruta
      const settledDates = new Set(
        this.settlements
          .filter((s) => s.status === 'SETTLED' && this.matchesRouteFilter(s.routeId, cleanRoute))
          .map((s) => s.date)
      );
      let lastSettled = '';
      settledDates.forEach((d) => {
        if (d > lastSettled) lastSettled = d;
      });
      const routeLoanIds = new Set(
        this.loans.filter((l) => this.matchesRouteFilter(l.routeId, cleanRoute)).map((l) => l.id)
      );
      let latestOpenPaymentDate = '';
      for (const p of this.payments) {
        if (p.status !== 'COMPLETED' || !routeLoanIds.has(p.loanId)) continue;
        const d = (p.createdAt || '').slice(0, 10);
        if (!/^\d{4}-\d{2}-\d{2}$/.test(d)) continue;
        if (lastSettled && d <= lastSettled) continue;
        if (settledDates.has(d)) continue;
        if (d > latestOpenPaymentDate) latestOpenPaymentDate = d;
      }
      candidateDate = latestOpenPaymentDate || calendarTodayStr;
    }

    let guard = 0;
    while (guard < 31 && this.hasSettledRouteDate(cleanRoute, candidateDate)) {
      candidateDate = addDaysToDate(candidateDate, 1);
      if (excludeSundays && this.isSundayIso(candidateDate) && candidateDate !== calendarTodayStr) {
        candidateDate = addDaysToDate(candidateDate, 1);
      }
      guard += 1;
    }

    let pastGuard = 0;
    while (
      pastGuard < 60 &&
      candidateDate < calendarTodayStr &&
      !this.hasUnsettledActivityOnDate(candidateDate, cleanRoute)
    ) {
      const next = addDaysToDate(candidateDate, 1);
      if (next >= calendarTodayStr) {
        candidateDate = calendarTodayStr;
        let postTodayGuard = 0;
        while (postTodayGuard < 31 && this.hasSettledRouteDate(cleanRoute, candidateDate)) {
          candidateDate = addDaysToDate(candidateDate, 1);
          if (excludeSundays && this.isSundayIso(candidateDate)) {
            candidateDate = addDaysToDate(candidateDate, 1);
          }
          postTodayGuard += 1;
        }
        break;
      }
      candidateDate = next;
      let innerGuard = 0;
      while (innerGuard < 31 && this.hasSettledRouteDate(cleanRoute, candidateDate)) {
        candidateDate = addDaysToDate(candidateDate, 1);
        innerGuard += 1;
      }
      pastGuard += 1;
    }

    return candidateDate;
  }

  /**
   * Spec 026: Determina si una fecha específica tiene actividad operativa sin liquidar
   * (pagos completados, préstamos nuevos no migrados o movimientos de caja de la ruta).
   */
  public hasUnsettledActivityOnDate(dateStr: string, routeId?: string): boolean {
    const cleanDate = (dateStr || '').trim();
    if (!cleanDate || !/^\d{4}-\d{2}-\d{2}$/.test(cleanDate)) return false;
    const filterByRoute = Boolean(routeId && routeId !== 'ALL');
    const loanRouteById = new Map<string, string>();
    const cancelledLoanIds = new Set<string>();
    for (const l of this.loans) {
      loanRouteById.set(l.id, l.routeId || '');
      if (l.status === 'CANCELLED') cancelledLoanIds.add(l.id);
    }

    const hasPayment = this.payments.some(
      (p) =>
        p.status === 'COMPLETED' &&
        (p.createdAt || '').startsWith(cleanDate) &&
        (!filterByRoute || loanRouteById.get(p.loanId) === routeId)
    );
    if (hasPayment) return true;

    const hasActiveLoanCreated = this.loans.some(
      (l) =>
        l.status !== 'CANCELLED' &&
        !this.isMigratedCardLoan(l) &&
        l.startDate === cleanDate &&
        (!filterByRoute || l.routeId === routeId)
    );
    if (hasActiveLoanCreated) return true;

    const activeCategories = new Set([
      'COLLECTION',
      'EXPENSE',
      'RECAUDO_OFICINA',
      'CAPITAL_INJECTION',
      'RETIRO_PAPELERIA',
      'RENEWAL_DISBURSEMENT',
      'LOAN_DISBURSEMENT',
    ]);
    return this.cashMovements.some((cm) => {
      if (!(cm.createdAt || '').startsWith(cleanDate)) return false;
      if (filterByRoute && cm.routeId !== routeId) return false;
      if (!activeCategories.has(cm.category)) return false;
      if (cm.category === 'LOAN_DISBURSEMENT' && cm.referenceId && cancelledLoanIds.has(cm.referenceId)) {
        return false;
      }
      return true;
    });
  }

  private isSundayIso(dateStr: string): boolean {
    if (!/^\d{4}-\d{2}-\d{2}$/.test(dateStr)) return false;
    return new Date(dateStr + 'T00:00:00').getDay() === 0;
  }

  /**
   * Spec 026: Calcula la siguiente jornada operativa tras cerrar una liquidación:
   * - Salta domingos si `excludeSundays` está activo (evita abrir jornadas fantasma en domingo).
   * - Salta fechas ya liquidadas.
   * - Si la fecha resultante sigue en el pasado (< hoy real) y no tiene actividad pendiente,
   *   avanza automáticamente hasta la primera fecha pasada con actividad o hasta hoy real.
   */
  public computeNextOperatingDateAfterSettlement(
    settledDateStr: string,
    routeId?: string,
    calendarTodayStr: string = getLocalTodayStr()
  ): string {
    const excludeSundays = this.officeConfig.excludeSundays ?? true;
    const advanceOpenBusiness = (startIso: string): string => {
      let cur = startIso;
      let guard = 0;
      while (
        guard < 31 &&
        (this.hasSettledRouteDate(routeId, cur) || (excludeSundays && this.isSundayIso(cur)))
      ) {
        cur = addDaysToDate(cur, 1);
        guard += 1;
      }
      return cur;
    };

    let candidate = advanceOpenBusiness(addDaysToDate(settledDateStr, 1));
    let catchupGuard = 0;
    while (
      catchupGuard < 60 &&
      candidate < calendarTodayStr &&
      !this.hasUnsettledActivityOnDate(candidate, routeId)
    ) {
      const next = addDaysToDate(candidate, 1);
      if (next >= calendarTodayStr) {
        candidate = this.hasSettledRouteDate(routeId, calendarTodayStr)
          ? advanceOpenBusiness(addDaysToDate(calendarTodayStr, 1))
          : calendarTodayStr;
        break;
      }
      candidate = advanceOpenBusiness(next);
      catchupGuard += 1;
    }
    return candidate;
  }

  /**
   * Alinea `activeSession` con `daily_settlements`:
   * - Si la ruta activa ya cerró la fecha actual, avanza a la siguiente jornada hábil sin retroceder.
   * - Spec 026: Si la jornada abierta quedó en el pasado (< hoy real) SIN movimientos pendientes
   *   (ej. domingos, festivos o días sin operar), auto-alinea al día calendario real para evitar
   *   desfases de fechas y falsas etiquetas de "adelantada".
   */
  private reconcileActiveSessionWithSettlements(
    preferredRouteId?: string,
    persist: boolean = true
  ): boolean {
    const cleanPref =
      preferredRouteId && preferredRouteId !== 'ALL' ? preferredRouteId.trim() : '';
    const validRouteIds = new Set(this.routes.map((r) => r.id));
    const singleRouteId = this.routes.length === 1 ? this.routes[0].id : '';
    const existingSessionRoute =
      this.activeSession?.routeId &&
      (validRouteIds.size === 0 || validRouteIds.has(this.activeSession.routeId))
        ? this.activeSession.routeId
        : '';
    const targetRouteId = cleanPref || singleRouteId || existingSessionRoute || this.routes[0]?.id || '';
    const calendarToday = getLocalTodayStr();
    const excludeSundays = this.officeConfig.excludeSundays ?? true;

    const prevDate = this.activeSession?.date || '';
    const prevRoute = this.activeSession?.routeId || '';
    const syncedRouteDate =
      targetRouteId && this.officeConfig.activeOperatingDateByRoute?.[targetRouteId]
        ? String(this.officeConfig.activeOperatingDateByRoute[targetRouteId]).trim()
        : '';
    const validSyncedDate = /^\d{4}-\d{2}-\d{2}$/.test(syncedRouteDate) ? syncedRouteDate : '';
    const isSwitchingToAnotherRoute = Boolean(cleanPref && prevRoute && prevRoute !== cleanPref);
    // Al cambiar explícitamente a otra ruta, NUNCA heredar la fecha de la ruta anterior:
    // respetar la jornada propia de la ruta destino (`validSyncedDate` o su jornada abierta).
    let candidateDate = isSwitchingToAnotherRoute
      ? validSyncedDate || this.getOperatingDateForRoute(cleanPref, calendarToday)
      : prevDate || validSyncedDate || calendarToday;

    // En oficinas multi-ruta: solo cuando la ruta destino NO tiene fecha propia guardada y heredaría
    // una fecha futura sin actividad, re-anclar a la fecha calendario de hoy.
    if (
      cleanPref &&
      prevRoute &&
      prevRoute !== cleanPref &&
      !validSyncedDate &&
      candidateDate > calendarToday &&
      !this.hasSettledRouteDate(cleanPref, calendarToday)
    ) {
      const futureMetrics = this.getDailyRouteMetrics(candidateDate, cleanPref);
      const hasFutureActivity =
        futureMetrics.collectedToday > 0 ||
        futureMetrics.disbursedToday > 0 ||
        futureMetrics.expensesToday > 0;
      if (!hasFutureActivity) {
        candidateDate = calendarToday;
      }
    }

    const scopeRouteForCheck =
      cleanPref || (this.routes.length <= 1 ? targetRouteId : existingSessionRoute || undefined);
    let guard = 0;
    while (guard < 31 && this.hasSettledRouteDate(scopeRouteForCheck, candidateDate)) {
      candidateDate = addDaysToDate(candidateDate, 1);
      if (excludeSundays && this.isSundayIso(candidateDate) && candidateDate !== calendarToday) {
        candidateDate = addDaysToDate(candidateDate, 1);
      }
      guard += 1;
    }

    // Spec 026: Auto-alineación de jornadas pasadas vacías (< hoy real).
    // Si la jornada en el pasado tiene cobros/movimientos sin liquidar, SE CONSERVA abierta para no perder caja.
    // Si está completamente vacía ($0 movimientos), avanza automáticamente hacia la primera fecha con actividad o hoy real.
    let pastGuard = 0;
    while (
      pastGuard < 60 &&
      candidateDate < calendarToday &&
      !this.hasUnsettledActivityOnDate(candidateDate, scopeRouteForCheck)
    ) {
      const next = addDaysToDate(candidateDate, 1);
      if (next >= calendarToday) {
        candidateDate = calendarToday;
        let postTodayGuard = 0;
        while (postTodayGuard < 31 && this.hasSettledRouteDate(scopeRouteForCheck, candidateDate)) {
          candidateDate = addDaysToDate(candidateDate, 1);
          if (excludeSundays && this.isSundayIso(candidateDate)) {
            candidateDate = addDaysToDate(candidateDate, 1);
          }
          postTodayGuard += 1;
        }
        break;
      }
      candidateDate = next;
      let innerGuard = 0;
      while (innerGuard < 31 && this.hasSettledRouteDate(scopeRouteForCheck, candidateDate)) {
        candidateDate = addDaysToDate(candidateDate, 1);
        innerGuard += 1;
      }
      pastGuard += 1;
    }

    const needsCreate = !this.activeSession;
    const dateChanged = candidateDate !== prevDate;
    const routeChanged = Boolean(cleanPref && cleanPref !== prevRoute);

    if (!needsCreate && !dateChanged && !routeChanged) {
      const configUpdated = this.syncOperatingDateInConfig(targetRouteId, candidateDate);
      if (configUpdated && persist && this.isInitialized) {
        safeStorage.setItem(STORAGE_KEYS.OFFICE_CONFIG, JSON.stringify(this.officeConfig));
      }
      return configUpdated;
    }

    const routeObj = this.routes.find((r) => r.id === targetRouteId);
    const collectorId =
      routeObj?.collectorId ||
      this.activeSession?.collectorId ||
      this.users.find((u) => u.role === 'COBRADOR')?.id ||
      '';

    this.activeSession = {
      id:
        candidateDate > calendarToday || dateChanged
          ? `session-${candidateDate}-${targetRouteId || 'ruta'}`
          : this.activeSession?.id || `ses-${candidateDate}`,
      routeId: targetRouteId,
      date: candidateDate,
      collectorId,
      status: 'OPEN',
      startTime: this.activeSession?.startTime || '07:30:00',
      expectedCollection: dateChanged ? 0 : this.activeSession?.expectedCollection || 0,
      collectedAmount: dateChanged ? 0 : this.activeSession?.collectedAmount || 0,
      expectedCustomersCount: dateChanged ? 0 : this.activeSession?.expectedCustomersCount || 0,
      visitedCustomersCount: dateChanged ? 0 : this.activeSession?.visitedCustomersCount || 0,
      notes: dateChanged
        ? `Jornada activa reconciliada tras cierre previo (${candidateDate}).`
        : this.activeSession?.notes || 'Sesión operativa',
    };

    this.syncOperatingDateInConfig(targetRouteId, candidateDate);

    if (persist && this.isInitialized) {
      safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession));
      safeStorage.setItem(STORAGE_KEYS.OFFICE_CONFIG, JSON.stringify(this.officeConfig));
      safeStorage.setItem('@prestamos_operating_date', candidateDate);
    }
    return true;
  }

  /**
   * Reconcilia la jornada activa cuando el usuario inicia sesión o cambia de ruta en la UI.
   */
  public async reconcileSessionForActiveRoute(routeId?: string): Promise<void> {
    const changed = this.reconcileActiveSessionWithSettlements(routeId, false);
    if (!changed || !this.activeSession) return;
    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession)),
      safeStorage.setItem(STORAGE_KEYS.OFFICE_CONFIG, JSON.stringify(this.officeConfig)),
      safeStorage.setItem('@prestamos_operating_date', this.activeSession.date),
    ]);
    this.notify(false);
  }

  /** Solo para pruebas automatizadas de ciclo de arranque / hidratación en frío. */
  public resetForColdStartTest(): void {
    this.isInitialized = false;
    this.activeSession = null;
    this.settlements = [];
    this.metricsCache.clear();
  }

  public getActiveSession(): CollectionSession {
    if (!this.activeSession) {
      const today = getLocalTodayStr();
      this.activeSession = {
        id: `ses-${today}`,
        routeId: this.routes[0]?.id || '',
        date: today,
        collectorId: this.routes[0]?.collectorId || this.users.find((u) => u.role === 'COBRADOR')?.id || '',
        status: 'OPEN',
        startTime: '07:30:00',
        expectedCollection: 0,
        collectedAmount: 0,
        expectedCustomersCount: 0,
        visitedCustomersCount: 0,
        notes: 'Sesión operativa',
      };
      // CRÍTICO: Jamás sobrescribir STORAGE_KEYS.SESSION en disco antes de que initialize()
      // termine de leer el almacenamiento; de lo contrario, el primer render destruye la jornada renovada.
      if (this.isInitialized) {
        this.reconcileActiveSessionWithSettlements(undefined, false);
        safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession));
      }
    }
    return this.activeSession;
  }
  public getPayments(): Payment[] { return this.payments; }
  public getRenewals(): Renewal[] { return this.renewals; }
  public getSettlements(): DailySettlement[] { return this.settlements; }
  public getPromises(): PaymentPromise[] { return this.promises; }
  public getCashMovements(): CashMovement[] { return this.cashMovements; }
  public getAuditLogs(): AuditLog[] { return this.auditLogs; }
  public getOfficeConfig(): OfficeCompanyConfig { return { ...this.officeConfig }; }
  public getPendingDeletedCustomerIds(): string[] { return [...this.pendingDeletedCustomerIds]; }
  public getPendingPrunedLoanIds(): string[] { return [...this.pendingPrunedLoanIds]; }

  public async markDeletedCustomerSynced(customerId: string): Promise<void> {
    const cleanId = (customerId || '').trim();
    if (!cleanId) return;
    const next = this.pendingDeletedCustomerIds.filter((id) => id !== cleanId);
    if (next.length === this.pendingDeletedCustomerIds.length) return;
    this.pendingDeletedCustomerIds = next;
    await safeStorage.setItem(
      STORAGE_KEYS.DELETED_CUSTOMERS,
      JSON.stringify(this.pendingDeletedCustomerIds)
    );
    this.notify(false);
  }

  public async markPrunedLoanSynced(loanId: string): Promise<void> {
    const cleanId = (loanId || '').trim();
    if (!cleanId) return;
    const next = this.pendingPrunedLoanIds.filter((id) => id !== cleanId);
    if (next.length === this.pendingPrunedLoanIds.length) return;
    this.pendingPrunedLoanIds = next;
    await safeStorage.setItem(
      STORAGE_KEYS.PRUNED_LOANS,
      JSON.stringify(this.pendingPrunedLoanIds)
    );
    this.notify(false);
  }

  private static readonly SYNC_METADATA_CONFIG_KEYS = new Set<string>([
    'lastSyncedAt',
    'cloudSessionToken',
    'licenseStatus',
    'licensePlan',
    'licenseExpiresAt',
    'settingsLocalDirty',
    'settingsUpdatedAt',
  ]);

  private static readonly POLICY_AND_COMPANY_CONFIG_KEYS = new Set<string>([
    'companyName',
    'taxId',
    'city',
    'address',
    'supportPhone',
    'receiptFooterMessage',
    'paperworkFeeEnabled',
    'paperworkRate',
    'defaultInterestRate',
    'defaultInstallmentsCount',
    'defaultFrequency',
    'excludeSundays',
    'graceDays',
    'allowRouteNewLoans',
    'allowCollectorExpenses',
    'allowRouteReorder',
    'allowPartialPayments',
    'maxNewLoanLimit',
    'routeInitialCashBase',
    'recoveryPin',
  ]);

  public isSettingsLocalDirty(): boolean {
    return Boolean(this.officeConfig.settingsLocalDirty);
  }

  public async clearSettingsLocalDirty(syncedAt?: string): Promise<void> {
    if (!this.officeConfig.settingsLocalDirty && (!syncedAt || this.officeConfig.settingsUpdatedAt === syncedAt)) {
      return;
    }
    this.officeConfig = {
      ...this.officeConfig,
      settingsLocalDirty: false,
      ...(syncedAt ? { settingsUpdatedAt: syncedAt } : {}),
    };
    await safeStorage.setItem(STORAGE_KEYS.OFFICE_CONFIG, JSON.stringify(this.officeConfig));
    this.notify(false);
  }

  public async updateOfficeConfig(
    config: Partial<OfficeCompanyConfig>,
    options?: { markPoliciesDirty?: boolean }
  ): Promise<OfficeCompanyConfig> {
    const keys = Object.keys(config);
    const hasPolicyOrCompanyChange =
      options?.markPoliciesDirty !== false &&
      keys.some((k) => LocalStore.POLICY_AND_COMPANY_CONFIG_KEYS.has(k));

    const nextConfig: OfficeCompanyConfig = {
      ...this.officeConfig,
      ...config,
      ...(hasPolicyOrCompanyChange
        ? {
            settingsLocalDirty: true,
            settingsUpdatedAt: config.settingsUpdatedAt || new Date().toISOString(),
          }
        : {}),
    };
    this.officeConfig = nextConfig;
    await safeStorage.setItem(STORAGE_KEYS.OFFICE_CONFIG, JSON.stringify(this.officeConfig));
    const isSyncMetadataOnly =
      keys.length > 0 &&
      keys.every((k) => LocalStore.SYNC_METADATA_CONFIG_KEYS.has(k));
    this.notify(!isSyncMetadataOnly);
    return { ...this.officeConfig };
  }

  public isDeviceLinked(): boolean {
    return Boolean(this.officeConfig.officeId?.trim() && this.officeConfig.isSetupCompleted);
  }

  public hasLegacyUnlinkedData(): boolean {
    if (this.officeConfig.officeId?.trim()) return false;
    return (
      this.customers.length > 0 ||
      this.loans.length > 0 ||
      this.payments.length > 0 ||
      Boolean(this.officeConfig.companyName?.trim())
    );
  }

  public exportFullBackupJson(): string {
    return JSON.stringify(
      {
        exportedAt: new Date().toISOString(),
        officeConfig: this.officeConfig,
        users: this.users,
        routes: this.routes,
        customers: this.customers,
        loans: this.loans,
        installments: this.installments,
        payments: this.payments,
        renewals: this.renewals,
        settlements: this.settlements,
        promises: this.promises,
        cashMovements: this.cashMovements,
      },
      null,
      2
    );
  }

  public async applyLinkedOfficeBundle(params: {
    officeId: string;
    activationCode: string;
    companyName: string;
    licenseStatus: 'ACTIVE' | 'SUSPENDED' | 'EXPIRED';
    licensePlan?: 'LIFETIME' | 'MONTHLY' | 'ANNUAL';
    licenseExpiresAt?: string | null;
    cloudSessionToken?: string;
    settings?: Partial<OfficeCompanyConfig>;
    users: User[];
    routes: Route[];
    portfolio?: {
      customers: Customer[];
      loans: Loan[];
      installments: Installment[];
      payments: Payment[];
      renewals?: Renewal[];
      settlements?: DailySettlement[];
      cashMovements: CashMovement[];
    };
    preserveLocalPortfolio?: boolean;
  }): Promise<void> {
    const isSwitchingOffice =
      Boolean(this.officeConfig.officeId && this.officeConfig.officeId !== params.officeId) ||
      !params.preserveLocalPortfolio;

    this.officeConfig = {
      ...DEFAULT_OFFICE_CONFIG,
      ...(isSwitchingOffice ? {} : this.officeConfig),
      ...(params.settings || {}),
      officeId: params.officeId,
      activationCode: params.activationCode,
      companyName: params.companyName,
      licenseStatus: params.licenseStatus,
      licensePlan: params.licensePlan || 'LIFETIME',
      licenseExpiresAt: params.licenseExpiresAt ?? null,
      cloudSessionToken:
        params.cloudSessionToken || (isSwitchingOffice ? '' : this.officeConfig.cloudSessionToken || ''),
      isSetupCompleted: true,
    };

    if (params.users.length > 0 || isSwitchingOffice) {
      this.users = params.users;
    }
    if (params.routes.length > 0 || isSwitchingOffice) {
      this.routes = params.routes;
    }

    if (!params.preserveLocalPortfolio && params.portfolio) {
      this.customers = params.portfolio.customers;
      this.loans = params.portfolio.loans;
      this.installments = params.portfolio.installments;
      this.payments = params.portfolio.payments;
      this.renewals = params.portfolio.renewals || [];
      this.settlements = this.deduplicateSettlements(params.portfolio.settlements || []);
      this.cashMovements = params.portfolio.cashMovements;
      this.promises = [];
      this.nonPaymentVisits = [];
      this.activeSession = null;
      this.reconcileInstallmentsWithCompletedPayments();
      this.reconcileActiveSessionWithSettlements(undefined, false);
    }

    this.rebuildIndexes();
    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.OFFICE_CONFIG, JSON.stringify(this.officeConfig)),
      safeStorage.setItem(STORAGE_KEYS.USERS, JSON.stringify(this.users)),
      safeStorage.setItem(STORAGE_KEYS.ROUTES, JSON.stringify(this.routes)),
      safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify(this.customers)),
      safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
      safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
      safeStorage.setItem(STORAGE_KEYS.PAYMENTS, JSON.stringify(this.payments)),
      safeStorage.setItem(STORAGE_KEYS.RENEWALS, JSON.stringify(this.renewals)),
      safeStorage.setItem(STORAGE_KEYS.SETTLEMENTS, JSON.stringify(this.settlements)),
      safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements)),
      safeStorage.setItem(STORAGE_KEYS.PROMISES, JSON.stringify(this.promises)),
      safeStorage.setItem(STORAGE_KEYS.NON_PAYMENT_VISITS, JSON.stringify(this.nonPaymentVisits)),
      this.activeSession
        ? safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession))
        : safeStorage.removeItem(STORAGE_KEYS.SESSION),
      this.activeSession
        ? safeStorage.setItem('@prestamos_operating_date', this.activeSession.date)
        : safeStorage.removeItem('@prestamos_operating_date'),
    ]);
    this.notify(false);
  }

  public async mergeCloudPortfolio(remote: {
    office?: any;
    users: User[];
    routes: Route[];
    customers: Customer[];
    loans: Loan[];
    installments: Installment[];
    payments: Payment[];
    renewals: Renewal[];
    settlements: DailySettlement[];
    cashMovements: CashMovement[];
    deletedCustomerIds?: string[];
  }): Promise<void> {
    const mergeById = <T extends { id: string }>(localArr: T[], remoteArr: T[]): T[] => {
      const map = new Map<string, T>();
      for (const item of localArr) map.set(item.id, item);
      for (const item of remoteArr) map.set(item.id, item);
      return Array.from(map.values());
    };

    if (remote.office?.settings && typeof remote.office.settings === 'object') {
      const rSettings = remote.office.settings;
      const rMap: Record<string, number> =
        rSettings.dailyOpeningBaseByRouteDate &&
        typeof rSettings.dailyOpeningBaseByRouteDate === 'object'
          ? rSettings.dailyOpeningBaseByRouteDate
          : {};
      const rMeta: Record<string, { amount: number; updatedAt: string }> =
        rSettings.dailyOpeningBaseMeta && typeof rSettings.dailyOpeningBaseMeta === 'object'
          ? rSettings.dailyOpeningBaseMeta
          : {};
      const lMap = this.officeConfig.dailyOpeningBaseByRouteDate || {};
      const lMeta = this.officeConfig.dailyOpeningBaseMeta || {};

      const mergedMap: Record<string, number> = { ...lMap };
      const mergedMeta: Record<string, { amount: number; updatedAt: string }> = { ...lMeta };
      const keys = new Set([
        ...Object.keys(rMap),
        ...Object.keys(rMeta),
        ...Object.keys(lMap),
        ...Object.keys(lMeta),
      ]);
      for (const key of keys) {
        const re = rMeta[key];
        const le = lMeta[key];
        if (re && le) {
          if (re.updatedAt > le.updatedAt) {
            mergedMeta[key] = re;
            mergedMap[key] = Math.max(0, Number(re.amount) || 0);
          } else {
            mergedMeta[key] = le;
            mergedMap[key] = Math.max(0, Number(le.amount) || 0);
          }
        } else if (re) {
          mergedMeta[key] = re;
          mergedMap[key] = Math.max(0, Number(re.amount) || 0);
        } else if (!le && typeof rMap[key] === 'number' && typeof lMap[key] !== 'number') {
          mergedMap[key] = Math.max(0, Number(rMap[key]) || 0);
        }
      }

      // Fusión LWW de jornada operativa activa por ruta (Móvil <-> Escritorio - Spec 022)
      const rOpMap: Record<string, string> =
        rSettings.activeOperatingDateByRoute &&
        typeof rSettings.activeOperatingDateByRoute === 'object'
          ? rSettings.activeOperatingDateByRoute
          : {};
      const rOpMeta: Record<string, { date: string; updatedAt: string }> =
        rSettings.activeOperatingDateMeta &&
        typeof rSettings.activeOperatingDateMeta === 'object'
          ? rSettings.activeOperatingDateMeta
          : {};
      const lOpMap = this.officeConfig.activeOperatingDateByRoute || {};
      const lOpMeta = this.officeConfig.activeOperatingDateMeta || {};

      const mergedOpMap: Record<string, string> = { ...lOpMap };
      const mergedOpMeta: Record<string, { date: string; updatedAt: string }> = { ...lOpMeta };
      const opKeys = new Set([
        ...Object.keys(rOpMap),
        ...Object.keys(rOpMeta),
        ...Object.keys(lOpMap),
        ...Object.keys(lOpMeta),
      ]);
      for (const rk of opKeys) {
        const re = rOpMeta[rk];
        const le = lOpMeta[rk];
        const validIso = (v?: string) => typeof v === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(v.trim());
        if (re && le && validIso(re.date) && validIso(le.date)) {
          if ((re.updatedAt || '') > (le.updatedAt || '')) {
            mergedOpMeta[rk] = { date: re.date.trim(), updatedAt: re.updatedAt || '' };
            mergedOpMap[rk] = re.date.trim();
          } else {
            mergedOpMeta[rk] = { date: le.date.trim(), updatedAt: le.updatedAt || '' };
            mergedOpMap[rk] = le.date.trim();
          }
        } else if (re && validIso(re.date)) {
          mergedOpMeta[rk] = { date: re.date.trim(), updatedAt: re.updatedAt || '' };
          mergedOpMap[rk] = re.date.trim();
        } else if (!le && validIso(rOpMap[rk]) && !validIso(lOpMap[rk])) {
          mergedOpMap[rk] = rOpMap[rk].trim();
        }
      }

      const remoteSettingsUpdatedAt =
        (typeof rSettings.settingsUpdatedAt === 'string' && rSettings.settingsUpdatedAt.trim()) ||
        (typeof remote.office?.updated_at === 'string' && remote.office.updated_at.trim()) ||
        '';
      const localSettingsUpdatedAt = (this.officeConfig.settingsUpdatedAt || '').trim();
      const shouldApplyRemotePolicies =
        !this.officeConfig.settingsLocalDirty ||
        (Boolean(remoteSettingsUpdatedAt) &&
          (!localSettingsUpdatedAt || remoteSettingsUpdatedAt >= localSettingsUpdatedAt));

      const validFrequencies = new Set<LoanFrequency>([
        'DAILY',
        'WEEKLY',
        'BIWEEKLY',
        'MONTHLY',
        'FIXED_DATE',
      ]);
      const remoteFreqCandidate =
        typeof rSettings.defaultFrequency === 'string'
          ? (rSettings.defaultFrequency.trim().toUpperCase() as LoanFrequency)
          : undefined;
      const remoteFreq =
        remoteFreqCandidate && validFrequencies.has(remoteFreqCandidate)
          ? remoteFreqCandidate
          : undefined;

      const remotePolicyPatch: Partial<OfficeCompanyConfig> = shouldApplyRemotePolicies
        ? {
            ...(typeof remote.office?.company_name === 'string' && remote.office.company_name.trim()
              ? { companyName: remote.office.company_name.trim() }
              : {}),
            ...(typeof remote.office?.tax_id === 'string' && remote.office.tax_id.trim()
              ? { taxId: remote.office.tax_id.trim() }
              : {}),
            ...(typeof remote.office?.city === 'string' && remote.office.city.trim()
              ? { city: remote.office.city.trim() }
              : {}),
            ...(typeof remote.office?.address === 'string' && remote.office.address.trim()
              ? { address: remote.office.address.trim() }
              : {}),
            ...(typeof remote.office?.support_phone === 'string' && remote.office.support_phone.trim()
              ? { supportPhone: remote.office.support_phone.trim() }
              : {}),
            ...(typeof rSettings.receiptFooterMessage === 'string'
              ? { receiptFooterMessage: rSettings.receiptFooterMessage }
              : {}),
            ...(typeof rSettings.paperworkFeeEnabled === 'boolean'
              ? { paperworkFeeEnabled: rSettings.paperworkFeeEnabled }
              : {}),
            ...(typeof rSettings.paperworkRate === 'number' && Number.isFinite(rSettings.paperworkRate)
              ? { paperworkRate: Math.max(0, rSettings.paperworkRate) }
              : {}),
            ...(typeof rSettings.defaultInterestRate === 'number' &&
            Number.isFinite(rSettings.defaultInterestRate) &&
            rSettings.defaultInterestRate > 0
              ? { defaultInterestRate: rSettings.defaultInterestRate }
              : {}),
            ...(typeof rSettings.defaultInstallmentsCount === 'number' &&
            Number.isFinite(rSettings.defaultInstallmentsCount) &&
            rSettings.defaultInstallmentsCount > 0
              ? { defaultInstallmentsCount: Math.round(rSettings.defaultInstallmentsCount) }
              : {}),
            ...(remoteFreq ? { defaultFrequency: remoteFreq } : {}),
            ...(typeof rSettings.excludeSundays === 'boolean'
              ? { excludeSundays: rSettings.excludeSundays }
              : {}),
            ...(typeof rSettings.graceDays === 'number' && Number.isFinite(rSettings.graceDays)
              ? { graceDays: Math.max(0, Math.round(rSettings.graceDays)) }
              : {}),
            ...(typeof rSettings.allowRouteNewLoans === 'boolean'
              ? { allowRouteNewLoans: rSettings.allowRouteNewLoans }
              : {}),
            ...(typeof rSettings.allowCollectorExpenses === 'boolean'
              ? { allowCollectorExpenses: rSettings.allowCollectorExpenses }
              : {}),
            ...(typeof rSettings.allowRouteReorder === 'boolean'
              ? { allowRouteReorder: rSettings.allowRouteReorder }
              : {}),
            ...(typeof rSettings.allowPartialPayments === 'boolean'
              ? { allowPartialPayments: rSettings.allowPartialPayments }
              : {}),
            ...(typeof rSettings.maxNewLoanLimit === 'number' && Number.isFinite(rSettings.maxNewLoanLimit)
              ? { maxNewLoanLimit: Math.max(0, Math.round(rSettings.maxNewLoanLimit)) }
              : {}),
            ...(typeof rSettings.routeInitialCashBase === 'number' &&
            Number.isFinite(rSettings.routeInitialCashBase)
              ? { routeInitialCashBase: Math.max(0, Math.round(rSettings.routeInitialCashBase)) }
              : {}),
            ...(remoteSettingsUpdatedAt ? { settingsUpdatedAt: remoteSettingsUpdatedAt } : {}),
            settingsLocalDirty: false,
          }
        : {};

      this.officeConfig = {
        ...this.officeConfig,
        ...remotePolicyPatch,
        dailyOpeningBaseByRouteDate: mergedMap,
        dailyOpeningBaseMeta: mergedMeta,
        activeOperatingDateByRoute: mergedOpMap,
        activeOperatingDateMeta: mergedOpMeta,
      };

      // Sincronización bidireccional de Promesas de Pago (offices.settings.desktopPromises)
      if (Array.isArray(rSettings.desktopPromises) && rSettings.desktopPromises.length > 0) {
        const isTerminalPromise = (st?: string) =>
          st === 'CUMPLIDA' || st === 'CANCELADA' || st === 'INCUMPLIDA';
        const promiseMap = new Map<string, PaymentPromise>();
        for (const lp of this.promises) promiseMap.set(lp.id, lp);
        for (const raw of rSettings.desktopPromises) {
          if (!raw || typeof raw !== 'object') continue;
          const id = String(raw.id || '').trim();
          const customerId = String(raw.customerId || '').trim();
          const promisedDate = String(raw.promisedDate || '').trim();
          if (!id || !customerId || !promisedDate) continue;
          const loanId = String(raw.loanId || '').trim();
          const matchedLoan =
            remote.loans.find((l) => l.id === loanId) ||
            this.loans.find((l) => l.id === loanId);
          const statusRaw = String(raw.status || 'PENDIENTE').trim().toUpperCase();
          const status: PaymentPromise['status'] =
            statusRaw === 'CUMPLIDA' || statusRaw === 'CANCELADA' || statusRaw === 'INCUMPLIDA'
              ? (statusRaw as PaymentPromise['status'])
              : 'PENDIENTE';
          const amountRaw =
            typeof raw.amount === 'number'
              ? raw.amount
              : Number(raw.promisedAmount ?? raw.amount ?? 0);
          const createdAt = String(raw.createdAt || promisedDate).trim();
          const updatedAt = String(raw.updatedAt || createdAt).trim();
          const remotePromise: PaymentPromise = {
            id,
            customerId,
            loanId,
            collectorId: String(raw.collectorId || matchedLoan?.collectorId || '').trim(),
            promisedAmount: Number.isFinite(amountRaw) ? Math.max(0, Math.round(amountRaw)) : 0,
            promisedDate,
            status,
            notes: raw.notes ? String(raw.notes) : undefined,
            createdAt,
            updatedAt,
          };
          const localPromise = promiseMap.get(id);
          if (!localPromise) {
            promiseMap.set(id, remotePromise);
          } else {
            const locTerm = isTerminalPromise(localPromise.status);
            const remTerm = isTerminalPromise(remotePromise.status);
            if (remTerm && !locTerm) {
              promiseMap.set(id, { ...localPromise, ...remotePromise });
            } else if (!locTerm && (remotePromise.updatedAt || '') > (localPromise.updatedAt || '')) {
              promiseMap.set(id, { ...localPromise, ...remotePromise });
            }
          }
        }
        this.promises = Array.from(promiseMap.values())
          .sort(
            (a, b) =>
              (b.createdAt || '').localeCompare(a.createdAt || '') || a.id.localeCompare(b.id)
          )
          .slice(0, 500);
      }

      // Sincronización bidireccional de Visitas de No Pago (offices.settings.nonPaymentVisits)
      if (Array.isArray(rSettings.nonPaymentVisits) && rSettings.nonPaymentVisits.length > 0) {
        const validReasons = new Set<NonPaymentReason>([
          'NO_ESTABA',
          'LOCAL_CERRADO',
          'PASAR_TARDE',
          'SIN_DINERO',
          'OTRO',
        ]);
        const visitById = new Map<string, NonPaymentVisit>();
        for (const lv of this.nonPaymentVisits) visitById.set(lv.id, lv);
        for (const raw of rSettings.nonPaymentVisits) {
          if (!raw || typeof raw !== 'object') continue;
          const id = String(raw.id || '').trim();
          const customerId = String(raw.customerId || '').trim();
          const loanId = String(raw.loanId || '').trim();
          const createdAt = String(raw.createdAt || '').trim();
          const date = String(raw.date || (createdAt.length >= 10 ? createdAt.slice(0, 10) : '')).trim();
          if (!id || !customerId || !loanId || !date) continue;
          const reasonCandidate = String(raw.reason || 'OTRO').trim().toUpperCase() as NonPaymentReason;
          const reason: NonPaymentReason = validReasons.has(reasonCandidate) ? reasonCandidate : 'OTRO';
          const remoteVisit: NonPaymentVisit = {
            id,
            customerId,
            loanId,
            reason,
            reasonLabel: String(raw.reasonLabel || 'No pagó').trim(),
            notes: raw.notes ? String(raw.notes) : undefined,
            date,
            createdAt: createdAt || `${date}T12:00:00`,
          };
          const prev = visitById.get(id);
          if (!prev || (remoteVisit.createdAt || '') > (prev.createdAt || '')) {
            visitById.set(id, remoteVisit);
          }
        }
        const byCustomerDate = new Map<string, NonPaymentVisit>();
        for (const v of visitById.values()) {
          const key = `${v.customerId}::${v.date}`;
          const existing = byCustomerDate.get(key);
          if (!existing || (v.createdAt || '') >= (existing.createdAt || '')) {
            byCustomerDate.set(key, v);
          }
        }
        this.nonPaymentVisits = Array.from(byCustomerDate.values())
          .sort(
            (a, b) =>
              (b.createdAt || '').localeCompare(a.createdAt || '') || a.id.localeCompare(b.id)
          )
          .slice(0, 500);
      }
    }

    const isTerminalLoanStatus = (status?: string): boolean =>
      status === 'PAID' || status === 'RENEWED' || status === 'CANCELLED';
    const isReversedPaymentStatus = (status?: string): boolean =>
      status === 'REVERSED' || status === 'ANNULLED';

    const localPaymentStatusById = new Map<string, string>();
    for (const lp of this.payments) {
      localPaymentStatusById.set(lp.id, lp.status);
    }
    const remotePaymentStatusById = new Map<string, string>();
    for (const rp of remote.payments) {
      remotePaymentStatusById.set(rp.id, rp.status);
    }
    const newlyReversedLoanIds = new Set<string>();
    for (const rp of remote.payments) {
      if (isReversedPaymentStatus(rp.status)) {
        const prevStatus = localPaymentStatusById.get(rp.id);
        if (prevStatus && !isReversedPaymentStatus(prevStatus)) {
          newlyReversedLoanIds.add(rp.loanId);
        }
      }
    }
    // Proteger anulaciones ejecutadas localmente que aún no se han confirmado en Supabase
    // contra carreras de pullOnlyFromCloud / caché remota atrasada.
    const locallyReversedLoanIds = new Set<string>();
    for (const lp of this.payments) {
      if (isReversedPaymentStatus(lp.status)) {
        const remoteSt = remotePaymentStatusById.get(lp.id);
        if (!isReversedPaymentStatus(remoteSt)) {
          locallyReversedLoanIds.add(lp.loanId);
        }
      }
    }

    if (remote.users.length > 0) this.users = mergeById(this.users, remote.users);
    if (remote.routes.length > 0) {
      this.routes = [...remote.routes];
    }
    if (remote.customers.length > 0) {
      const custMap = new Map<string, Customer>();
      for (const localCust of this.customers) custMap.set(localCust.id, localCust);
      for (const remoteCust of remote.customers) {
        const localCust = custMap.get(remoteCust.id);
        if (
          localCust &&
          localCust.status !== remoteCust.status &&
          (localCust.updatedAt || '') > (remoteCust.updatedAt || '')
        ) {
          // Resolución LWW simétrica de estado (baja lógica INACTIVE o reactivación ACTIVE local reciente)
          custMap.set(remoteCust.id, {
            ...remoteCust,
            status: localCust.status,
            updatedAt: localCust.updatedAt,
          });
        } else {
          custMap.set(remoteCust.id, remoteCust);
        }
      }
      this.customers = Array.from(custMap.values());
    }
    if (remote.loans.length > 0) {
      const loanMap = new Map<string, Loan>();
      for (const localLoan of this.loans) loanMap.set(localLoan.id, localLoan);
      for (const remoteLoan of remote.loans) {
        const localLoan = loanMap.get(remoteLoan.id);
        if (
          localLoan &&
          isTerminalLoanStatus(localLoan.status) &&
          !isTerminalLoanStatus(remoteLoan.status) &&
          !newlyReversedLoanIds.has(remoteLoan.id)
        ) {
          // Proteger estado terminal local (ej. renovado/pagado/anulado recientemente)
          loanMap.set(remoteLoan.id, { ...remoteLoan, status: localLoan.status });
        } else if (
          localLoan &&
          locallyReversedLoanIds.has(remoteLoan.id) &&
          localLoan.status === 'ACTIVE' &&
          remoteLoan.status === 'PAID'
        ) {
          // Proteger reapertura local de crédito tras anular su último abono antes de confirmar push
          loanMap.set(remoteLoan.id, localLoan);
        } else if (localLoan && this.pendingPrunedLoanIds.includes(remoteLoan.id)) {
          // Proteger edición local pendiente de poda en el servidor contra caché remota previa
          loanMap.set(remoteLoan.id, localLoan);
        } else {
          loanMap.set(remoteLoan.id, remoteLoan);
        }
      }
      this.loans = Array.from(loanMap.values());
    }
    if (remote.installments.length > 0) {
      const pendingPrunedSet = new Set(this.pendingPrunedLoanIds);
      const remoteInstIdsByLoan = new Map<string, Set<string>>();
      const instMap = new Map<string, Installment>();
      for (const localInst of this.installments) instMap.set(localInst.id, localInst);
      for (const remoteInst of remote.installments) {
        if (!remoteInstIdsByLoan.has(remoteInst.loanId)) {
          remoteInstIdsByLoan.set(remoteInst.loanId, new Set<string>());
        }
        remoteInstIdsByLoan.get(remoteInst.loanId)!.add(remoteInst.id);

        if (pendingPrunedSet.has(remoteInst.loanId)) {
          // Mientras exista una poda pendiente local para este crédito, no resucitar cuotas sobrantes de la nube
          continue;
        }
        const localInst = instMap.get(remoteInst.id);
        if (localInst && locallyReversedLoanIds.has(remoteInst.loanId)) {
          // Proteger cuotas revertidas localmente hasta que el reverso se confirme en Supabase
          continue;
        }
        if (
          localInst &&
          !newlyReversedLoanIds.has(remoteInst.loanId) &&
          (localInst.paidAmount || 0) > (remoteInst.paidAmount || 0)
        ) {
          // Preservar monto abonado local más adelantado, pero permitir actualizar fecha reprogramada si cambió
          instMap.set(remoteInst.id, {
            ...localInst,
            dueDate: remoteInst.dueDate || localInst.dueDate,
          });
          continue;
        }
        instMap.set(remoteInst.id, remoteInst);
      }

      // Podar cuotas locales sobrantes de créditos activos sin abonos cuyo plan fue reducido en otro dispositivo
      const completedPaymentsByLoan = new Set(
        [...this.payments, ...remote.payments]
          .filter((p) => p.status === 'COMPLETED')
          .map((p) => p.loanId)
      );
      const loanById = new Map<string, Loan>(this.loans.map((l) => [l.id, l]));
      for (const [instId, inst] of Array.from(instMap.entries())) {
        const parentLoan = loanById.get(inst.loanId);
        if (!parentLoan || pendingPrunedSet.has(inst.loanId)) continue;
        if (parentLoan.status !== 'ACTIVE' && parentLoan.status !== 'DEFAULTED') continue;
        if (completedPaymentsByLoan.has(inst.loanId)) continue;
        if ((inst.paidAmount || 0) > 0) continue;
        const remoteIdsForLoan = remoteInstIdsByLoan.get(inst.loanId);
        if (
          inst.installmentNumber > parentLoan.installmentCount ||
          (remoteIdsForLoan && remoteIdsForLoan.size > 0 && !remoteIdsForLoan.has(instId))
        ) {
          instMap.delete(instId);
        }
      }
      this.installments = Array.from(instMap.values());
    }
    if (remote.payments.length > 0) {
      const payMap = new Map<string, Payment>();
      for (const lp of this.payments) payMap.set(lp.id, lp);
      for (const rp of remote.payments) {
        const lp = payMap.get(rp.id);
        if (lp && isReversedPaymentStatus(lp.status) && !isReversedPaymentStatus(rp.status)) {
          // Estado terminal REVERSED/ANNULLED local jamás puede retroceder a COMPLETED por caché remota atrasada
          payMap.set(rp.id, {
            ...rp,
            status: lp.status,
            notes: lp.notes || rp.notes,
          });
        } else {
          payMap.set(rp.id, rp);
        }
      }
      this.payments = Array.from(payMap.values());
    }
    if (remote.renewals.length > 0) this.renewals = mergeById(this.renewals, remote.renewals);
    const remoteSettlementIds = new Set(remote.settlements.map((s) => s.id));
    if (remote.settlements.length > 0) {
      this.settlements = mergeById(this.settlements, remote.settlements);
    }
    if (remote.cashMovements.length > 0) this.cashMovements = mergeById(this.cashMovements, remote.cashMovements);

    // Respetar lápidas de clientes eliminados (locales pendientes + confirmados en servidor)
    // para impedir que un cliente eliminado reaparezca por caché o sincronización cruzada.
    const tombstonedCustomerIds = new Set<string>([
      ...this.pendingDeletedCustomerIds,
      ...(remote.deletedCustomerIds || []).map((id) => String(id || '').trim()).filter(Boolean),
    ]);
    if (tombstonedCustomerIds.size > 0) {
      const tombstonedLoanIds = new Set(
        this.loans.filter((l) => tombstonedCustomerIds.has(l.customerId)).map((l) => l.id)
      );
      const tombstonedPaymentIds = new Set(
        this.payments
          .filter((p) => tombstonedCustomerIds.has(p.customerId) || tombstonedLoanIds.has(p.loanId))
          .map((p) => p.id)
      );
      const tombstonedRenewalIds = new Set(
        this.renewals
          .filter(
            (r) =>
              tombstonedCustomerIds.has(r.customerId) ||
              tombstonedLoanIds.has(r.previousLoanId) ||
              tombstonedLoanIds.has(r.newLoanId)
          )
          .map((r) => r.id)
      );
      this.customers = this.customers.filter((c) => !tombstonedCustomerIds.has(c.id));
      this.loans = this.loans.filter((l) => !tombstonedCustomerIds.has(l.customerId));
      this.installments = this.installments.filter((i) => !tombstonedLoanIds.has(i.loanId));
      this.payments = this.payments.filter(
        (p) => !tombstonedCustomerIds.has(p.customerId) && !tombstonedLoanIds.has(p.loanId)
      );
      this.renewals = this.renewals.filter(
        (r) =>
          !tombstonedCustomerIds.has(r.customerId) &&
          !tombstonedLoanIds.has(r.previousLoanId) &&
          !tombstonedLoanIds.has(r.newLoanId)
      );
      this.cashMovements = this.cashMovements.filter(
        (cm) =>
          !cm.referenceId ||
          (!tombstonedCustomerIds.has(cm.referenceId) &&
            !tombstonedLoanIds.has(cm.referenceId) &&
            !tombstonedPaymentIds.has(cm.referenceId) &&
            !tombstonedRenewalIds.has(cm.referenceId))
      );
      this.promises = this.promises.filter((pr) => !tombstonedCustomerIds.has(pr.customerId));
      this.nonPaymentVisits = this.nonPaymentVisits.filter(
        (np) => !tombstonedCustomerIds.has(np.customerId)
      );
    }

    // Invariante de fuente única de verdad de rutas sin pérdida de datos:
    // tras fusionar todas las colecciones, cualquier registro cuyo routeId haya sido podado
    // (o haya quedado vacío/huérfano) se reasigna de forma transparente a la primera ruta activa del servidor.
    if (remote.routes.length > 0) {
      const validRouteIds = new Set(this.routes.map((r) => r.id));
      const fallbackRouteId = this.routes[0]?.id || '';
      if (fallbackRouteId) {
        this.customers = this.customers.map((c) =>
          !c.routeId || !validRouteIds.has(c.routeId) ? { ...c, routeId: fallbackRouteId } : c
        );
        this.loans = this.loans.map((l) =>
          !l.routeId || !validRouteIds.has(l.routeId) ? { ...l, routeId: fallbackRouteId } : l
        );
        this.cashMovements = this.cashMovements.map((cm) =>
          !cm.routeId || !validRouteIds.has(cm.routeId) ? { ...cm, routeId: fallbackRouteId } : cm
        );
        this.settlements = this.settlements.map((s) =>
          !s.routeId || !validRouteIds.has(s.routeId) ? { ...s, routeId: fallbackRouteId } : s
        );
        if (this.activeSession && (!this.activeSession.routeId || !validRouteIds.has(this.activeSession.routeId))) {
          this.activeSession = { ...this.activeSession, routeId: fallbackRouteId };
        }
      }
    }

    // Invariante relacional: todo crédito referenciado en renewals.previousLoanId SIEMPRE permanece RENEWED
    // con todas sus cuotas liquidadas (pendingAmount = 0), evitando regresiones por sincronización antigua.
    if (this.renewals.length > 0) {
      const renewedPrevLoanIds = new Set(
        this.renewals.map((r) => r.previousLoanId).filter(Boolean)
      );
      if (renewedPrevLoanIds.size > 0) {
        this.loans = this.loans.map((l) =>
          renewedPrevLoanIds.has(l.id) && l.status !== 'RENEWED'
            ? { ...l, status: 'RENEWED' }
            : l
        );
        this.installments = this.installments.map((inst) =>
          renewedPrevLoanIds.has(inst.loanId) && (inst.pendingAmount > 0 || inst.status !== 'PAGADA')
            ? {
                ...inst,
                paidAmount: inst.expectedAmount,
                pendingAmount: 0,
                status: 'PAGADA',
              }
            : inst
        );
      }
    }

    // Invariante canónica de amortización:
    // Garantizar que ningún crédito activo/en mora quede con SUM(cuotas.paidAmount) < SUM(pagos COMPLETED)
    // tras fusionar cuotas desde un dispositivo con caché atrasada (mantiene paridad exacta Base + Cartera = Administrativo).
    this.reconcileInstallmentsWithCompletedPayments();

    // Consolidar liquidaciones únicas por (routeId, date) y reconciliar la jornada activa
    // para que un cierre ya sellado (local o en Supabase) jamás retroceda ni se duplique.
    this.settlements = this.deduplicateSettlements(this.settlements, remoteSettlementIds);
    this.reconcileActiveSessionWithSettlements(undefined, false);

    this.rebuildIndexes();
    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.OFFICE_CONFIG, JSON.stringify(this.officeConfig)),
      safeStorage.setItem(STORAGE_KEYS.USERS, JSON.stringify(this.users)),
      safeStorage.setItem(STORAGE_KEYS.ROUTES, JSON.stringify(this.routes)),
      safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify(this.customers)),
      safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
      safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
      safeStorage.setItem(STORAGE_KEYS.PAYMENTS, JSON.stringify(this.payments)),
      safeStorage.setItem(STORAGE_KEYS.RENEWALS, JSON.stringify(this.renewals)),
      safeStorage.setItem(STORAGE_KEYS.SETTLEMENTS, JSON.stringify(this.settlements)),
      safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements)),
      safeStorage.setItem(STORAGE_KEYS.PROMISES, JSON.stringify(this.promises)),
      safeStorage.setItem(STORAGE_KEYS.NON_PAYMENT_VISITS, JSON.stringify(this.nonPaymentVisits)),
      ...(this.activeSession
        ? [
            safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession)),
            safeStorage.setItem('@prestamos_operating_date', this.activeSession.date),
          ]
        : []),
    ]);
    this.notify(false);
  }

  /**
   * Reconcilia determinísticamente cualquier crédito no anulado ni renovado contra sus pagos reales:
   * 1. Déficit (SUM(paidAmount) < SUM(pagos COMPLETED)): aplica en orden FIFO (installmentNumber ASC)
   *    para impedir que una caché atrasada borre amortización.
   * 2. Exceso en créditos NO migrados con pagos REVERSED/ANNULLED (SUM(paidAmount) > SUM(pagos COMPLETED)):
   *    revierte el excedente desde las últimas cuotas pagadas (installmentNumber DESC) para auto-sanar
   *    cuotas resucitadas por clientes viejos y garantizar paridad exacta en Base en oficina.
   */
  private reconcileInstallmentsWithCompletedPayments(): boolean {
    const completedByLoan = new Map<string, number>();
    const loansWithReversedPayments = new Set<string>();
    for (const p of this.payments) {
      if (!p.loanId) continue;
      if (p.status === 'COMPLETED' && (p.amountReceived || 0) > 0) {
        completedByLoan.set(p.loanId, (completedByLoan.get(p.loanId) || 0) + Math.round(p.amountReceived));
      } else if (p.status === 'REVERSED' || p.status === 'ANNULLED') {
        loansWithReversedPayments.add(p.loanId);
      }
    }
    const candidateLoanIds = new Set<string>([
      ...completedByLoan.keys(),
      ...loansWithReversedPayments,
    ]);
    if (candidateLoanIds.size === 0) return false;

    const renewedPrevIds = new Set(this.renewals.map((r) => r.previousLoanId).filter(Boolean));
    const todayStr = this.activeSession?.date || getLocalTodayStr();
    let anyChanged = false;

    for (const loanId of candidateLoanIds) {
      if (renewedPrevIds.has(loanId)) continue;
      const loan = this.loans.find((l) => l.id === loanId);
      if (!loan || loan.status === 'CANCELLED' || loan.status === 'RENEWED') continue;

      const loanInsts = this.installments
        .filter((i) => i.loanId === loanId)
        .sort((a, b) => a.installmentNumber - b.installmentNumber);
      if (loanInsts.length === 0) continue;

      const completedSum = completedByLoan.get(loanId) || 0;
      const currentPaidSum = loanInsts.reduce((sum, i) => sum + Math.round(i.paidAmount || 0), 0);
      let deficit = Math.round(completedSum - currentPaidSum);

      if (deficit > 0) {
        const updatedById = new Map<string, Installment>();
        for (const inst of loanInsts) {
          if (deficit <= 0) break;
          const expected = Math.round(inst.expectedAmount || 0);
          const paid = Math.round(inst.paidAmount || 0);
          const pending = Math.max(0, expected - paid);
          if (pending <= 0) continue;

          const apply = Math.min(deficit, pending);
          const newPaid = paid + apply;
          const newPending = Math.max(0, expected - newPaid);
          updatedById.set(inst.id, {
            ...inst,
            paidAmount: newPaid,
            pendingAmount: newPending,
            status: newPending <= 0 ? 'PAGADA' : 'PARCIAL',
          });
          deficit -= apply;
        }

        if (updatedById.size > 0) {
          anyChanged = true;
          this.installments = this.installments.map((inst) => updatedById.get(inst.id) || inst);
          const allPaid = this.installments
            .filter((i) => i.loanId === loanId)
            .every((i) => (i.pendingAmount || 0) <= 0);
          if (allPaid && loan.status !== 'PAID') {
            this.loans = this.loans.map((l) => (l.id === loanId ? { ...l, status: 'PAID' } : l));
          }
        }
        continue;
      }

      const isMigrated = Boolean(
        loan.notes?.startsWith('Migrado de cartulina física') ||
          loan.notes?.startsWith('Migrado de cartulina fisica')
      );
      let excess = Math.round(currentPaidSum - completedSum);
      if (excess > 0 && !isMigrated && loansWithReversedPayments.has(loanId)) {
        const updatedById = new Map<string, Installment>();
        for (let idx = loanInsts.length - 1; idx >= 0 && excess > 0; idx--) {
          const inst = loanInsts[idx];
          const expected = Math.round(inst.expectedAmount || 0);
          const paid = Math.round(inst.paidAmount || 0);
          if (paid <= 0) continue;

          const revert = Math.min(excess, paid);
          const newPaid = Math.max(0, paid - revert);
          const newPending = Math.min(expected, Math.max(0, expected - newPaid));
          const newStatus =
            newPaid <= 0
              ? inst.dueDate < todayStr
                ? 'VENCIDA'
                : 'PENDIENTE'
              : newPending > 0
                ? 'PARCIAL'
                : 'PAGADA';
          updatedById.set(inst.id, {
            ...inst,
            paidAmount: newPaid,
            pendingAmount: newPending,
            status: newStatus,
            lastPaymentDate: newPaid <= 0 ? undefined : inst.lastPaymentDate,
          });
          excess -= revert;
        }

        if (updatedById.size > 0) {
          anyChanged = true;
          this.installments = this.installments.map((inst) => updatedById.get(inst.id) || inst);
          const hasPending = this.installments
            .filter((i) => i.loanId === loanId)
            .some((i) => (i.pendingAmount || 0) > 0);
          if (hasPending && loan.status === 'PAID') {
            this.loans = this.loans.map((l) => (l.id === loanId ? { ...l, status: 'ACTIVE' } : l));
          }
        }
      }
    }

    return anyChanged;
  }

  public async saveUsersAndRoutes(users: User[], routes: Route[]): Promise<void> {
    this.users = [...users];
    this.routes = [...routes];
    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.USERS, JSON.stringify(this.users)),
      safeStorage.setItem(STORAGE_KEYS.ROUTES, JSON.stringify(this.routes)),
    ]);
    this.notify();
  }

  /**
   * Verifica si la contraseña suministrada coincide con la del Administrador actual.
   */
  public verifyAdminPassword(password: string): boolean {
    const existingAdmin = this.users.find(
      (u) => (u.role === 'ADMIN' || u.role === 'SUPER_ADMIN') && Boolean(u.password?.trim())
    );
    // Si no hay Administrador con clave válida previa (migración de v1), permitir el acceso para configurar
    if (!existingAdmin || !existingAdmin.password) return true;
    return verifyPassword(password, existingAdmin.password);
  }

  /**
   * Recuperación Segura de Contraseña del Administrador (Sin perder cartera ni clientes):
   * Permite restablecer la clave de Administrador verificando el PIN Maestro de Recuperación,
   * el NIT/Teléfono de la oficina o el nombre exacto de la empresa registrada.
   */
  public async recoverAdminPassword(params: {
    recoveryKey: string;
    newAdminPassword: string;
  }): Promise<User> {
    const cleanKey = (params.recoveryKey || '').trim().toLowerCase();
    const cleanNewPass = (params.newAdminPassword || '').trim();

    if (!cleanKey) {
      throw new Error('Ingresa el PIN de Recuperación, NIT, teléfono o nombre de tu oficina.');
    }
    if (cleanNewPass.length < 6 || cleanNewPass === '123' || cleanNewPass === '123456') {
      throw new Error('La nueva clave de Administrador debe tener al menos 6 caracteres seguros.');
    }

    const storedPin = (this.officeConfig.recoveryPin || '').trim().toLowerCase();
    const storedTaxId = (this.officeConfig.taxId || '').trim().toLowerCase();
    const storedPhone = (this.officeConfig.supportPhone || '').trim().toLowerCase();
    const storedCompany = (this.officeConfig.companyName || '').trim().toLowerCase();

    let isAuthorized = false;
    if (storedPin && cleanKey === storedPin) {
      isAuthorized = true;
    } else if (storedTaxId && storedTaxId.length >= 4 && cleanKey === storedTaxId) {
      isAuthorized = true;
    } else if (storedPhone && storedPhone.length >= 6 && cleanKey === storedPhone) {
      isAuthorized = true;
    } else if (!storedPin && storedCompany && cleanKey === storedCompany) {
      isAuthorized = true;
    }

    if (!isAuthorized) {
      throw new Error(
        'Código de recuperación inválido. Verifica tu PIN de recuperación, NIT o teléfono oficial de la oficina.'
      );
    }

    const adminIdx = this.users.findIndex((u) => u.role === 'ADMIN' || u.role === 'SUPER_ADMIN');
    if (adminIdx === -1) {
      throw new Error('No se encontró un usuario Administrador registrado.');
    }

    const updatedAdmin: User = {
      ...this.users[adminIdx],
      password: hashPassword(cleanNewPass),
    };
    this.users[adminIdx] = updatedAdmin;

    const audit: AuditLog = {
      id: `audit-rec-adm-${Date.now()}`,
      userId: updatedAdmin.id,
      timestamp: new Date().toISOString(),
      entity: 'CONFIG',
      entityId: updatedAdmin.id,
      action: 'UPDATE',
      reason: 'Recuperación autorizada de clave de Administrador sin pérdida de cartera.',
    };
    this.auditLogs.unshift(audit);

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.USERS, JSON.stringify(this.users)),
      safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
    ]);

    this.notify();
    return updatedAdmin;
  }

  /**
   * Configuración integral de la Oficina:
   * Crea las credenciales del Administrador y configura las N rutas elegidas con sus credenciales y parámetros a gusto de la oficina.
   */
  public async setupOfficeAndRoutes(params: {
    companyName: string;
    city?: string;
    supportPhone?: string;
    recoveryPin?: string;
    adminName: string;
    adminUsername: string;
    adminPassword: string;
    currentAdminPassword?: string;
    defaultInterestRatePercent?: number;
    paperworkFeeEnabled?: boolean;
    paperworkRate?: number;
    excludeSundays?: boolean;
    allowRouteNewLoans?: boolean;
    allowCollectorExpenses?: boolean;
    allowPartialPayments?: boolean;
    cleanCustomersData?: boolean;
    routesConfig: Array<{
      id?: string;
      name: string;
      collectorName: string;
      username: string;
      password: string;
      description?: string;
      targetAdministrative?: number;
      expectedCustomersCount?: number;
      initialCashBase?: number;
    }>;
  }): Promise<{ adminUser: User; createdRoutes: Route[]; createdUsers: User[] }> {
    const FORBIDDEN_DEFAULT_PASSWORDS = new Set([
      '123',
      '1234',
      '12345',
      '123456',
      '000',
      '0000',
      '000000',
      'admin',
      'password',
      'cobrador',
    ]);

    // Si la oficina ya estaba configurada y tiene un administrador con clave activa,
    // exigir verificación de la contraseña actual antes de permitir cambios desde el login.
    const existingAdmin = this.users.find(
      (u) => (u.role === 'ADMIN' || u.role === 'SUPER_ADMIN') && Boolean(u.password?.trim())
    );
    if (this.officeConfig.isSetupCompleted && existingAdmin?.password) {
      if (!params.currentAdminPassword || !verifyPassword(params.currentAdminPassword, existingAdmin.password)) {
        throw new Error(
          'La clave actual del Administrador no coincide. Autorización requerida para modificar credenciales.'
        );
      }
    }

    const cleanAdminUsername = params.adminUsername.trim().toLowerCase();
    const cleanAdminPassword = params.adminPassword.trim();
    if (!cleanAdminUsername || !cleanAdminPassword) {
      throw new Error('Debe definir un usuario y contraseña para el Administrador de la oficina.');
    }
    if (
      cleanAdminPassword.length < 6 ||
      FORBIDDEN_DEFAULT_PASSWORDS.has(cleanAdminPassword.toLowerCase())
    ) {
      throw new Error(
        'Por seguridad, la clave del Administrador debe tener al menos 6 caracteres y no ser una clave predeterminada.'
      );
    }
    if (!params.routesConfig || params.routesConfig.length === 0) {
      throw new Error('Debe configurar al menos 1 ruta para la oficina.');
    }

    const usedUsernames = new Set<string>([cleanAdminUsername]);
    for (let i = 0; i < params.routesConfig.length; i++) {
      const rUser = (params.routesConfig[i].username || '').trim().toLowerCase();
      const rPass = (params.routesConfig[i].password || '').trim();
      if (!rUser || !rPass) {
        throw new Error(`La Ruta ${i + 1} requiere usuario y contraseña de acceso.`);
      }
      if (rPass.length < 6 || FORBIDDEN_DEFAULT_PASSWORDS.has(rPass.toLowerCase())) {
        throw new Error(
          `La clave de la Ruta ${i + 1} debe tener al menos 6 caracteres y no usar valores predeterminados.`
        );
      }
      if (usedUsernames.has(rUser)) {
        throw new Error(`El usuario "${rUser}" está repetido. Cada ruta y el administrador deben tener un usuario único.`);
      }
      usedUsernames.add(rUser);
    }

    const nowIso = new Date().toISOString();
    const todayStr = getLocalTodayStr();
    const officeTag = (this.officeConfig.officeId || '')
      .replace(/^off-/i, '')
      .replace(/[^a-zA-Z0-9]/g, '')
      .slice(0, 8)
      .toLowerCase();
    const idPrefix = officeTag || `loc${Date.now().toString(36).slice(-5)}`;

    const newRoutes: Route[] = [];
    const collectorUsers: User[] = [];

    params.routesConfig.forEach((rc, idx) => {
      const existingRoute =
        (rc.id ? this.routes.find((r) => r.id === rc.id) : undefined) || this.routes[idx];
      const existingCollector = existingRoute?.collectorId
        ? this.users.find((u) => u.id === existingRoute.collectorId)
        : undefined;
      const suffix = `${idPrefix}-${idx + 1}-${Math.random().toString(36).slice(2, 5)}`;
      const routeId = rc.id || existingRoute?.id || `rt-${suffix}`;
      const collectorId = existingCollector?.id || `usr-col-${suffix}`;
      const colName = rc.collectorName.trim() || `Cobrador Ruta ${idx + 1}`;
      const rName = rc.name.trim() || `Ruta ${idx + 1}`;
      const rUser = rc.username.trim().toLowerCase();
      const rPass = rc.password.trim();
      const targetAdmin = rc.targetAdministrative ?? 0;
      const expectedCustomers = rc.expectedCustomersCount ?? 0;

      newRoutes.push({
        id: routeId,
        name: rName,
        code: existingRoute?.code || `R-${String(idx + 1).padStart(2, '0')}`,
        collectorId,
        collectorName: colName,
        isActive: true,
        description: rc.description?.trim() || `Asignada a ${colName}`,
        targetAdministrative: targetAdmin,
        expectedCustomersCount: expectedCustomers,
        initialCashBase: existingRoute?.initialCashBase ?? 0,
        createdAt: existingRoute?.createdAt || todayStr,
      });

      collectorUsers.push({
        id: collectorId,
        name: colName,
        username: rUser,
        password: hashPassword(rPass),
        email: `${rUser}@oficina.com`,
        role: 'COBRADOR',
        assignedRouteIds: [routeId],
        routeId,
        isActive: true,
        createdAt: existingCollector?.createdAt || todayStr,
      });
    });

    const allRouteIds = newRoutes.map((r) => r.id);
    const preservedAdminId =
      existingAdmin?.id && !(officeTag && officeTag !== 'fbv001' && existingAdmin.id === 'usr-adm-1')
        ? existingAdmin.id
        : `usr-adm-${idPrefix}-${Math.random().toString(36).slice(2, 6)}`;
    const adminUser: User = {
      id: preservedAdminId,
      name: params.adminName.trim() || existingAdmin?.name || 'Administrador de Oficina',
      username: cleanAdminUsername,
      password: hashPassword(cleanAdminPassword),
      email: `${cleanAdminUsername}@oficina.com`,
      role: 'ADMIN',
      assignedRouteIds: ['ALL', ...allRouteIds],
      isActive: true,
      createdAt: existingAdmin?.createdAt || todayStr,
    };

    this.users = [adminUser, ...collectorUsers];
    this.routes = newRoutes;

    const rateFraction =
      params.defaultInterestRatePercent !== undefined
        ? Math.max(0.01, params.defaultInterestRatePercent / 100)
        : this.officeConfig.defaultInterestRate || 0.2;

    this.officeConfig = {
      ...this.officeConfig,
      companyName: params.companyName.trim() || this.officeConfig.companyName,
      city: params.city?.trim() || this.officeConfig.city,
      supportPhone: params.supportPhone?.trim() || this.officeConfig.supportPhone,
      recoveryPin: params.recoveryPin !== undefined ? params.recoveryPin.trim() : this.officeConfig.recoveryPin,
      defaultInterestRate: rateFraction,
      paperworkFeeEnabled: params.paperworkFeeEnabled ?? this.officeConfig.paperworkFeeEnabled ?? true,
      paperworkRate: params.paperworkRate ?? this.officeConfig.paperworkRate ?? 5000,
      excludeSundays: params.excludeSundays ?? this.officeConfig.excludeSundays ?? true,
      allowRouteNewLoans: params.allowRouteNewLoans ?? this.officeConfig.allowRouteNewLoans ?? true,
      allowCollectorExpenses: params.allowCollectorExpenses ?? this.officeConfig.allowCollectorExpenses ?? true,
      allowPartialPayments: params.allowPartialPayments ?? this.officeConfig.allowPartialPayments ?? true,
      routeInitialCashBase: 0,
      isSetupCompleted: true,
    };

    const shouldClean = params.cleanCustomersData !== false;
    if (shouldClean) {
      this.customers = [];
      this.loans = [];
      this.installments = [];
      this.payments = [];
      this.renewals = [];
      this.settlements = [];
      this.promises = [];
      this.nonPaymentVisits = [];
      // Sin base sugerida artificial: la base real es Dinero Total de la ruta - Cartera colocada en calle
      this.cashMovements = [];
    }

    const audit: AuditLog = {
      id: `audit-setup-${Date.now()}`,
      userId: adminUser.id,
      timestamp: nowIso,
      entity: 'CONFIG',
      entityId: 'office-setup',
      action: 'UPDATE',
      newValue: JSON.stringify({
        companyName: this.officeConfig.companyName,
        adminUsername: adminUser.username,
        routesCount: newRoutes.length,
        routes: newRoutes.map((r) => ({ id: r.id, name: r.name })),
      }),
      reason: `Configuración de oficina con ${newRoutes.length} ruta(s) y credenciales personalizadas.`,
    };
    this.auditLogs.unshift(audit);

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.USERS, JSON.stringify(this.users)),
      safeStorage.setItem(STORAGE_KEYS.ROUTES, JSON.stringify(this.routes)),
      safeStorage.setItem(STORAGE_KEYS.OFFICE_CONFIG, JSON.stringify(this.officeConfig)),
      safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
      ...(shouldClean
        ? [
            safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify(this.customers)),
            safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
            safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
            safeStorage.setItem(STORAGE_KEYS.PAYMENTS, JSON.stringify(this.payments)),
            safeStorage.setItem(STORAGE_KEYS.RENEWALS, JSON.stringify(this.renewals)),
            safeStorage.setItem(STORAGE_KEYS.SETTLEMENTS, JSON.stringify(this.settlements)),
            safeStorage.setItem(STORAGE_KEYS.PROMISES, JSON.stringify(this.promises)),
            safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements)),
          ]
        : []),
    ]);

    this.notify();
    return { adminUser, createdRoutes: newRoutes, createdUsers: this.users };
  }

  public async updateAdminCredentials(params: {
    name: string;
    username: string;
    password?: string;
  }): Promise<User> {
    const cleanUsername = params.username.trim().toLowerCase();
    const cleanPass = (params.password || '').trim();
    if (!cleanUsername) {
      throw new Error('El usuario del administrador no puede estar vacío.');
    }

    const adminIdx = this.users.findIndex((u) => u.role === 'ADMIN' || u.role === 'SUPER_ADMIN');
    const existingAdmin = adminIdx >= 0 ? this.users[adminIdx] : undefined;

    let finalPasswordHash: string;
    if (!cleanPass) {
      if (existingAdmin?.password?.trim()) {
        finalPasswordHash = existingAdmin.password.trim();
      } else {
        throw new Error('Ingresa una contraseña de al menos 6 caracteres para el administrador.');
      }
    } else if (isHashedPassword(cleanPass)) {
      finalPasswordHash = cleanPass;
    } else {
      const passErr = validateSecurePassword(cleanPass, 'la contraseña del administrador');
      if (passErr) throw new Error(passErr);
      finalPasswordHash = hashPassword(cleanPass);
    }

    const conflict = this.users.find(
      (u) =>
        u.id !== existingAdmin?.id &&
        (u.username || '').toLowerCase() === cleanUsername
    );
    if (conflict) {
      throw new Error(`El usuario "${cleanUsername}" ya está asignado a otro miembro de la oficina.`);
    }

    const officeTag = (this.officeConfig.officeId || '')
      .replace(/^off-/i, '')
      .replace(/[^a-zA-Z0-9]/g, '')
      .slice(0, 8)
      .toLowerCase();
    const updatedAdmin: User =
      existingAdmin
        ? {
            ...existingAdmin,
            name: params.name.trim() || existingAdmin.name,
            username: cleanUsername,
            password: finalPasswordHash,
          }
        : {
            id: officeTag ? `usr-adm-${officeTag}-${Date.now().toString(36).slice(-4)}` : `usr-adm-${Date.now().toString(36)}`,
            name: params.name.trim() || 'Administrador de Oficina',
            username: cleanUsername,
            password: finalPasswordHash,
            email: `${cleanUsername}@oficina.com`,
            role: 'ADMIN',
            assignedRouteIds: ['ALL', ...this.routes.map((r) => r.id)],
            isActive: true,
            createdAt: getLocalTodayStr(),
          };

    if (adminIdx >= 0) {
      this.users[adminIdx] = updatedAdmin;
    } else {
      this.users.unshift(updatedAdmin);
    }

    this.officeConfig = { ...this.officeConfig, isSetupCompleted: true };
    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.USERS, JSON.stringify(this.users)),
      safeStorage.setItem(STORAGE_KEYS.OFFICE_CONFIG, JSON.stringify(this.officeConfig)),
    ]);
    this.notify();
    return updatedAdmin;
  }

  public async updateRouteWithCredentials(params: {
    routeId: string;
    routeName: string;
    collectorName: string;
    username: string;
    password?: string;
    description?: string;
    initialCashBase?: number;
    targetAdministrative?: number;
    expectedCustomersCount?: number;
  }): Promise<{ route: Route; collector: User }> {
    const routeIdx = this.routes.findIndex((r) => r.id === params.routeId);
    if (routeIdx === -1) throw new Error('Ruta no encontrada.');

    const cleanRouteName = params.routeName.trim();
    const cleanUsername = params.username.trim().toLowerCase();
    const cleanPassword = (params.password || '').trim();
    if (!cleanRouteName || !cleanUsername) {
      throw new Error('El nombre de la ruta y el usuario del cobrador son obligatorios.');
    }

    const currentRoute = this.routes[routeIdx];
    const isCollectorShared =
      Boolean(currentRoute.collectorId) &&
      this.routes.some(
        (r) => r.id !== params.routeId && r.collectorId === currentRoute.collectorId
      );

    // Si la ruta no tenía collectorId explícito, buscar un cobrador ya asignado a esta ruta antes de crear uno nuevo
    const linkedExistingCollector =
      !currentRoute.collectorId
        ? this.users.find(
            (u) =>
              (u.role === 'COBRADOR' || u.role === 'COLLECTOR') &&
              (u.routeId === currentRoute.id || u.assignedRouteIds?.includes(currentRoute.id))
          )
        : undefined;

    const collectorId =
      currentRoute.collectorId && !isCollectorShared
        ? currentRoute.collectorId
        : linkedExistingCollector && !this.routes.some((r) => r.id !== params.routeId && r.collectorId === linkedExistingCollector.id)
        ? linkedExistingCollector.id
        : `usr-col-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;

    const duplicateUser = this.users.find(
      (u) =>
        u.id !== collectorId &&
        (u.username || '').toLowerCase() === cleanUsername
    );
    if (duplicateUser) {
      throw new Error(`El usuario "${cleanUsername}" ya está siendo usado por otro miembro de la oficina.`);
    }

    const userIdx = this.users.findIndex((u) => u.id === collectorId);
    const existingCollector = userIdx >= 0 ? this.users[userIdx] : undefined;

    let finalPasswordHash: string;
    if (!cleanPassword) {
      if (existingCollector?.password?.trim()) {
        finalPasswordHash = existingCollector.password.trim();
      } else {
        throw new Error('Ingresa una contraseña de al menos 6 caracteres para el cobrador de esta ruta.');
      }
    } else if (isHashedPassword(cleanPassword)) {
      finalPasswordHash = cleanPassword;
    } else {
      const passErr = validateSecurePassword(cleanPassword, 'la contraseña de la ruta');
      if (passErr) throw new Error(passErr);
      finalPasswordHash = hashPassword(cleanPassword);
    }

    const updatedCollector: User =
      existingCollector
        ? {
            ...existingCollector,
            name: params.collectorName.trim() || existingCollector.name,
            username: cleanUsername,
            password: finalPasswordHash,
            role: existingCollector.role === 'COLLECTOR' ? 'COBRADOR' : existingCollector.role,
            routeId: currentRoute.id,
            assignedRouteIds: [currentRoute.id],
            isActive: true,
          }
        : {
            id: collectorId,
            name: params.collectorName.trim() || cleanRouteName,
            username: cleanUsername,
            password: finalPasswordHash,
            email: `${cleanUsername}@oficina.com`,
            role: 'COBRADOR',
            routeId: currentRoute.id,
            assignedRouteIds: [currentRoute.id],
            isActive: true,
            createdAt: getLocalTodayStr(),
          };

    if (userIdx >= 0) {
      this.users[userIdx] = updatedCollector;
    } else {
      this.users.push(updatedCollector);
    }

    const updatedRoute: Route = {
      ...currentRoute,
      name: cleanRouteName,
      collectorId,
      collectorName: updatedCollector.name,
      description: params.description?.trim() ?? currentRoute.description,
      initialCashBase:
        params.initialCashBase !== undefined ? params.initialCashBase : currentRoute.initialCashBase,
      targetAdministrative:
        params.targetAdministrative !== undefined
          ? params.targetAdministrative
          : currentRoute.targetAdministrative,
      expectedCustomersCount:
        params.expectedCustomersCount !== undefined
          ? params.expectedCustomersCount
          : currentRoute.expectedCustomersCount,
    };
    this.routes[routeIdx] = updatedRoute;

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.USERS, JSON.stringify(this.users)),
      safeStorage.setItem(STORAGE_KEYS.ROUTES, JSON.stringify(this.routes)),
    ]);
    this.notify();
    return { route: updatedRoute, collector: updatedCollector };
  }

  /**
   * Remapea de forma atómica IDs heredados (ej. usr-adm-1, usr-col-1, route-norte) a IDs aislados por oficina
   * conservando el 100% de clientes, préstamos, pagos, renovaciones, promesas, liquidaciones y movimientos de caja.
   */
  public async remapLegacyOfficeIds(
    userIdMap: Record<string, string>,
    routeIdMap: Record<string, string>
  ): Promise<boolean> {
    const hasUserMaps = Object.keys(userIdMap).length > 0;
    const hasRouteMaps = Object.keys(routeIdMap).length > 0;
    if (!hasUserMaps && !hasRouteMaps) return false;

    const mapUser = (id?: string) => (id && userIdMap[id] ? userIdMap[id] : id);
    const mapRoute = (id?: string) => (id && routeIdMap[id] ? routeIdMap[id] : id);

    this.users = this.users.map((u) => ({
      ...u,
      id: mapUser(u.id) || u.id,
      routeId: mapRoute(u.routeId),
      assignedRouteIds: (u.assignedRouteIds || []).map((rid) => mapRoute(rid) || rid),
    }));
    this.routes = this.routes.map((r) => ({
      ...r,
      id: mapRoute(r.id) || r.id,
      collectorId: mapUser(r.collectorId) || '',
    }));
    this.customers = this.customers.map((c) => ({
      ...c,
      routeId: mapRoute(c.routeId) || c.routeId,
      assignedCollectorId: mapUser(c.assignedCollectorId) || c.assignedCollectorId,
    }));
    this.loans = this.loans.map((l) => ({
      ...l,
      routeId: mapRoute(l.routeId) || l.routeId,
      collectorId: mapUser(l.collectorId) || l.collectorId,
    }));
    this.payments = this.payments.map((p) => ({
      ...p,
      collectorId: mapUser(p.collectorId) || p.collectorId,
    }));
    this.renewals = this.renewals.map((r) => ({
      ...r,
      collectorId: mapUser(r.collectorId) || r.collectorId,
    }));
    this.promises = this.promises.map((pr) => ({
      ...pr,
      collectorId: mapUser(pr.collectorId) || pr.collectorId,
    }));
    this.settlements = this.settlements.map((s) => ({
      ...s,
      routeId: mapRoute(s.routeId) || s.routeId,
      collectorId: mapUser(s.collectorId) || s.collectorId,
    }));
    this.cashMovements = this.cashMovements.map((cm) => ({
      ...cm,
      routeId: mapRoute(cm.routeId) || cm.routeId,
      collectorId: mapUser(cm.collectorId) || cm.collectorId,
    }));
    if (this.activeSession) {
      this.activeSession = {
        ...this.activeSession,
        routeId: mapRoute(this.activeSession.routeId) || this.activeSession.routeId,
        collectorId: mapUser(this.activeSession.collectorId) || this.activeSession.collectorId,
      };
    }

    this.rebuildIndexes();
    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.USERS, JSON.stringify(this.users)),
      safeStorage.setItem(STORAGE_KEYS.ROUTES, JSON.stringify(this.routes)),
      safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify(this.customers)),
      safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
      safeStorage.setItem(STORAGE_KEYS.PAYMENTS, JSON.stringify(this.payments)),
      safeStorage.setItem(STORAGE_KEYS.RENEWALS, JSON.stringify(this.renewals)),
      safeStorage.setItem(STORAGE_KEYS.PROMISES, JSON.stringify(this.promises)),
      safeStorage.setItem(STORAGE_KEYS.SETTLEMENTS, JSON.stringify(this.settlements)),
      safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements)),
      ...(this.activeSession
        ? [safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession))]
        : []),
    ]);
    this.notify();
    return true;
  }

  /**
   * Actualiza directamente el Administrativo (Cupo Total) y la Base de Efectivo de una ruta
   * sin requerir re-escribir usuario o contraseña.
   */
  public async updateRouteCapital(params: {
    routeId: string;
    targetAdministrative?: number;
    initialCashBase?: number;
  }): Promise<Route> {
    const routeIdx = this.routes.findIndex((r) => r.id === params.routeId);
    if (routeIdx === -1) throw new Error('Ruta no encontrada.');
    const currentRoute = this.routes[routeIdx];

    const updatedRoute: Route = {
      ...currentRoute,
      targetAdministrative:
        params.targetAdministrative !== undefined
          ? params.targetAdministrative
          : currentRoute.targetAdministrative,
      initialCashBase:
        params.initialCashBase !== undefined
          ? params.initialCashBase
          : currentRoute.initialCashBase,
    };

    this.routes[routeIdx] = updatedRoute;
    await safeStorage.setItem(STORAGE_KEYS.ROUTES, JSON.stringify(this.routes));
    this.notify();
    return updatedRoute;
  }

  public async deleteRoute(routeId: string): Promise<void> {
    if (this.routes.length <= 1) {
      throw new Error('La oficina debe mantener al menos 1 ruta activa.');
    }
    const targetRoute = this.routes.find((r) => r.id === routeId);
    if (!targetRoute) return;

    this.routes = this.routes.filter((r) => r.id !== routeId);
    if (targetRoute.collectorId) {
      const usedElsewhere = this.routes.some((r) => r.collectorId === targetRoute.collectorId);
      if (!usedElsewhere) {
        this.users = this.users.filter((u) => u.id !== targetRoute.collectorId);
      }
    }

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.USERS, JSON.stringify(this.users)),
      safeStorage.setItem(STORAGE_KEYS.ROUTES, JSON.stringify(this.routes)),
    ]);
    this.notify();
  }

  public async updateCustomerOrder(orderedCustomerIds: string[]): Promise<void> {
    this.customers = this.customers.map((c) => {
      const idx = orderedCustomerIds.indexOf(c.id);
      return idx >= 0 ? { ...c, orderIndex: idx + 1 } : c;
    });
    await safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify(this.customers));
    this.notify();
  }

  /**
   * Calcula las métricas en tiempo real para el Hero Balance Card, Quick Pills y Gráficos (Figma 7020-3430)
   */
  public getDailyRouteMetrics(todayStr: string, routeIdFilter?: string): DailyRouteMetrics {
    const cacheKey = `${todayStr}::${routeIdFilter || 'ALL'}`;
    const cached = this.metricsCache.get(cacheKey);
    if (cached) {
      return cached;
    }
    return perfMonitor.traceSync(`getDailyRouteMetrics(${cacheKey})`, () => {
    const filterByRoute = Boolean(routeIdFilter && routeIdFilter !== 'ALL');
    const scopedLoans = filterByRoute
      ? this.loans.filter((l) => this.matchesRouteFilter(l.routeId, routeIdFilter!))
      : this.loans;
    const activeLoans = scopedLoans.filter((l) => l.status === 'ACTIVE');
    const activeLoanIds = new Set(activeLoans.map((l) => l.id));
    const scopedLoanIds = new Set(scopedLoans.map((l) => l.id));

    const sessionId = this.activeSession?.id;
    const isCurrentSessionDate = this.activeSession?.date === todayStr;
    const todayPayments = this.payments.filter(
      (p) =>
        p.status === 'COMPLETED' &&
        (!filterByRoute || scopedLoanIds.has(p.loanId)) &&
        (p.createdAt.startsWith(todayStr) || (isCurrentSessionDate && p.sessionId === sessionId))
    );

    // Spec 026: Indexar lo abonado HOY por cuota para calcular la Meta real sin inflarla con cuotas
    // adelantadas en días anteriores, y sin que la Meta desaparezca al cobrar hoy.
    const paidTodayByInstallmentId = new Map<string, number>();
    const loansPaidToday = new Set<string>();
    const loansWithBreakdownToday = new Set<string>();
    for (const p of todayPayments) {
      loansPaidToday.add(p.loanId);
      if (Array.isArray(p.installmentsBreakdown) && p.installmentsBreakdown.length > 0) {
        loansWithBreakdownToday.add(p.loanId);
        for (const item of p.installmentsBreakdown) {
          if (!item?.installmentId) continue;
          const prev = paidTodayByInstallmentId.get(item.installmentId) || 0;
          paidTodayByInstallmentId.set(item.installmentId, prev + Math.max(0, Number(item.amountApplied) || 0));
        }
      }
    }

    // Capital activo en la calle, mora fáctica y meta real del día (sin cuotas pre-pagadas en días anteriores)
    let activeCapitalInStreet = 0;
    let overdueTotalAmount = 0;
    let overdueCustomersCount = 0;
    let expectedTodayFromInstallments = 0;
    let paidTodayOnOverdue = 0;

    // Spec 026: Evaluar Meta sobre créditos activos + créditos que terminaron de pagarse HOY
    // (así, cuando un cliente paga su última cuota hoy y pasa a PAID, la Meta no se encoge a $0).
    const metaTargetLoans = scopedLoans.filter(
      (l) => l.status === 'ACTIVE' || (l.status === 'PAID' && loansPaidToday.has(l.id))
    );

    metaTargetLoans.forEach((loan) => {
      const loanInsts = this.getInstallmentsByLoanId(loan.id);
      const isActive = loan.status === 'ACTIVE';
      for (let k = 0; k < loanInsts.length; k++) {
        const inst = loanInsts[k];
        if (isActive) {
          activeCapitalInStreet += inst.pendingAmount;
        }
        if (inst.dueDate && inst.dueDate < todayStr) {
          const paidTodayOnThis = paidTodayByInstallmentId.get(inst.id) || 0;
          if (paidTodayOnThis > 0) {
            paidTodayOnOverdue += Math.min(inst.paidAmount || 0, paidTodayOnThis);
          }
        }
      }
      if (isActive) {
        const delinq = calculateDelinquencyMetrics(loanInsts, todayStr);
        if (delinq.hasDelinquency) {
          overdueTotalAmount += delinq.overdueAmount;
          overdueCustomersCount += 1;
        }
      }
      const todayInst = loanInsts.find((i) => i.dueDate === todayStr);
      if (todayInst) {
        let paidTodayOnInst = paidTodayByInstallmentId.get(todayInst.id) || 0;
        // Respaldo para pagos históricos sin desglose que saldaron exactamente hoy
        if (
          paidTodayOnInst === 0 &&
          todayInst.pendingAmount === 0 &&
          todayInst.lastPaymentDate === todayStr &&
          loansPaidToday.has(loan.id) &&
          !loansWithBreakdownToday.has(loan.id)
        ) {
          paidTodayOnInst = todayInst.expectedAmount;
        }
        const owedAtStartOfToday = Math.min(
          todayInst.expectedAmount,
          Math.max(0, todayInst.pendingAmount) + paidTodayOnInst
        );
        expectedTodayFromInstallments += owedAtStartOfToday;
      }
    });

    const collectedCashToday = todayPayments
      .filter((p) => p.paymentMethod === 'CASH')
      .reduce((sum, p) => sum + p.amountReceived, 0);

    const collectedDigitalToday = todayPayments
      .filter((p) => p.paymentMethod === 'NEQUI' || p.paymentMethod === 'TRANSFER' || p.paymentMethod === 'OTHER')
      .reduce((sum, p) => sum + p.amountReceived, 0);

    const collectedToday = collectedCashToday + collectedDigitalToday;

    // Spec 026: Meta 100% viva y exacta (cuotas exigibles hoy al inicio del día + mora al inicio del día).
    // Nunca suma cuotas adelantadas en días anteriores ni queda inflada por expectedCollection congelado.
    const expectedDailyGoal = Math.max(0, expectedTodayFromInstallments + overdueTotalAmount + paidTodayOnOverdue);

    const progressRatio = expectedDailyGoal > 0
      ? Math.min(1, Math.max(0, collectedToday / expectedDailyGoal))
      : 0;
    const progressPercentage = expectedDailyGoal > 0
      ? Math.round(progressRatio * 100)
      : 0;

    const scopedCashMovements = filterByRoute
      ? this.cashMovements.filter((cm) => this.matchesRouteFilter(cm.routeId, routeIdFilter!))
      : this.cashMovements;

    // Desembolsos de hoy (préstamos nuevos + renovaciones netas) menos créditos anulados hoy
    const disbursedRawToday = scopedCashMovements
      .filter(
        (cm) =>
          cm.type === 'EXPENSE' &&
          (cm.category === 'LOAN_DISBURSEMENT' || cm.category === 'RENEWAL_DISBURSEMENT') &&
          cm.createdAt.startsWith(todayStr)
      )
      .reduce((sum, cm) => sum + cm.amount, 0);

    const cancelledLoansRefundToday = scopedCashMovements
      .filter(
        (cm) =>
          cm.type === 'INCOME' &&
          cm.category === 'LOAN_CANCELLATION' &&
          cm.createdAt.startsWith(todayStr)
      )
      .reduce((sum, cm) => sum + cm.amount, 0);

    const disbursedToday = Math.max(0, disbursedRawToday - cancelledLoansRefundToday);

    // Desglose de Salidas / Salientes (Préstamos Paridos & Renovaciones, excluyendo migraciones de cartulina física)
    const isMigratedCardLoan = (l: Loan) =>
      Boolean(
        l.notes?.startsWith('Migrado de cartulina física') ||
        l.notes?.startsWith('Migrado de cartulina fisica')
      );
    const todayNewLoans = scopedLoans.filter(
      (l) =>
        l.createdAt.startsWith(todayStr) &&
        !l.previousLoanId &&
        l.status !== 'CANCELLED' &&
        !isMigratedCardLoan(l)
    );
    const todayRenewals = this.renewals.filter(
      (r) => r.createdAt.startsWith(todayStr) && (!filterByRoute || scopedLoanIds.has(r.newLoanId))
    );

    const salidasCount = todayNewLoans.length + todayRenewals.length;
    const salidasCapitalPlaced =
      todayNewLoans.reduce((sum, l) => sum + l.principal, 0) +
      todayRenewals.reduce((sum, r) => sum + r.newPrincipal, 0);

    // Saldo anterior refinanciado / saliente (los $150.000 que van a Salidas y NO al Pleno)
    const salidasRefinancedBalance = todayRenewals.reduce(
      (sum, r) => sum + r.previousBalanceDeducted,
      0
    );

    const salidasNetCashDisbursed =
      todayRenewals.reduce((sum, r) => sum + r.actualCashDisbursed, 0) +
      todayNewLoans.reduce((sum, l) => sum + l.principal, 0);

    // Gastos operativos de ruta (pinchazos, datos, gasolina)
    const expensesToday = scopedCashMovements
      .filter(
        (cm) =>
          cm.type === 'EXPENSE' &&
          cm.category === 'EXPENSE' &&
          cm.createdAt.startsWith(todayStr)
      )
      .reduce((sum, cm) => sum + cm.amount, 0);

    // Retiros de recaudo de la base a oficina (Audio 3)
    const recaudoRetiradoToday = scopedCashMovements
      .filter(
        (cm) =>
          cm.type === 'EXPENSE' &&
          cm.category === 'RECAUDO_OFICINA' &&
          cm.createdAt.startsWith(todayStr)
      )
      .reduce((sum, cm) => sum + cm.amount, 0);

    const capitalInjectedToday = scopedCashMovements
      .filter(
        (cm) =>
          cm.type === 'INCOME' &&
          cm.category === 'CAPITAL_INJECTION' &&
          cm.createdAt.startsWith(todayStr)
      )
      .reduce((sum, cm) => sum + cm.amount, 0);

    const paperworkRetiradoToday = scopedCashMovements
      .filter(
        (cm) =>
          cm.type === 'EXPENSE' &&
          cm.category === 'RETIRO_PAPELERIA' &&
          cm.createdAt.startsWith(todayStr)
      )
      .reduce((sum, cm) => sum + cm.amount, 0);

    // Base disponible en caja de la ruta:
    // Dinero Total fijado a la ruta (Administrativo) - Cartera colocada en calle
    // + Efectivo cobrado hoy - Desembolsos netos en efectivo hoy - Gastos de ruta hoy - Retiros a oficina
    const matchingRoutes = filterByRoute
      ? this.routes.filter((r) => r.id === routeIdFilter)
      : this.routes;

    const hasTargetAdmin = matchingRoutes.some((r) => (r.targetAdministrative || 0) > 0);
    const totalTarget = matchingRoutes.reduce((sum, r) => sum + (r.targetAdministrative || 0), 0);
    const totalTargetCustomers = matchingRoutes.reduce((sum, r) => sum + (r.expectedCustomersCount || 0), 0);
    const totalAssignedCashBase = matchingRoutes.reduce((sum, r) => sum + (r.initialCashBase || 0), 0);

    // =========================================================================
    // CÁLCULO DE BASE EN EFECTIVO Y CAPITAL ADMINISTRATIVO TOTAL
    //
    // Reglas Financieras Inmutables (Ajustadas a Operación Real):
    // 1. Desembolso de un préstamo (ej: préstamo de $200.000 para cobrar $240.000):
    //    - La Base de la oficina/mano RESTA los $200.000 prestados (principal desembolsado en efectivo).
    //    - La Cartera en calle SE MANTIENE en los $240.000 (total a cobrar a los clientes).
    //    - El Administrativo/Patrimonio operativo SUBE los $40.000 de interés/utilidad generada.
    //      (Patrimonio Operativo = Cartera en Calle + Base en Mano/Oficina + Recaudo Digital en Banco).
    // 2. Un pago de cuota ($30.000 en efectivo):
    //    - Se RESTA de la Cartera en calle (disminuye la deuda de los clientes de $240k a $210k).
    //    - Se SUMA a la Base en mano (ingresa dinero físico a la oficina/bolsillo).
    //    - El Administrativo NO CAMBIA (el patrimonio total permanece inmutable).
    // 3. Un pago de cuota ($30.000 por Nequi / Transferencia):
    //    - Se RESTA de la Cartera en calle.
    //    - Se SUMA al Recaudo Digital (banco).
    //    - El Administrativo permanece inmutable.
    // =========================================================================

    // Préstamos válidos colocados en la ruta (activos, cancelados por pago completo y renovados; excluye anulados)
    const validLoans = scopedLoans.filter(
      (l) => l.status === 'ACTIVE' || l.status === 'PAID' || l.status === 'RENEWED' || l.status === 'DEFAULTED'
    );

    const manualBaseCapital = Math.max(0, totalAssignedCashBase || 0);

    const totalCapitalInjectedAllTime = scopedCashMovements
      .filter((cm) => cm.type === 'INCOME' && cm.category === 'CAPITAL_INJECTION')
      .reduce((sum, cm) => sum + cm.amount, 0);

    const totalExpensesAllTime = scopedCashMovements
      .filter((cm) => cm.type === 'EXPENSE' && cm.category === 'EXPENSE')
      .reduce((sum, cm) => sum + cm.amount, 0);

    const totalRecaudoRetiradoAllTime = scopedCashMovements
      .filter((cm) => cm.type === 'EXPENSE' && cm.category === 'RECAUDO_OFICINA')
      .reduce((sum, cm) => sum + cm.amount, 0);

    // =========================================================================
    // CÁLCULO FINANCIERO INMUTABLE DE BASE Y PATRIMONIO OPERATIVO:
    // 1. Cada cuota cobrada (sea de cartulina migrada o de préstamo nuevo):
    //    - Disminuye la Cartera en Calle en el monto cobrado (-C).
    //    - Aumenta la Base en Efectivo en ese mismo monto exacto (+C).
    //    - Mantiene el Capital Administrativo estrictamente intacto (Δ = 0).
    // 2. Ningún cobro posterior en la app puede ser absorbido retroactivamente
    //    por préstamos anteriores.
    // =========================================================================

    // 1. Total exacto cobrado/amortizado de todos los créditos válidos de la ruta
    const totalCollectedFromLoans = validLoans.reduce((sum, l) => {
      const loanInsts = this.getInstallmentsByLoanId(l.id);
      const currentPending =
        l.status === 'ACTIVE' || l.status === 'DEFAULTED'
          ? loanInsts.reduce((s, i) => s + i.pendingAmount, 0)
          : 0;

      const renewalRecord =
        l.status === 'RENEWED'
          ? this.renewals.find((r) => r.previousLoanId === l.id)
          : undefined;

      const collectedFromLoan =
        l.status === 'RENEWED'
          ? Math.max(0, (l.totalAgreed || 0) - (renewalRecord?.previousBalanceDeducted || 0))
          : Math.max(0, (l.totalAgreed || 0) - currentPending);

      return sum + collectedFromLoan;
    }, 0);

    // 2. Pagos completados en la app por crédito (cobros realizados en calle posteriores a la migración)
    const scopedPayments = filterByRoute
      ? this.payments.filter((p) => scopedLoanIds.has(p.loanId))
      : this.payments;

    const inAppPaymentsByLoan = new Map<string, number>();
    scopedPayments.forEach((p) => {
      if (p.status === 'COMPLETED') {
        inAppPaymentsByLoan.set(p.loanId, (inAppPaymentsByLoan.get(p.loanId) || 0) + p.amountReceived);
      }
    });

    // 3. Reconstrucción cronológica del capital desembolsado en préstamos regulares:
    // Incluye los cobros en efectivo realizados en la app ANTES de cada desembolso nuevo
    // (evitando que un préstamo financiado con recaudo infle la Base y el Administrativo),
    // sin permitir jamás que cobros POSTERIORES sean absorbidos retroactivamente.
    const toComparableTimestamp = (raw: string | undefined, defaultTime: string): string => {
      if (!raw) return `0000-00-00T${defaultTime}`;
      const trimmed = raw.trim();
      const match = trimmed.match(
        /^(\d{4}-\d{2}-\d{2})(?:[T\s](\d{1,2}):(\d{2})(?::(\d{2}))?(?:\s*([ap])\.?\s*m\.?)?)?/i
      );
      if (!match) return `0000-00-00T${defaultTime}`;
      const datePart = match[1];
      if (!match[2]) return `${datePart}T${defaultTime}`;
      let hour = parseInt(match[2], 10);
      const meridiem = match[5]?.toLowerCase();
      if (meridiem === 'p' && hour < 12) hour += 12;
      else if (meridiem === 'a' && hour === 12) hour = 0;
      else if (hour === 24) hour = 0;
      const hh = String(hour).padStart(2, '0');
      const mm = match[3].padStart(2, '0');
      const ss = (match[4] || '00').padStart(2, '0');
      return `${datePart}T${hh}:${mm}:${ss}`;
    };

    const disbursementTsByLoanId = new Map<string, string>();
    scopedCashMovements.forEach((cm) => {
      if (cm.type === 'EXPENSE' && cm.category === 'LOAN_DISBURSEMENT' && cm.referenceId) {
        const ts = toComparableTimestamp(cm.createdAt, '23:59:59');
        const prev = disbursementTsByLoanId.get(cm.referenceId);
        if (!prev || ts < prev) {
          disbursementTsByLoanId.set(cm.referenceId, ts);
        }
      }
    });

    const sortedInAppCashPayments = scopedPayments
      .filter((p) => p.status === 'COMPLETED' && p.paymentMethod === 'CASH')
      .map((p) => ({
        loanId: p.loanId,
        amount: p.amountReceived,
        ts: toComparableTimestamp(p.createdAt, '00:00:00'),
      }))
      .sort((a, b) => a.ts.localeCompare(b.ts));

    const chronologicalLoans = [...validLoans]
      .reverse()
      .map((l, orderIdx) => ({
        loan: l,
        orderIdx,
        isMigrated: isMigratedCardLoan(l),
        ts:
          disbursementTsByLoanId.get(l.id) ||
          toComparableTimestamp(l.createdAt, isMigratedCardLoan(l) ? '00:00:00' : '23:59:59'),
      }))
      .sort((a, b) => {
        const dateCmp = a.ts.slice(0, 10).localeCompare(b.ts.slice(0, 10));
        if (dateCmp !== 0) return dateCmp;
        if (a.isMigrated !== b.isMigrated) return a.isMigrated ? -1 : 1;
        const tsCmp = a.ts.localeCompare(b.ts);
        if (tsCmp !== 0) return tsCmp;
        return a.orderIdx - b.orderIdx;
      });

    let runningBaselineCash = manualBaseCapital + totalCapitalInjectedAllTime;
    let fixedHistoricalCapitalDisbursed = 0;
    let regularCapitalOutToday = 0;
    const consumedPayments = new Array<boolean>(sortedInAppCashPayments.length).fill(false);

    for (let idx = 0; idx < chronologicalLoans.length; idx++) {
      const { loan: l, isMigrated, ts: loanTs } = chronologicalLoans[idx];
      const loanInsts = this.getInstallmentsByLoanId(l.id);
      const currentPending =
        l.status === 'ACTIVE' || l.status === 'DEFAULTED'
          ? loanInsts.reduce((s, i) => s + i.pendingAmount, 0)
          : 0;

      const renewalRecord =
        l.status === 'RENEWED'
          ? this.renewals.find((r) => r.previousLoanId === l.id)
          : undefined;

      const totalCollected =
        l.status === 'RENEWED'
          ? Math.max(0, (l.totalAgreed || 0) - (renewalRecord?.previousBalanceDeducted || 0))
          : Math.max(0, (l.totalAgreed || 0) - currentPending);

      // Cobro base previo a los pagos registrados en la app
      const inAppOnThisLoan = inAppPaymentsByLoan.get(l.id) || 0;
      const initialCollected = Math.max(0, totalCollected - inAppOnThisLoan);

      if (isMigrated) {
        runningBaselineCash += initialCollected;
      } else if (l.previousLoanId) {
        // Las renovaciones se descuentan de forma aislada fuera del tope histórico
        // para garantizar que Base baje exactamente (newPrincipal - previousBalanceDeducted)
        runningBaselineCash += initialCollected;
      } else {
        // Incorporar al efectivo disponible los cobros en efectivo realizados en la app
        // antes o en el momento de otorgar este crédito (excluyendo abonos del mismo crédito)
        for (let pIdx = 0; pIdx < sortedInAppCashPayments.length; pIdx++) {
          const pay = sortedInAppCashPayments[pIdx];
          if (pay.ts > loanTs) break;
          if (consumedPayments[pIdx] || pay.loanId === l.id) continue;
          runningBaselineCash += pay.amount;
          consumedPayments[pIdx] = true;
        }

        const hasRecordedDisbursement = disbursementTsByLoanId.has(l.id);
        const deducted = hasRecordedDisbursement
          ? l.principal
          : Math.min(Math.max(0, runningBaselineCash), l.principal);
        fixedHistoricalCapitalDisbursed += deducted;
        if (l.createdAt.startsWith(todayStr)) {
          regularCapitalOutToday += deducted;
        }
        runningBaselineCash -= deducted;
        runningBaselineCash += initialCollected;
      }
    }

    // 4. Capital total desembolsado en préstamos
    // El bucle histórico anterior contabiliza préstamos regulares; las renovaciones válidas
    // se suman aparte por su desembolso total de base (efectivo neto + papelería = P_nuevo - S_ant).
    const validLoanIds = new Set(validLoans.map((l) => l.id));
    const totalRenewalCapitalOut = this.renewals
      .filter((r) => validLoanIds.has(r.newLoanId))
      .reduce((sum, r) => sum + Math.max(0, r.newPrincipal - r.previousBalanceDeducted), 0);
    const renewalCapitalOutToday = this.renewals
      .filter((r) => validLoanIds.has(r.newLoanId) && r.createdAt.startsWith(todayStr))
      .reduce((sum, r) => sum + Math.max(0, r.newPrincipal - r.previousBalanceDeducted), 0);
    const capitalOutToday = regularCapitalOutToday + renewalCapitalOutToday;

    const totalCapitalOut = fixedHistoricalCapitalDisbursed + totalRenewalCapitalOut;

    // 5. Base en mano disponible:
    // Base Inicial + TODO lo cobrado acumulado - Capital desembolsado - Gastos - Retiros - Recaudo digital de hoy
    // Preserve the ledger even when negative; clamping it would invent assets after renewal.
    const cashAvailableInHand =
      manualBaseCapital +
      totalCapitalInjectedAllTime +
      totalCollectedFromLoans -
      totalCapitalOut -
      totalExpensesAllTime -
      totalRecaudoRetiradoAllTime -
      collectedDigitalToday;

    // Administrativo / Patrimonio operativo total:
    // Siempre cumple la identidad contable exacta (la papelería NUNCA infla el Administrativo):
    // Administrativo = Cartera en Calle + Efectivo Base + Recaudo Digital
    const totalAdministrativeCapital = Math.max(
      0,
      activeCapitalInStreet + cashAvailableInHand + collectedDigitalToday
    );

    // Papelería disponible en caja (físicamente dentro de Base en oficina, sin inflar el Administrativo)
    const paperworkAvailableBalance = this.getPaperworkAvailableBalance(
      filterByRoute ? routeIdFilter : undefined
    );
    const paperworkGeneratedToday =
      todayNewLoans.reduce((sum, l) => sum + this.getPaperworkFeeForLoan(l), 0) +
      todayRenewals
        .filter((r) => validLoanIds.has(r.newLoanId))
        .reduce((sum, r) => sum + Math.max(0, r.paperworkDeducted || 0), 0);
    const totalOfficeBaseWithPaperwork =
      cashAvailableInHand + collectedDigitalToday + paperworkAvailableBalance;
    // Base de inicio automática del día (SOLO efectivo base, dejando la papelería aparte):
    // Saldo de efectivo base con el que amaneció la ruta hoy + inyecciones de capital de hoy.
    // Los recaudos ya están en el saldo. Solo trasladar ajustes de cierres anteriores de esta ruta.
    const priorAdjustments = this.settlements.reduce((sum, st) =>
      st.status === 'SETTLED' && st.date < todayStr &&
      (!filterByRoute || st.routeId === routeIdFilter)
        ? sum + (st.openingAdjustment ?? 0)
        : sum, 0);
    const autoOpeningRouteBase = Math.max(
      0,
      cashAvailableInHand -
        collectedCashToday +
        capitalOutToday +
        expensesToday +
        recaudoRetiradoToday + priorAdjustments
    );
    const manualOpeningBase = this.getManualSessionOpeningBase(
      todayStr,
      filterByRoute ? routeIdFilter : undefined
    );
    const openingRouteBase =
      manualOpeningBase !== null ? manualOpeningBase : autoOpeningRouteBase;

    const visitedCustomerIds = new Set(todayPayments.map((p) => p.customerId));

    const computedMetrics: DailyRouteMetrics = {
      plenoCollected: collectedToday,
      collectedToday,
      expectedDailyGoal,
      progressRatio,
      progressPercentage,
      activeCapitalInStreet,
      overdueTotalAmount,
      overdueCustomersCount,
      collectedCashToday,
      collectedDigitalToday,
      disbursedToday,
      expensesToday,
      recaudoRetiradoToday,
      capitalInjectedToday,
      paperworkRetiradoToday,
      paperworkGeneratedToday,
      paperworkAvailableBalance,
      totalOfficeBaseWithPaperwork,
      autoOpeningRouteBase,
      openingRouteBase,
      cashAvailableInHand,
      totalAdministrativeCapital,
      visitedCustomersCount: visitedCustomerIds.size,
      expectedCustomersCount: activeLoans.length,
      routeTargetCustomers: totalTargetCustomers,

      // Desglose de Salidas / Salientes
      salidasCount,
      salidasCapitalPlaced,
      salidasRefinancedBalance,
      salidasNetCashDisbursed,
    };
    this.metricsCache.set(cacheKey, computedMetrics);
    return computedMetrics;
    });
  }

  /**
   * Métricas consolidadas de toda la oficina ("Todas las Rutas"):
   * Cuando existen 2 o más rutas activas (que pueden operar en jornadas distintas, ej. una en lunes
   * y otra recién creada en domingo), evalúa cada ruta sobre su propia jornada operativa activa
   * y agrega los totales exactos para que `Cobrado hoy`, `Meta`, `Cartera`, `Base` y `Patrimonio`
   * nunca se distorsionen ni caigan a `$0`.
   */
  public getConsolidatedActiveMetrics(
    fallbackTodayStr: string = getLocalTodayStr()
  ): DailyRouteMetrics {
    const activeRoutes = this.routes.filter((r) => r.isActive !== false);
    if (activeRoutes.length <= 1) {
      const singleId = activeRoutes[0]?.id;
      const singleDate = singleId
        ? this.getOperatingDateForRoute(singleId, fallbackTodayStr)
        : fallbackTodayStr;
      return this.getDailyRouteMetrics(singleDate, singleId);
    }

    let collectedToday = 0;
    let expectedDailyGoal = 0;
    let activeCapitalInStreet = 0;
    let overdueTotalAmount = 0;
    let overdueCustomersCount = 0;
    let collectedCashToday = 0;
    let collectedDigitalToday = 0;
    let disbursedToday = 0;
    let expensesToday = 0;
    let recaudoRetiradoToday = 0;
    let capitalInjectedToday = 0;
    let paperworkRetiradoToday = 0;
    let paperworkGeneratedToday = 0;
    let paperworkAvailableBalance = 0;
    let autoOpeningRouteBase = 0;
    let openingRouteBase = 0;
    let cashAvailableInHand = 0;
    let visitedCustomersCount = 0;
    let expectedCustomersCount = 0;
    let routeTargetCustomers = 0;
    let salidasCount = 0;
    let salidasCapitalPlaced = 0;
    let salidasRefinancedBalance = 0;
    let salidasNetCashDisbursed = 0;

    for (const rt of activeRoutes) {
      const rtDate = this.getOperatingDateForRoute(rt.id, fallbackTodayStr);
      const rm = this.getDailyRouteMetrics(rtDate, rt.id);
      collectedToday += rm.collectedToday || 0;
      expectedDailyGoal += rm.expectedDailyGoal || 0;
      activeCapitalInStreet += rm.activeCapitalInStreet || 0;
      overdueTotalAmount += rm.overdueTotalAmount || 0;
      overdueCustomersCount += rm.overdueCustomersCount || 0;
      collectedCashToday += rm.collectedCashToday || 0;
      collectedDigitalToday += rm.collectedDigitalToday || 0;
      disbursedToday += rm.disbursedToday || 0;
      expensesToday += rm.expensesToday || 0;
      recaudoRetiradoToday += rm.recaudoRetiradoToday || 0;
      capitalInjectedToday += rm.capitalInjectedToday || 0;
      paperworkRetiradoToday += rm.paperworkRetiradoToday || 0;
      paperworkGeneratedToday += rm.paperworkGeneratedToday || 0;
      paperworkAvailableBalance += rm.paperworkAvailableBalance || 0;
      autoOpeningRouteBase += rm.autoOpeningRouteBase || 0;
      openingRouteBase += rm.openingRouteBase || 0;
      cashAvailableInHand += rm.cashAvailableInHand || 0;
      visitedCustomersCount += rm.visitedCustomersCount || 0;
      expectedCustomersCount += rm.expectedCustomersCount || 0;
      routeTargetCustomers += rm.routeTargetCustomers || 0;
      salidasCount += rm.salidasCount || 0;
      salidasCapitalPlaced += rm.salidasCapitalPlaced || 0;
      salidasRefinancedBalance += rm.salidasRefinancedBalance || 0;
      salidasNetCashDisbursed += rm.salidasNetCashDisbursed || 0;
    }

    const totalAdministrativeCapital = Math.max(
      0,
      activeCapitalInStreet + cashAvailableInHand + collectedDigitalToday
    );
    const totalOfficeBaseWithPaperwork =
      cashAvailableInHand + collectedDigitalToday + paperworkAvailableBalance;
    const progressRatio =
      expectedDailyGoal > 0 ? Math.min(1, Math.max(0, collectedToday / expectedDailyGoal)) : 0;
    const progressPercentage = Math.round(progressRatio * 100);

    return {
      plenoCollected: collectedToday,
      collectedToday,
      expectedDailyGoal,
      progressRatio,
      progressPercentage,
      activeCapitalInStreet,
      overdueTotalAmount,
      overdueCustomersCount,
      collectedCashToday,
      collectedDigitalToday,
      disbursedToday,
      expensesToday,
      recaudoRetiradoToday,
      capitalInjectedToday,
      paperworkRetiradoToday,
      paperworkGeneratedToday,
      paperworkAvailableBalance,
      totalOfficeBaseWithPaperwork,
      autoOpeningRouteBase,
      openingRouteBase,
      cashAvailableInHand,
      totalAdministrativeCapital,
      visitedCustomersCount,
      expectedCustomersCount,
      routeTargetCustomers,
      salidasCount,
      salidasCapitalPlaced,
      salidasRefinancedBalance,
      salidasNetCashDisbursed,
    };
  }

  /**
   * Calcula el monto total cobrado y la cantidad de abonos COMPLETED para el período seleccionado
   * en el Resumen del Dashboard Administrador (paridad exacta con `TodayCollectionsService.getCollectedAmountForPeriod`).
   */
  public getCollectedSummaryForPeriod(
    period: 'TODAY' | 'YESTERDAY' | 'WEEK' | 'MONTH' | 'ALL',
    referenceDateStr: string = getLocalTodayStr(),
    routeIdFilter?: string
  ): { amount: number; count: number } {
    const filterByRoute = Boolean(routeIdFilter && routeIdFilter !== 'ALL');
    const loanRouteById = new Map<string, string>();
    for (const l of this.loans) {
      loanRouteById.set(l.id, l.routeId || '');
    }

    if (period === 'TODAY') {
      if (!filterByRoute) {
        const activeRoutes = this.routes.filter((r) => r.isActive !== false);
        if (activeRoutes.length > 1) {
          const opDateByRoute = new Map<string, string>();
          for (const rt of activeRoutes) {
            opDateByRoute.set(rt.id, this.getOperatingDateForRoute(rt.id, referenceDateStr));
          }
          const fallbackRouteId = this.routes[0]?.id || '';
          let amount = 0;
          let count = 0;
          for (const p of this.payments) {
            if (p.status !== 'COMPLETED') continue;
            const rId = loanRouteById.get(p.loanId) || fallbackRouteId;
            const targetDate = opDateByRoute.get(rId) || referenceDateStr;
            if ((p.createdAt || '').startsWith(targetDate)) {
              amount += p.amountReceived || 0;
              count += 1;
            }
          }
          return { amount, count };
        }
      }
      const targetDate = filterByRoute
        ? this.getOperatingDateForRoute(routeIdFilter!, referenceDateStr)
        : referenceDateStr;
      let amount = 0;
      let count = 0;
      for (const p of this.payments) {
        if (p.status !== 'COMPLETED') continue;
        if (filterByRoute && !this.matchesRouteFilter(loanRouteById.get(p.loanId), routeIdFilter!)) {
          continue;
        }
        if ((p.createdAt || '').startsWith(targetDate)) {
          amount += p.amountReceived || 0;
          count += 1;
        }
      }
      return { amount, count };
    }

    let startInclusive: string | null = null;
    let endInclusive: string | null = null;
    if (period === 'YESTERDAY') {
      const y = addDaysToDate(referenceDateStr, -1);
      startInclusive = y;
      endInclusive = y;
    } else if (period === 'WEEK') {
      startInclusive = addDaysToDate(referenceDateStr, -6);
      endInclusive = referenceDateStr;
    } else if (period === 'MONTH') {
      startInclusive = `${referenceDateStr.slice(0, 7)}-01`;
      endInclusive = referenceDateStr;
    }

    let amount = 0;
    let count = 0;
    for (const p of this.payments) {
      if (p.status !== 'COMPLETED') continue;
      if (filterByRoute && !this.matchesRouteFilter(loanRouteById.get(p.loanId), routeIdFilter!)) {
        continue;
      }
      if (startInclusive && endInclusive) {
        const payDate = (p.createdAt || '').slice(0, 10);
        if (!/^\d{4}-\d{2}-\d{2}$/.test(payDate)) continue;
        if (payDate < startInclusive || payDate > endInclusive) continue;
      }
      amount += p.amountReceived || 0;
      count += 1;
    }
    return { amount, count };
  }

  /**
   * Cuenta las rutas activas (en alcance) cuya jornada operativa abierta tiene movimientos
   * sin liquidar todavía (cobros, desembolsos o gastos/retiros).
   */
  public getPendingSettlementsSummary(
    fallbackTodayStr: string = getLocalTodayStr(),
    routeIdFilter?: string
  ): {
    pendingRoutesCount: number;
    pastOpenRoutesCount: number;
    totalRoutesInScope: number;
    pendingRouteNames: string[];
  } {
    const calendarToday = getLocalTodayStr();
    const filterByRoute = Boolean(routeIdFilter && routeIdFilter !== 'ALL');
    const activeRoutes = this.routes.filter(
      (r) => r.isActive !== false && (!filterByRoute || r.id === routeIdFilter)
    );
    let pendingRoutesCount = 0;
    let pastOpenRoutesCount = 0;
    const pendingRouteNames: string[] = [];

    for (const rt of activeRoutes) {
      const rtDate = this.getOperatingDateForRoute(rt.id, fallbackTodayStr);
      if (this.hasSettledRouteDate(rt.id, rtDate)) continue;
      const hasActivity = this.hasUnsettledActivityOnDate(rtDate, rt.id);
      if (hasActivity) {
        pendingRoutesCount += 1;
        pendingRouteNames.push(rt.name);
        if (rtDate < calendarToday) {
          pastOpenRoutesCount += 1;
        }
      }
    }

    return {
      pendingRoutesCount,
      pastOpenRoutesCount,
      totalRoutesInScope: activeRoutes.length,
      pendingRouteNames,
    };
  }

  // --- MUTACIONES OPERATIVAS Y FINANCIERAS ---

  /**
   * Registrar Pago (Flujo rápido de cobro con idempotencia estricta)
   */
  public async recordPayment(params: {
    loanId: string;
    amountReceived: number;
    paymentMethod: PaymentMethod;
    collectorId: string;
    todayStr: string;
    notes?: string;
    idempotencyKey?: string;
  }): Promise<{ payment: Payment; updatedLoan: Loan }> {
    const loan = this.loans.find((l) => l.id === params.loanId);
    if (!loan) throw new Error('Crédito no encontrado');

    // Inmutabilidad de cierres contables: No permitir registrar pagos en días ya liquidados/cerrados
    const isDaySettled = this.settlements.some(
      (s) =>
        s.routeId === loan.routeId &&
        s.date === params.todayStr &&
        s.status === 'SETTLED'
    );
    if (isDaySettled) {
      throw new Error(
        `El cuadre de la ruta para el día ${params.todayStr} ya fue cerrado y liquidado. Por seguridad contable, los cierres son inmutables y no permiten registrar nuevos abonos.`
      );
    }

    const idempotencyKey =
      params.idempotencyKey || `idem-${Date.now()}-${params.loanId}-${params.amountReceived}`;

    // Verificación de idempotencia offline-first
    const existingPayment = this.payments.find((p) => p.idempotencyKey === idempotencyKey);
    if (existingPayment) {
      return { payment: existingPayment, updatedLoan: loan };
    }

    const currentInstallments = this.installments
      .filter((i) => i.loanId === loan.id)
      .sort((a, b) => a.installmentNumber - b.installmentNumber);

    const totalPending = currentInstallments.reduce((sum, i) => sum + i.pendingAmount, 0);
    if (params.amountReceived > totalPending) {
      throw new Error('El monto ingresado supera el saldo total pendiente del crédito');
    }

    if (this.officeConfig.allowPartialPayments === false) {
      const nextPendingInst = currentInstallments.find((i) => i.pendingAmount > 0);
      const minRequired = Math.min(
        totalPending,
        nextPendingInst ? nextPendingInst.pendingAmount : loan.installmentAmount
      );
      if (params.amountReceived < minRequired) {
        throw new Error(
          `Los abonos parciales están deshabilitados por política de oficina. El monto mínimo a recaudar es $${minRequired.toLocaleString('es-CO')}.`
        );
      }
    }

    const paymentId = `pay-${Date.now()}-${Math.random().toString(36).substring(2, 7)}`;
    const sessionId = this.activeSession?.id || 'session-default';

    // Aplicar lógica matemática de negocio
    const result = applyPaymentToLoan({
      loan,
      currentInstallments,
      amountReceived: params.amountReceived,
      paymentMethod: params.paymentMethod,
      collectorId: params.collectorId,
      sessionId,
      todayStr: params.todayStr,
      paymentId,
      idempotencyKey,
      notes: params.notes,
    });

    // Actualizar estado en memoria
    this.loans = this.loans.map((l) => (l.id === loan.id ? result.updatedLoan : l));
    const updatedIds = new Set(result.updatedInstallments.map((i) => i.id));
    this.installments = this.installments.map((i) =>
      updatedIds.has(i.id) ? result.updatedInstallments.find((ui) => ui.id === i.id)! : i
    );
    this.payments.unshift(result.payment);

    // Si hay promesa pendiente para este crédito hoy, marcarla como CUMPLIDA
    this.promises = this.promises.map((pr) =>
      pr.loanId === loan.id && pr.status === 'PENDIENTE'
        ? { ...pr, status: 'CUMPLIDA', updatedAt: params.todayStr }
        : pr
    );

    // Si la jornada está abierta, actualizar montos
    if (this.activeSession && this.activeSession.status === 'OPEN') {
      this.activeSession = {
        ...this.activeSession,
        collectedAmount: this.activeSession.collectedAmount + params.amountReceived,
        visitedCustomersCount: this.activeSession.visitedCustomersCount + 1,
      };
    }

    // Registrar movimiento de caja
    const cashMov: CashMovement = {
      id: `cm-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
      routeId: loan.routeId,
      collectorId: params.collectorId,
      sessionId,
      type: 'INCOME',
      category: 'COLLECTION',
      amount: params.amountReceived,
      referenceId: result.payment.id,
      description: `Cobro crédito ${loan.loanNumber} (${params.paymentMethod})`,
      createdAt: `${params.todayStr} ${new Date().toLocaleTimeString('es-CO', { hour12: false, timeZone: 'America/Bogota' })}`,
    };
    this.cashMovements.unshift(cashMov);

    // Registrar auditoría
    const audit: AuditLog = {
      id: `audit-${Date.now()}`,
      userId: params.collectorId,
      timestamp: new Date().toISOString(),
      entity: 'PAYMENT',
      entityId: result.payment.id,
      action: 'CREATE',
      newValue: JSON.stringify(result.payment),
    };
    this.auditLogs.unshift(audit);

    // Persistir en disco
    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
      safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
      safeStorage.setItem(STORAGE_KEYS.PAYMENTS, JSON.stringify(this.payments)),
      safeStorage.setItem(STORAGE_KEYS.PROMISES, JSON.stringify(this.promises)),
      safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession)),
      safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements)),
      safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
    ]);

    this.notify();
    return { payment: result.payment, updatedLoan: result.updatedLoan };
  }

  /**
   * Crear Nuevo Cliente desde la Ruta Móvil (Quick Action Pill: + Nuevo Cliente)
   */
  public async createCustomer(params: {
    fullName: string;
    documentNumber: string;
    phone: string;
    whatsappPhone?: string;
    address: string;
    neighborhood: string;
    city?: string;
    occupation?: string;
    businessName?: string;
    referenceName?: string;
    referenceRelationship?: string;
    referencePhone?: string;
    routeId?: string;
    collectorId?: string;
    orderIndex?: number;
    photoUri?: string;
    videoUri?: string;
    mediaType?: 'PHOTO' | 'VIDEO' | 'NONE';
    todayStr: string;
  }): Promise<Customer> {
    if (!params.fullName.trim() || !params.documentNumber.trim()) {
      throw new Error('El nombre completo y la cédula son obligatorios');
    }
    const fallbackRouteId = this.routes[0]?.id || '';
    const effectiveRouteId = params.routeId || fallbackRouteId;
    const normalizedDoc = params.documentNumber.trim().replace(/\s+/g, '').toUpperCase();
    const duplicate = this.customers.find((c) => {
      const existingRouteId = c.routeId || fallbackRouteId;
      return (
        existingRouteId === effectiveRouteId &&
        c.documentNumber.trim().replace(/\s+/g, '').toUpperCase() === normalizedDoc
      );
    });
    if (duplicate) {
      throw new Error(
        `Ya existe un cliente registrado en esta ruta con la cédula ${params.documentNumber}`
      );
    }

    const routeObj = this.routes.find((r) => r.id === effectiveRouteId);
    const effectiveCollectorId =
      params.collectorId ||
      routeObj?.collectorId ||
      this.users.find((u) => u.role === 'COBRADOR')?.id ||
      '';
    const existingRouteCustomersCount = this.customers.filter((c) => c.routeId === effectiveRouteId).length;
    const effectiveOrderIndex =
      params.orderIndex !== undefined && params.orderIndex > 0
        ? params.orderIndex
        : existingRouteCustomersCount + 1;

    const customerId = `cust-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
    const newCustomer: Customer = {
      id: customerId,
      fullName: params.fullName.trim(),
      documentNumber: params.documentNumber.trim(),
      phone: params.phone.trim() || '3000000000',
      whatsappPhone: params.whatsappPhone?.trim() || params.phone.trim() || '3000000000',
      address: params.address.trim() || 'Dirección pendiente',
      neighborhood: params.neighborhood.trim() || 'Centro',
      city: params.city?.trim() || 'Barranquilla',
      occupation: params.occupation?.trim() || 'Comerciante',
      businessName: params.businessName?.trim() || undefined,
      routeId: effectiveRouteId,
      assignedCollectorId: effectiveCollectorId,
      orderIndex: effectiveOrderIndex,
      status: 'ACTIVE',
      references: params.referenceName?.trim()
        ? [
            {
              id: `ref-${Date.now()}`,
              fullName: params.referenceName.trim(),
              relationship: params.referenceRelationship?.trim() || 'Familiar',
              phone: params.referencePhone?.trim() || '',
            },
          ]
        : [],
      createdAt: params.todayStr,
      updatedAt: params.todayStr,
    };

    this.customers.unshift(newCustomer);

    const audit: AuditLog = {
      id: `audit-${Date.now()}`,
      userId: newCustomer.assignedCollectorId,
      timestamp: new Date().toISOString(),
      entity: 'CUSTOMER',
      entityId: newCustomer.id,
      action: 'CREATE',
      newValue: JSON.stringify(newCustomer),
    };
    this.auditLogs.unshift(audit);

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify(this.customers)),
      safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
    ]);

    this.notify();
    return newCustomer;
  }

  /**
   * Calcula el siguiente consecutivo de crédito de forma estrictamente monotónica,
   * evitando duplicar códigos (#00151) después de anulaciones o eliminaciones.
   */
  private getNextLoanNumber(): string {
    let maxNum = 100 + this.loans.length;
    for (const l of this.loans) {
      const match = String(l.loanNumber || '').match(/(\d+)/);
      if (match) {
        const parsed = parseInt(match[1], 10);
        if (Number.isFinite(parsed) && parsed > maxNum) {
          maxNum = parsed;
        }
      }
    }
    return `#${String(maxNum + 1).padStart(5, '0')}`;
  }

  /**
   * Evalúa si un cliente posee historial financiero consolidado (créditos pagados/renovados,
   * cartulina migrada con abonos previos o pagos completados) que jamás debe borrarse
   * físicamente porque destruiría el efectivo ya cobrado en Base en oficina y cierres diarios.
   */
  public hasCustomerHistoricalFinancials(customerId: string): {
    hasHistory: boolean;
    paidLoansCount: number;
    completedPaymentsCount: number;
    renewalsCount: number;
    activeLoansWithPaymentsCount: number;
  } {
    const customerLoans = this.loans.filter((l) => l.customerId === customerId);
    const customerLoanIds = new Set(customerLoans.map((l) => l.id));

    const isMigratedLoan = (l: Loan) =>
      Boolean(
        l.notes?.startsWith('Migrado de cartulina física') ||
          l.notes?.startsWith('Migrado de cartulina fisica')
      );

    let paidLoansCount = 0;
    let activeLoansWithPaymentsCount = 0;

    for (const loan of customerLoans) {
      const loanCompletedPayments = this.payments.filter(
        (p) => p.loanId === loan.id && p.status === 'COMPLETED'
      );
      const loanInsts = this.installments.filter((i) => i.loanId === loan.id);
      const hasMigratedPaperPaid =
        isMigratedLoan(loan) && loanInsts.some((i) => (i.paidAmount || 0) > 0);

      if (loan.status === 'PAID' || loan.status === 'RENEWED' || hasMigratedPaperPaid) {
        paidLoansCount++;
      }

      if (
        (loan.status === 'ACTIVE' || loan.status === 'DEFAULTED') &&
        (loanCompletedPayments.length > 0 || hasMigratedPaperPaid || Boolean(loan.previousLoanId))
      ) {
        activeLoansWithPaymentsCount++;
      }
    }

    const completedPaymentsCount = this.payments.filter(
      (p) =>
        p.status === 'COMPLETED' &&
        (p.customerId === customerId || customerLoanIds.has(p.loanId))
    ).length;

    const renewalsCount = this.renewals.filter(
      (r) =>
        r.customerId === customerId ||
        customerLoanIds.has(r.previousLoanId) ||
        customerLoanIds.has(r.newLoanId)
    ).length;

    return {
      hasHistory: paidLoansCount > 0 || completedPaymentsCount > 0 || renewalsCount > 0,
      paidLoansCount,
      completedPaymentsCount,
      renewalsCount,
      activeLoansWithPaymentsCount,
    };
  }

  /**
   * Eliminar o Archivar Cliente del Directorio y la Ruta.
   *
   * Regla contable inmutable:
   * - Si el cliente tiene historial financiero consolidado (créditos pagados/renovados,
   *   cartulinas migradas cobradas o pagos aplicados), JAMÁS se borra físicamente su historial:
   *   se archiva como `INACTIVE` y se anulan únicamente créditos activos sin abonos,
   *   preservando intacta la Base en oficina y los cierres diarios cerrados.
   * - Si es un cliente nuevo sin historial consolidado ni abonos, se elimina por completo
   *   y se devuelve el 100% del desembolso a la Base en oficina.
   */
  public async deleteCustomer(
    customerId: string,
    force: boolean = true,
    adminPassword?: string,
    callerRole?: UserRole
  ): Promise<{
    success: boolean;
    message: string;
    mode?: 'ARCHIVED_HISTORY_PRESERVED' | 'HARD_DELETED';
    cancelledLoanIds?: string[];
  }> {
    if (
      callerRole &&
      callerRole !== 'ADMIN' &&
      callerRole !== 'SUPER_ADMIN' &&
      callerRole !== 'SUPERVISOR'
    ) {
      throw new Error('Solo el Administrador puede eliminar clientes.');
    }
    const customerIndex = this.customers.findIndex((c) => c.id === customerId);
    if (customerIndex === -1) {
      throw new Error('El cliente no fue encontrado en el sistema.');
    }
    const customer = this.customers[customerIndex];
    const historyCheck = this.hasCustomerHistoricalFinancials(customerId);
    const customerLoans = this.loans.filter((l) => l.customerId === customerId);
    const activeLoans = customerLoans.filter(
      (l) => l.status === 'ACTIVE' || l.status === 'DEFAULTED'
    );

    if (historyCheck.hasHistory) {
      if (historyCheck.activeLoansWithPaymentsCount > 0) {
        throw new Error(
          'Este cliente tiene un crédito activo con abonos o renovación registrada. Anule/reverse primero los abonos del crédito activo antes de archivar al cliente.'
        );
      }

      const todayStr = this.activeSession?.date || getLocalTodayStr();
      const actorUserId =
        this.users.find((u) => u.role === 'ADMIN' || u.role === 'SUPER_ADMIN')?.id ||
        customer.assignedCollectorId ||
        'usr-adm-1';
      const cancelledLoanIds: string[] = [];

      // Anular limpiamente únicamente créditos activos sin abonos, reintegrando su desembolso exacto
      for (const activeLoan of activeLoans) {
        await this.cancelLoan({
          loanId: activeLoan.id,
          reason: `Anulación automática al archivar cliente ${customer.fullName}`,
          userRole: callerRole || 'ADMIN',
          userId: actorUserId,
          todayStr,
        });
        cancelledLoanIds.push(activeLoan.id);
      }

      const nowIso = new Date().toISOString();
      const archivedCustomer: Customer = {
        ...customer,
        status: 'INACTIVE',
        updatedAt: nowIso,
      };
      const latestIdx = this.customers.findIndex((c) => c.id === customerId);
      if (latestIdx !== -1) {
        this.customers[latestIdx] = archivedCustomer;
      }

      // Depurar únicamente promesas y visitas pendientes; conservar intactos pagos, créditos pagados y movimientos históricos
      this.promises = this.promises.filter((pr) => pr.customerId !== customerId);
      this.nonPaymentVisits = this.nonPaymentVisits.filter((np) => np.customerId !== customerId);

      const archiveAudit: AuditLog = {
        id: `audit-${Date.now()}-arch`,
        userId: actorUserId,
        timestamp: nowIso,
        entity: 'CUSTOMER',
        entityId: customer.id,
        action: 'UPDATE',
        previousValue: JSON.stringify({ status: customer.status }),
        newValue: JSON.stringify({ status: 'INACTIVE', cancelledLoanIds }),
        reason: `Baja lógica de cliente ${customer.fullName} preservando historial financiero (${historyCheck.paidLoansCount} crédito(s) histórico(s), ${historyCheck.completedPaymentsCount} abono(s) protegido(s)).`,
      };
      this.auditLogs.unshift(archiveAudit);

      await Promise.all([
        safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify(this.customers)),
        safeStorage.setItem(STORAGE_KEYS.PROMISES, JSON.stringify(this.promises)),
        safeStorage.setItem(STORAGE_KEYS.NON_PAYMENT_VISITS, JSON.stringify(this.nonPaymentVisits)),
        safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
      ]);

      this.notify();
      const extraLoanMsg =
        cancelledLoanIds.length > 0
          ? ` Se anuló ${cancelledLoanIds.length} crédito(s) sin abonos devolviendo su desembolso a la Base.`
          : '';
      return {
        success: true,
        mode: 'ARCHIVED_HISTORY_PRESERVED',
        cancelledLoanIds,
        message: `Cliente ${customer.fullName} archivado.${extraLoanMsg} Su historial pagado y tu Base en oficina quedaron intactos.`,
      };
    }

    const customerLoanIds = new Set(customerLoans.map((l) => l.id));
    const customerPaymentIds = new Set(
      this.payments
        .filter((p) => p.customerId === customerId || customerLoanIds.has(p.loanId))
        .map((p) => p.id)
    );
    const customerRenewalIds = new Set(
      this.renewals
        .filter(
          (r) =>
            r.customerId === customerId ||
            customerLoanIds.has(r.previousLoanId) ||
            customerLoanIds.has(r.newLoanId)
        )
        .map((r) => r.id)
    );

    // Registrar en auditoría la eliminación completa con trazabilidad inmutable
    const audit: AuditLog = {
      id: `audit-${Date.now()}`,
      userId: customer.assignedCollectorId || this.users.find((u) => u.role === 'ADMIN')?.id || 'usr-adm-1',
      timestamp: new Date().toISOString(),
      entity: 'CUSTOMER',
      entityId: customer.id,
      action: 'DELETE',
      previousValue: JSON.stringify(customer),
      reason: `Eliminación de cliente ${customer.fullName} (${customerLoans.length} crédito(s) sin historial pagado saneado(s)).`,
    };
    this.auditLogs.unshift(audit);

    // Registrar lápida local persistente para garantizar borrado en la nube y cero resurrección offline
    if (!this.pendingDeletedCustomerIds.includes(customerId)) {
      this.pendingDeletedCustomerIds.push(customerId);
    }

    // 1. Remover cliente del directorio activo
    this.customers.splice(customerIndex, 1);

    // 2. Remover los créditos del cliente
    this.loans = this.loans.filter((l) => l.customerId !== customerId);

    // 3. Remover cuotas de los créditos del cliente
    this.installments = this.installments.filter((i) => !customerLoanIds.has(i.loanId));

    // 4. Remover pagos asociados para que no queden recaudos fantasma
    this.payments = this.payments.filter(
      (p) => p.customerId !== customerId && !customerLoanIds.has(p.loanId)
    );

    // 5. Remover TODOS los movimientos de caja asociados (cliente, crédito, pago o renovación)
    this.cashMovements = this.cashMovements.filter(
      (cm) =>
        !cm.referenceId ||
        (cm.referenceId !== customerId &&
          !customerLoanIds.has(cm.referenceId) &&
          !customerPaymentIds.has(cm.referenceId) &&
          !customerRenewalIds.has(cm.referenceId))
    );

    // 6. Remover promesas y visitas
    this.promises = this.promises.filter((pr) => pr.customerId !== customerId);
    this.nonPaymentVisits = this.nonPaymentVisits.filter((np) => np.customerId !== customerId);

    // 7. Remover renovaciones vinculadas
    this.renewals = this.renewals.filter(
      (r) =>
        r.customerId !== customerId &&
        !customerLoanIds.has(r.previousLoanId) &&
        !customerLoanIds.has(r.newLoanId)
    );

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify(this.customers)),
      safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
      safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
      safeStorage.setItem(STORAGE_KEYS.PAYMENTS, JSON.stringify(this.payments)),
      safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements)),
      safeStorage.setItem(STORAGE_KEYS.PROMISES, JSON.stringify(this.promises)),
      safeStorage.setItem(STORAGE_KEYS.NON_PAYMENT_VISITS, JSON.stringify(this.nonPaymentVisits)),
      safeStorage.setItem(STORAGE_KEYS.RENEWALS, JSON.stringify(this.renewals)),
      safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
      safeStorage.setItem(
        STORAGE_KEYS.DELETED_CUSTOMERS,
        JSON.stringify(this.pendingDeletedCustomerIds)
      ),
    ]);

    this.notify();
    return {
      success: true,
      mode: 'HARD_DELETED',
      cancelledLoanIds: Array.from(customerLoanIds),
      message: `Cliente ${customer.fullName} eliminado exitosamente.`,
    };
  }

  public async updateCustomer(
    customerId: string,
    updates: Partial<Customer>
  ): Promise<Customer> {
    const idx = this.customers.findIndex((c) => c.id === customerId);
    if (idx === -1) throw new Error('Cliente no encontrado');

    const oldCustomer = this.customers[idx];
    const updatedCustomer: Customer = {
      ...oldCustomer,
      ...updates,
      updatedAt: getLocalTodayStr(),
    };

    this.customers[idx] = updatedCustomer;

    const audit: AuditLog = {
      id: `audit-${Date.now()}`,
      userId: updatedCustomer.assignedCollectorId || 'usr-col-1',
      timestamp: new Date().toISOString(),
      entity: 'CUSTOMER',
      entityId: updatedCustomer.id,
      action: 'UPDATE',
      previousValue: JSON.stringify(oldCustomer),
      newValue: JSON.stringify(updatedCustomer),
    };
    this.auditLogs.unshift(audit);

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify(this.customers)),
      safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
    ]);

    this.notify();
    return updatedCustomer;
  }

  /**
   * Spec 025: Reactivar un cliente previamente archivado (`INACTIVE` -> `ACTIVE`).
   * Restringido exclusivamente a Administrador / Supervisor y registrado en auditoría.
   */
  public async reactivateCustomer(
    customerId: string,
    callerRole?: UserRole,
    userId?: string,
    reason?: string
  ): Promise<Customer> {
    if (
      callerRole &&
      callerRole !== 'ADMIN' &&
      callerRole !== 'SUPER_ADMIN' &&
      callerRole !== 'SUPERVISOR'
    ) {
      throw new Error('Solo el Administrador o Supervisor puede reactivar clientes archivados.');
    }
    const idx = this.customers.findIndex((c) => c.id === customerId);
    if (idx === -1) {
      throw new Error('El cliente no fue encontrado en el sistema.');
    }
    const oldCustomer = this.customers[idx];
    if (oldCustomer.status === 'ACTIVE') {
      return oldCustomer;
    }

    const nowIso = new Date().toISOString();
    const reactivated: Customer = {
      ...oldCustomer,
      status: 'ACTIVE',
      updatedAt: nowIso,
    };
    this.customers[idx] = reactivated;

    const actorUserId =
      userId ||
      this.users.find((u) => u.role === 'ADMIN' || u.role === 'SUPER_ADMIN')?.id ||
      oldCustomer.assignedCollectorId ||
      'usr-adm-1';

    const audit: AuditLog = {
      id: `audit-${Date.now()}-react`,
      userId: actorUserId,
      timestamp: nowIso,
      entity: 'CUSTOMER',
      entityId: reactivated.id,
      action: 'UPDATE',
      previousValue: JSON.stringify({ status: oldCustomer.status }),
      newValue: JSON.stringify({ status: 'ACTIVE' }),
      reason:
        reason?.trim() ||
        `Reactivación de cliente archivado ${reactivated.fullName} por Administrador.`,
    };
    this.auditLogs.unshift(audit);

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify(this.customers)),
      safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
    ]);

    this.notify();
    return reactivated;
  }

  /**
   * Crear Nuevo Préstamo desde la Ruta Móvil (Quick Action Pill: + Nuevo Préstamo)
   */
  public async createLoan(params: {
    customerId: string;
    principal: number;
    interestRate?: number;
    installmentCount?: number;
    frequency?: LoanFrequency;
    fixedDueDate?: string;
    firstDueDate?: string;
    nextDueDate?: string;
    collectorId?: string;
    routeId?: string;
    todayStr: string;
    isCardMigration?: boolean;
    paidInstallmentNumbers?: number[];
    startDate?: string;
    photoUri?: string;
    videoUri?: string;
    mediaType?: 'PHOTO' | 'VIDEO' | 'NONE';
    callerRole?: UserRole;
  }): Promise<{ loan: Loan; installments: Installment[]; paperworkFee: number }> {
    if (params.callerRole === 'COBRADOR') {
      if (this.officeConfig.allowRouteNewLoans === false) {
        throw new Error('La oficina desactivó la creación de préstamos desde ruta para cobradores.');
      }
      const maxLimit = Number(this.officeConfig.maxNewLoanLimit) || 0;
      if (maxLimit > 0 && params.principal > maxLimit) {
        throw new Error(
          `El monto supera el tope máximo permitido por la oficina ($${maxLimit.toLocaleString('es-CO')}).`
        );
      }
    }
    const customer = this.customers.find((c) => c.id === params.customerId);
    if (!customer) throw new Error('Cliente no encontrado');

    const existingActive = this.loans.find(
      (l) => l.customerId === customer.id && l.status === 'ACTIVE'
    );
    if (existingActive) {
      throw new Error(
        `El cliente ya tiene un crédito activo (${existingActive.loanNumber}). Use la opción Renovar.`
      );
    }

    const isMigration = Boolean(params.isCardMigration);
    const paidSet = new Set<number>(params.paidInstallmentNumbers || []);

    const isFixedDate = params.frequency === 'FIXED_DATE';
    const effectiveInstallmentCount = isFixedDate ? 1 : (params.installmentCount ?? 30);

    const summary = calculateLoanSummary(
      params.principal,
      params.interestRate ?? 0.20,
      effectiveInstallmentCount
    );
    const isPaperworkEnabled = this.officeConfig.paperworkFeeEnabled ?? true;
    const paperworkFee =
      !isPaperworkEnabled
        ? 0
        : calculatePaperworkFee(params.principal, {
            rate: this.officeConfig.paperworkRate || 5000,
            base: 100000,
            calculationMode: 'PROPORTIONAL',
          });
    const netDisbursed = isMigration ? 0 : Math.max(0, summary.principal - paperworkFee);

    const loanId = `loan-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
    const loanNumber = this.getNextLoanNumber();
    const customerRouteId = customer.routeId || this.routes[0]?.id || '';
    if (
      params.callerRole === 'COBRADOR' &&
      params.routeId &&
      params.routeId !== 'ALL' &&
      customerRouteId &&
      params.routeId !== customerRouteId
    ) {
      throw new Error('No puedes otorgar un crédito a un cliente asignado a otra ruta.');
    }
    const routeId = params.routeId || customerRouteId;
    const collectorId =
      params.collectorId ||
      customer.assignedCollectorId ||
      this.routes.find((r) => r.id === routeId)?.collectorId ||
      '';

    // Si es migración de cartulina física y no enviaron fecha de inicio explícita,
    // calculamos el inicio hacia atrás en días hábiles (saltando domingos si excludeSundays está activo)
    // para que las cuotas ya pagadas queden en el pasado y la próxima cuota pendiente toque hoy sin mora falsa
    const computeBackwardStartDate = (refDateStr: string, paidCount: number, freq: LoanFrequency): string => {
      if (paidCount <= 0) return refDateStr;
      if (freq !== 'DAILY') {
        const stepDays = freq === 'WEEKLY' ? 7 : freq === 'BIWEEKLY' ? 15 : 30;
        return addDaysToDate(refDateStr, -(paidCount * stepDays));
      }
      const excludeSundays = this.officeConfig.excludeSundays ?? true;
      const cursor = new Date(refDateStr + 'T00:00:00');
      let remaining = paidCount + 1;
      while (remaining > 0) {
        cursor.setDate(cursor.getDate() - 1);
        if (excludeSundays && cursor.getDay() === 0) {
          continue;
        }
        remaining--;
      }
      const yyyy = cursor.getFullYear();
      const mm = String(cursor.getMonth() + 1).padStart(2, '0');
      const dd = String(cursor.getDate()).padStart(2, '0');
      return `${yyyy}-${mm}-${dd}`;
    };

    let effectiveStartDate: string;
    let generatedInstallments: Installment[];
    let effectiveFixedDueDate: string | undefined = params.fixedDueDate?.trim() || undefined;

    const normalizedNextDueDate = params.nextDueDate?.trim();
    const rawAgreedFirstDue = (params.firstDueDate || (!isMigration ? params.nextDueDate : undefined) || '').trim();
    if (isMigration && !isFixedDate && normalizedNextDueDate && /^\d{4}-\d{2}-\d{2}$/.test(normalizedNextDueDate)) {
      const anchored = generateAnchoredMigrationSchedule({
        loanId,
        summary,
        frequency: params.frequency || 'DAILY',
        nextDueDateStr: normalizedNextDueDate,
        paidInstallmentNumbers: Array.from(paidSet),
        config: {
          defaultInterestRate: summary.interestRate,
          defaultInstallmentsCount: summary.installmentCount,
          defaultFrequency: params.frequency || 'DAILY',
          excludeSundays: this.officeConfig.excludeSundays ?? true,
          interestType: 'FLAT_INITIAL_CAPITAL',
        },
      });
      effectiveStartDate = params.startDate || anchored.startDate;
      generatedInstallments = anchored.installments;
    } else {
      effectiveStartDate =
        params.startDate ||
        (isMigration && paidSet.size > 0
          ? computeBackwardStartDate(params.todayStr, paidSet.size, params.frequency || 'DAILY')
          : params.todayStr);

      let validatedFirstDueDate: string | undefined;
      if (!isMigration && rawAgreedFirstDue) {
        const dateCheck = validateAgreedFirstDueDate({
          firstDueDateStr: rawAgreedFirstDue,
          minDateStr: effectiveStartDate,
          isCollector: params.callerRole === 'COBRADOR',
          excludeSundays: this.officeConfig.excludeSundays ?? true,
        });
        if (!dateCheck.valid) {
          throw new Error(dateCheck.error || 'Fecha de primera cuota inválida.');
        }
        validatedFirstDueDate = dateCheck.normalizedDate;
        if (isFixedDate && !effectiveFixedDueDate && validatedFirstDueDate) {
          effectiveFixedDueDate = validatedFirstDueDate;
        }
      }

      const rawInstallments = generateInstallments(
        loanId,
        summary,
        effectiveStartDate,
        params.frequency || 'DAILY',
        {
          defaultInterestRate: summary.interestRate,
          defaultInstallmentsCount: summary.installmentCount,
          defaultFrequency: params.frequency || 'DAILY',
          excludeSundays: this.officeConfig.excludeSundays ?? true,
          interestType: 'FLAT_INITIAL_CAPITAL',
        },
        effectiveFixedDueDate,
        validatedFirstDueDate
      );

      generatedInstallments = rawInstallments.map((inst) => {
        if (isMigration && paidSet.has(inst.installmentNumber)) {
          return {
            ...inst,
            paidAmount: inst.expectedAmount,
            pendingAmount: 0,
            status: 'PAGADA',
            lastPaymentDate: inst.dueDate,
          };
        }
        return inst;
      });
    }

    const endDate =
      isFixedDate && effectiveFixedDueDate
        ? effectiveFixedDueDate
        : generatedInstallments.length > 0
        ? generatedInstallments[generatedInstallments.length - 1].dueDate
        : params.todayStr;

    const allPaidInCard = isMigration && paidSet.size >= summary.installmentCount;

    const newLoan: Loan = {
      id: loanId,
      loanNumber,
      customerId: customer.id,
      routeId,
      collectorId,
      principal: summary.principal,
      interestRate: summary.interestRate,
      interestType: 'FLAT_INITIAL_CAPITAL',
      interestAmount: summary.interestAmount,
      totalAgreed: summary.totalAgreed,
      installmentCount: summary.installmentCount,
      installmentAmount: summary.installmentAmount,
      frequency: params.frequency || 'DAILY',
      fixedDueDate: effectiveFixedDueDate,
      startDate: effectiveStartDate,
      endDate,
      status: allPaidInCard ? 'PAID' : 'ACTIVE',
      notes: isMigration
        ? `Migrado de cartulina física a digital (${paidSet.size}/${summary.installmentCount} cuotas pagadas en papel)`
        : undefined,
      createdAt: params.todayStr,
      updatedAt: params.todayStr,
    };

    const audit: AuditLog = {
      id: `audit-${Date.now()}`,
      userId: collectorId,
      timestamp: new Date().toISOString(),
      entity: 'LOAN',
      entityId: newLoan.id,
      action: 'CREATE',
      newValue: JSON.stringify(newLoan),
      reason: isMigration
        ? `Migración de cartulina física a digital (${paidSet.size} cuotas previas pagadas)`
        : undefined,
    };

    this.loans.unshift(newLoan);
    this.installments.push(...generatedInstallments);

    // En migración de cartulina física NO se descuenta efectivo de la caja del día de hoy
    if (!isMigration) {
      const cashMov: CashMovement = {
        id: `cm-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
        routeId,
        collectorId,
        sessionId: this.activeSession?.id,
        type: 'EXPENSE',
        category: 'LOAN_DISBURSEMENT',
        amount: netDisbursed,
        referenceId: newLoan.id,
        description: `Desembolso nuevo crédito ${newLoan.loanNumber} a ${customer.fullName} (Capital: $${summary.principal}, Papelería: $${paperworkFee})`,
        createdAt: `${params.todayStr} ${new Date().toLocaleTimeString('es-CO', { hour12: false, timeZone: 'America/Bogota' })}`,
      };
      this.cashMovements.unshift(cashMov);
    }

    this.auditLogs.unshift(audit);

    if (this.activeSession && this.activeSession.status === 'OPEN') {
      this.activeSession = {
        ...this.activeSession,
        expectedCustomersCount: this.activeSession.expectedCustomersCount + 1,
      };
    }

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
      safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
      safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements)),
      safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession)),
      safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
    ]);

    this.notify();
    return { loan: newLoan, installments: generatedInstallments, paperworkFee };
  }

  /**
   * Registrar Renovación
   */
  public async recordRenewal(params: {
    previousLoanId: string;
    newPrincipal: number;
    interestRate?: number;
    installmentCount?: number;
    frequency?: LoanFrequency;
    fixedDueDate?: string;
    firstDueDate?: string;
    collectorId: string;
    callerRole?: UserRole;
    todayStr: string;
    paperworkFee?: number;
  }): Promise<{ renewal: Renewal; newLoan: Loan }> {
    const prevLoan = this.loans.find((l) => l.id === params.previousLoanId);
    if (!prevLoan) throw new Error('Crédito anterior no encontrado');

    const effectiveFrequency = params.frequency ?? prevLoan.frequency ?? 'DAILY';
    const isFixedDate = effectiveFrequency === 'FIXED_DATE';
    const effectiveInstallmentCount = isFixedDate ? 1 : (params.installmentCount ?? prevLoan.installmentCount);
    const effectiveRate = params.interestRate ?? prevLoan.interestRate;
    const rawFixedDueDate = (params.fixedDueDate || (isFixedDate ? params.firstDueDate : undefined))?.trim();
    if (isFixedDate && rawFixedDueDate && !/^\d{4}-\d{2}-\d{2}$/.test(rawFixedDueDate)) {
      throw new Error('Seleccione una fecha fija de pago válida (YYYY-MM-DD).');
    }
    const effectiveFixedDueDate = isFixedDate
      ? (rawFixedDueDate || prevLoan.fixedDueDate?.trim() || params.todayStr)
      : undefined;
    let validatedFirstDueDate: string | undefined;
    if (!isFixedDate && params.firstDueDate?.trim()) {
      const dateCheck = validateAgreedFirstDueDate({
        firstDueDateStr: params.firstDueDate.trim(),
        minDateStr: params.todayStr,
        isCollector: params.callerRole === 'COBRADOR',
        excludeSundays: this.officeConfig.excludeSundays ?? true,
      });
      if (!dateCheck.valid) {
        throw new Error(dateCheck.error || 'Fecha de primera cuota inválida.');
      }
      validatedFirstDueDate = dateCheck.normalizedDate;
    }
    if (!Number.isFinite(params.newPrincipal) || params.newPrincipal <= 0 ||
        !Number.isFinite(effectiveRate) || effectiveRate < 0 ||
        !Number.isInteger(effectiveInstallmentCount) || effectiveInstallmentCount <= 0) {
      throw new Error('Revise el capital positivo, la tasa no negativa y la cantidad de cuotas.');
    }

    const prevInstallments = this.installments.filter((i) => i.loanId === prevLoan.id);
    const previousBalanceDeducted = prevInstallments.reduce((acc, i) => acc + i.pendingAmount, 0);

    const isPaperworkEnabled = this.officeConfig.paperworkFeeEnabled ?? true;
    const defaultPaperworkFee = isPaperworkEnabled
      ? calculatePaperworkFee(params.newPrincipal, {
          rate: this.officeConfig.paperworkRate || 5000,
          base: 100000,
          calculationMode: 'PROPORTIONAL',
        })
      : 0;
    const effectivePaperworkFee =
      params.paperworkFee !== undefined ? params.paperworkFee : defaultPaperworkFee;

    if (!Number.isFinite(effectivePaperworkFee) || effectivePaperworkFee < 0) {
      throw new Error('La papelería no puede ser negativa ni inválida.');
    }
    const existing = this.renewals.find((r) => r.previousLoanId === prevLoan.id);
    if (existing) {
      const next = this.loans.find((l) => l.id === existing.newLoanId);
      if (prevLoan.status === 'RENEWED' && next &&
          existing.newPrincipal === params.newPrincipal && existing.paperworkDeducted === effectivePaperworkFee &&
          next.interestRate === effectiveRate && next.installmentCount === effectiveInstallmentCount &&
          next.frequency === effectiveFrequency &&
          (!isFixedDate || next.fixedDueDate === effectiveFixedDueDate) &&
          next.startDate === params.todayStr && next.collectorId === params.collectorId) {
        return { renewal: existing, newLoan: next };
      }
      throw new Error('El crédito ya fue renovado con otras condiciones; no se duplicará la operación.');
    }
    if (prevLoan.status !== 'ACTIVE') {
      throw new Error('Solo se pueden renovar créditos activos.');
    }
    if (this.settlements.some((settlement) => settlement.routeId === prevLoan.routeId &&
        settlement.date === params.todayStr && settlement.status === 'SETTLED')) {
      throw new Error('La jornada ya está cerrada y no admite nuevas renovaciones.');
    }

    const renewalCalc = calculateRenewalDisbursement(
      params.newPrincipal,
      previousBalanceDeducted,
      effectivePaperworkFee
    );

    if (renewalCalc.actualCashDisbursed <= 0) {
      throw new Error(
        `El desembolso neto debe ser mayor a $0 COP (actual: $${renewalCalc.actualCashDisbursed.toLocaleString('es-CO')}). El nuevo capital debe cubrir el saldo anterior más papelería.`
      );
    }

    const updatedPrevLoan: Loan = {
      ...prevLoan,
      status: 'RENEWED',
      updatedAt: params.todayStr,
    };

    const summary = calculateLoanSummary(
      params.newPrincipal,
      effectiveRate,
      effectiveInstallmentCount
    );

    const newLoanId = `loan-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
    const newLoanNumber = this.getNextLoanNumber();
    const newInstallments = generateInstallments(
      newLoanId,
      summary,
      params.todayStr,
      effectiveFrequency,
      {
        defaultInterestRate: effectiveRate,
        defaultInstallmentsCount: effectiveInstallmentCount,
        defaultFrequency: effectiveFrequency,
        excludeSundays: this.officeConfig.excludeSundays ?? true,
        interestType: 'FLAT_INITIAL_CAPITAL',
      },
      effectiveFixedDueDate,
      validatedFirstDueDate
    );
    const endDate =
      isFixedDate && effectiveFixedDueDate
        ? effectiveFixedDueDate
        : newInstallments.length > 0
        ? newInstallments[newInstallments.length - 1].dueDate
        : addDaysToDate(params.todayStr, 30);

    const newLoan: Loan = {
      id: newLoanId,
      loanNumber: newLoanNumber,
      customerId: prevLoan.customerId,
      routeId: prevLoan.routeId,
      collectorId: params.collectorId,
      principal: summary.principal,
      interestRate: summary.interestRate,
      interestType: 'FLAT_INITIAL_CAPITAL',
      interestAmount: summary.interestAmount,
      totalAgreed: summary.totalAgreed,
      installmentCount: summary.installmentCount,
      installmentAmount: summary.installmentAmount,
      frequency: effectiveFrequency,
      fixedDueDate: effectiveFixedDueDate,
      startDate: params.todayStr,
      endDate,
      status: 'ACTIVE',
      previousLoanId: prevLoan.id,
      createdAt: params.todayStr,
      updatedAt: params.todayStr,
    };

    const renewal: Renewal = {
      id: `ren-${Date.now()}`,
      customerId: prevLoan.customerId,
      previousLoanId: prevLoan.id,
      newLoanId: newLoan.id,
      collectorId: params.collectorId,
      newPrincipal: renewalCalc.newPrincipal,
      previousBalanceDeducted: renewalCalc.previousBalanceDeducted,
      paperworkDeducted: renewalCalc.paperworkDeducted,
      actualCashDisbursed: renewalCalc.actualCashDisbursed,
      createdAt: params.todayStr,
    };

    const cashMov: CashMovement = {
      id: `cm-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
      routeId: prevLoan.routeId,
      collectorId: params.collectorId,
      sessionId: this.activeSession?.id,
      type: 'EXPENSE',
      category: 'RENEWAL_DISBURSEMENT',
      amount: renewalCalc.actualCashDisbursed,
      referenceId: renewal.id,
      description: `Desembolso neto renovación ${prevLoan.loanNumber} -> ${newLoan.loanNumber}`,
      createdAt: `${params.todayStr} ${new Date().toLocaleTimeString('es-CO', { hour12: false, timeZone: 'America/Bogota' })}`,
    };

    // Marcar cuotas del préstamo anterior como pagadas por renovación
    this.installments = this.installments.map((inst) =>
      inst.loanId === prevLoan.id
        ? {
            ...inst,
            paidAmount: inst.expectedAmount,
            pendingAmount: 0,
            status: 'PAGADA',
            lastPaymentDate: params.todayStr,
          }
        : inst
    );

    this.loans = [newLoan, ...this.loans.map((l) => (l.id === prevLoan.id ? updatedPrevLoan : l))];
    this.installments.push(...newInstallments);
    this.renewals.unshift(renewal);
    this.cashMovements.unshift(cashMov);

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
      safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
      safeStorage.setItem(STORAGE_KEYS.RENEWALS, JSON.stringify(this.renewals)),
      safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements)),
    ]);

    this.notify();
    return { renewal, newLoan };
  }

  /**
   * Spec 025: Editar un crédito activo SIN ABONOS en el mismo contrato (EXCLUSIVO ADMIN / SUPERVISOR).
   * Corrige modalidad (Diario <-> Semanal <-> Quincenal <-> Mensual <-> Fecha fija), cuotas, tasa, capital
   * y fecha de primera cuota sin necesidad de eliminar al cliente ni romper su historial/Base.
   */
  public async editUnpaidLoan(params: {
    loanId: string;
    principal: number;
    interestRate: number;
    installmentCount: number;
    frequency: LoanFrequency;
    firstDueDate?: string;
    fixedDueDate?: string;
    reason?: string;
    userRole: UserRole;
    userId: string;
    todayStr?: string;
  }): Promise<{
    loan: Loan;
    installments: Installment[];
    paperworkFee: number;
    keepInstallmentIds: string[];
    prunedSurplus: boolean;
  }> {
    const isAuthorized =
      params.userRole === 'ADMIN' ||
      params.userRole === 'SUPERVISOR' ||
      params.userRole === 'SUPER_ADMIN';
    if (!isAuthorized) {
      throw new Error(
        'Acceso denegado: Solo el Administrador o Supervisor puede editar las condiciones de un crédito.'
      );
    }

    const loanIdx = this.loans.findIndex((l) => l.id === params.loanId);
    if (loanIdx === -1) {
      throw new Error('El crédito especificado no existe.');
    }
    const loan = this.loans[loanIdx];
    if (loan.status !== 'ACTIVE' && loan.status !== 'DEFAULTED') {
      throw new Error('Solo se pueden editar créditos activos sin abonos.');
    }
    if (loan.previousLoanId || this.renewals.some((r) => r.previousLoanId === loan.id || r.newLoanId === loan.id)) {
      throw new Error('Los créditos provenientes de una renovación no admiten edición directa.');
    }

    const completedPayments = this.payments.filter(
      (p) => p.loanId === loan.id && p.status === 'COMPLETED'
    );
    if (completedPayments.length > 0) {
      throw new Error(
        `El crédito ya tiene ${completedPayments.length} abono(s) aplicado(s). Usa "Reprogramar día de pago" para mover fechas.`
      );
    }

    const oldInstallments = this.installments.filter((i) => i.loanId === loan.id);
    if (oldInstallments.some((i) => (i.paidAmount || 0) > 0)) {
      throw new Error(
        'El crédito tiene cuotas previamente pagadas (o cartulina migrada con abonos) y no puede reescribirse.'
      );
    }

    const isMigrated = Boolean(
      loan.notes?.startsWith('Migrado de cartulina física') ||
        loan.notes?.startsWith('Migrado de cartulina fisica')
    );
    const todayStr = params.todayStr || this.activeSession?.date || getLocalTodayStr();
    const loanDateStr = (loan.createdAt || loan.startDate || '').slice(0, 10);
    if (
      !isMigrated &&
      loanDateStr &&
      this.settlements.some(
        (s) => s.routeId === loan.routeId && s.status === 'SETTLED' && (s.date === loanDateStr || s.date === todayStr)
      )
    ) {
      throw new Error(
        `No se puede editar este crédito porque la jornada ${loanDateStr} ya fue liquidada y cerrada.`
      );
    }

    const isFixedDate = params.frequency === 'FIXED_DATE';
    const effectiveCount = isFixedDate ? 1 : Math.round(Number(params.installmentCount) || 0);
    if (!Number.isFinite(params.principal) || params.principal <= 0) {
      throw new Error('El capital prestado debe ser mayor a $0.');
    }
    if (!Number.isFinite(params.interestRate) || params.interestRate < 0) {
      throw new Error('La tasa de interés no puede ser negativa.');
    }
    if (!Number.isInteger(effectiveCount) || effectiveCount <= 0) {
      throw new Error('La cantidad de cuotas debe ser un número entero mayor a 0.');
    }

    const excludeSundays = this.officeConfig.excludeSundays ?? true;
    const rawFirst = (params.firstDueDate || (isFixedDate ? params.fixedDueDate : undefined) || '').trim();
    let validatedFirstDueDate: string | undefined;
    if (rawFirst) {
      const dateCheck = validateAgreedFirstDueDate({
        firstDueDateStr: rawFirst,
        minDateStr: loan.startDate,
        isCollector: false,
        excludeSundays,
      });
      if (!dateCheck.valid) {
        throw new Error(dateCheck.error || 'Fecha de primera cuota inválida.');
      }
      validatedFirstDueDate = dateCheck.normalizedDate;
    }
    const effectiveFixedDueDate = isFixedDate
      ? (params.fixedDueDate?.trim() || validatedFirstDueDate || loan.fixedDueDate || loan.endDate)
      : undefined;

    const summary = calculateLoanSummary(params.principal, params.interestRate, effectiveCount);
    const newInstallments = generateInstallments(
      loan.id,
      summary,
      loan.startDate,
      params.frequency,
      {
        defaultInterestRate: summary.interestRate,
        defaultInstallmentsCount: summary.installmentCount,
        defaultFrequency: params.frequency,
        excludeSundays,
        interestType: 'FLAT_INITIAL_CAPITAL',
      },
      effectiveFixedDueDate,
      validatedFirstDueDate
    );

    const newEndDate =
      isFixedDate && effectiveFixedDueDate
        ? effectiveFixedDueDate
        : newInstallments.length > 0
        ? newInstallments[newInstallments.length - 1].dueDate
        : loan.endDate;

    const nowIso = new Date().toISOString();
    const updatedLoan: Loan = {
      ...loan,
      principal: summary.principal,
      interestRate: summary.interestRate,
      interestAmount: summary.interestAmount,
      totalAgreed: summary.totalAgreed,
      installmentCount: summary.installmentCount,
      installmentAmount: summary.installmentAmount,
      frequency: params.frequency,
      fixedDueDate: effectiveFixedDueDate,
      endDate: newEndDate,
      updatedAt: nowIso,
    };

    const keepIdsSet = new Set(newInstallments.map((i) => i.id));
    const prunedSurplus = oldInstallments.some((oldInst) => !keepIdsSet.has(oldInst.id));

    this.loans[loanIdx] = updatedLoan;
    this.installments = [
      ...this.installments.filter((i) => i.loanId !== loan.id),
      ...newInstallments,
    ];

    let paperworkFee = 0;
    if (!isMigrated) {
      const isPaperworkEnabled = this.officeConfig.paperworkFeeEnabled ?? true;
      paperworkFee = isPaperworkEnabled
        ? calculatePaperworkFee(summary.principal, {
            rate: this.officeConfig.paperworkRate || 5000,
            base: 100000,
            calculationMode: 'PROPORTIONAL',
          })
        : 0;
      const principalChanged = summary.principal !== loan.principal;
      const disbIdx = this.cashMovements.findIndex(
        (cm) =>
          cm.type === 'EXPENSE' &&
          cm.category === 'LOAN_DISBURSEMENT' &&
          cm.referenceId === loan.id
      );
      const customer = this.customers.find((c) => c.id === loan.customerId);
      const custName = customer?.fullName || 'Cliente';

      if (principalChanged) {
        const netDisbursed = Math.max(0, summary.principal - paperworkFee);
        const desc = `Desembolso crédito ${updatedLoan.loanNumber} (editado) a ${custName} (Capital: $${summary.principal}, Papelería: $${paperworkFee})`;
        if (disbIdx >= 0) {
          this.cashMovements[disbIdx] = {
            ...this.cashMovements[disbIdx],
            amount: netDisbursed,
            description: desc,
          };
        } else if (netDisbursed > 0) {
          this.cashMovements.unshift({
            id: `cm-${Date.now()}-edit`,
            routeId: loan.routeId,
            collectorId: loan.collectorId || params.userId,
            sessionId: this.activeSession?.id,
            type: 'EXPENSE',
            category: 'LOAN_DISBURSEMENT',
            amount: netDisbursed,
            referenceId: loan.id,
            description: desc,
            createdAt: `${todayStr} ${new Date().toLocaleTimeString('es-CO', {
              hour12: false,
              timeZone: 'America/Bogota',
            })}`,
          });
        }
      }
    }

    if (prunedSurplus && !this.pendingPrunedLoanIds.includes(loan.id)) {
      this.pendingPrunedLoanIds.push(loan.id);
    }

    const audit: AuditLog = {
      id: `audit-${Date.now()}-editloan`,
      userId: params.userId,
      timestamp: nowIso,
      entity: 'LOAN',
      entityId: loan.id,
      action: 'UPDATE',
      previousValue: JSON.stringify({
        principal: loan.principal,
        interestRate: loan.interestRate,
        totalAgreed: loan.totalAgreed,
        installmentCount: loan.installmentCount,
        frequency: loan.frequency,
        endDate: loan.endDate,
      }),
      newValue: JSON.stringify({
        principal: updatedLoan.principal,
        interestRate: updatedLoan.interestRate,
        totalAgreed: updatedLoan.totalAgreed,
        installmentCount: updatedLoan.installmentCount,
        frequency: updatedLoan.frequency,
        firstDueDate: newInstallments[0]?.dueDate,
        endDate: updatedLoan.endDate,
      }),
      reason: params.reason?.trim() || 'Edición de condiciones en crédito sin abonos',
    };
    this.auditLogs.unshift(audit);

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
      safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
      safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements)),
      safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
      safeStorage.setItem(STORAGE_KEYS.PRUNED_LOANS, JSON.stringify(this.pendingPrunedLoanIds)),
    ]);

    this.notify();
    return {
      loan: updatedLoan,
      installments: newInstallments,
      paperworkFee,
      keepInstallmentIds: newInstallments.map((i) => i.id),
      prunedSurplus,
    };
  }

  /**
   * Spec 025: Reprogramar el día/fecha de pago de cuotas pendientes (EXCLUSIVO ADMIN / SUPERVISOR).
   * Modifica únicamente `dueDate` en cuotas con `pendingAmount > 0` y `loan.endDate`,
   * sin alterar cuotas pagadas, montos ni caja.
   */
  public async rescheduleLoanDueDates(params: {
    loanId: string;
    nextDueDate: string;
    reason?: string;
    userRole: UserRole;
    userId: string;
  }): Promise<{ loan: Loan; installments: Installment[]; updatedCount: number }> {
    const isAuthorized =
      params.userRole === 'ADMIN' ||
      params.userRole === 'SUPERVISOR' ||
      params.userRole === 'SUPER_ADMIN';
    if (!isAuthorized) {
      throw new Error(
        'Acceso denegado: Solo el Administrador o Supervisor puede reprogramar las fechas de cobro.'
      );
    }

    const loanIdx = this.loans.findIndex((l) => l.id === params.loanId);
    if (loanIdx === -1) {
      throw new Error('El crédito especificado no existe.');
    }
    const loan = this.loans[loanIdx];
    if (loan.status !== 'ACTIVE' && loan.status !== 'DEFAULTED') {
      throw new Error('Solo se pueden reprogramar fechas en créditos activos.');
    }

    const loanInstallments = this.installments
      .filter((i) => i.loanId === loan.id)
      .sort((a, b) => a.installmentNumber - b.installmentNumber);
    const oldFirstPending = loanInstallments.find((i) => i.pendingAmount > 0 && i.status !== 'PAGADA');
    if (!oldFirstPending) {
      throw new Error('Este crédito no tiene cuotas pendientes por reprogramar.');
    }

    const excludeSundays = this.officeConfig.excludeSundays ?? true;
    const {
      updatedInstallments: updatedLoanInsts,
      rescheduledCount: updatedCount,
      newEndDate,
    } = reschedulePendingInstallmentDates({
      installments: loanInstallments,
      frequency: loan.frequency,
      nextPendingDueDateStr: params.nextDueDate,
      excludeSundays,
    });
    if (updatedCount === 0) {
      throw new Error('No se encontraron cuotas pendientes para reprogramar.');
    }

    const nowIso = new Date().toISOString();
    const updatedLoan: Loan = {
      ...loan,
      endDate: newEndDate || loan.endDate,
      fixedDueDate: loan.frequency === 'FIXED_DATE' ? newEndDate : loan.fixedDueDate,
      updatedAt: nowIso,
    };

    const updatedMap = new Map(updatedLoanInsts.map((i) => [i.id, i]));
    this.loans[loanIdx] = updatedLoan;
    this.installments = this.installments.map((inst) => updatedMap.get(inst.id) || inst);

    const newFirstPending = updatedLoanInsts.find((i) => i.pendingAmount > 0 && i.status !== 'PAGADA');
    const audit: AuditLog = {
      id: `audit-${Date.now()}-resched`,
      userId: params.userId,
      timestamp: nowIso,
      entity: 'LOAN',
      entityId: loan.id,
      action: 'UPDATE',
      previousValue: JSON.stringify({
        nextDueDate: oldFirstPending.dueDate,
        endDate: loan.endDate,
      }),
      newValue: JSON.stringify({
        nextDueDate: newFirstPending?.dueDate || params.nextDueDate,
        endDate: updatedLoan.endDate,
        updatedCount,
      }),
      reason: params.reason?.trim() || 'Reprogramación de día de pago de cuotas pendientes',
    };
    this.auditLogs.unshift(audit);

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
      safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
      safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
    ]);

    this.notify();
    return { loan: updatedLoan, installments: updatedLoanInsts, updatedCount };
  }

  /**
   * Registrar Promesa de Pago
   */
  public async recordPromise(params: {
    customerId: string;
    loanId: string;
    collectorId: string;
    promisedAmount: number;
    promisedDate: string;
    todayStr?: string;
    notes?: string;
  }): Promise<PaymentPromise> {
    const dateStamp = params.todayStr || getLocalTodayStr();
    const nowStamp = `${dateStamp}T${new Date().toTimeString().split(' ')[0]}`;
    const promise: PaymentPromise = {
      id: `prom-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
      customerId: params.customerId,
      loanId: params.loanId,
      collectorId: params.collectorId,
      promisedAmount: params.promisedAmount,
      promisedDate: params.promisedDate,
      status: 'PENDIENTE',
      notes: params.notes,
      createdAt: nowStamp,
      updatedAt: nowStamp,
    };

    this.promises.unshift(promise);
    await safeStorage.setItem(STORAGE_KEYS.PROMISES, JSON.stringify(this.promises));
    this.notify();
    return promise;
  }

  /**
   * Registrar Retiro de Recaudo de la Base a la Oficina (Audio 3)
   * Descuenta directamente de la base en efectivo de la ruta.
   * Validación estricta: No se puede retirar más de lo que haya en la base ("si no hay base, de dónde vas a sacar").
   */
  public async recordRecaudoWithdrawal(params: {
    amount: number;
    destinationOrReason?: string;
    routeId?: string;
    authorizedBy?: string;
    todayStr?: string;
  }): Promise<CashMovement> {
    if (params.amount <= 0) {
      throw new Error('El monto a recaudar debe ser mayor a cero.');
    }

    const dateStamp = params.todayStr || this.activeSession?.date || getLocalTodayStr();
    const effectiveRouteId =
      params.routeId && params.routeId !== 'ALL' ? params.routeId : undefined;
    const metrics = this.getDailyRouteMetrics(dateStamp, effectiveRouteId);

    if (params.amount > metrics.cashAvailableInHand) {
      throw new Error(
        `Base insuficiente. La base actual disponible es $${metrics.cashAvailableInHand.toLocaleString(
          'es-CO'
        )}. No se pueden retirar $${params.amount.toLocaleString('es-CO')}.`
      );
    }

    const session = this.activeSession;
    const targetRouteId = effectiveRouteId || session?.routeId || this.routes[0]?.id || '';
    const movement: CashMovement = {
      id: `csm-rec-${Date.now()}`,
      routeId: targetRouteId,
      collectorId: params.authorizedBy || session?.collectorId || 'usr-admin-1',
      sessionId: session?.id,
      type: 'EXPENSE',
      category: 'RECAUDO_OFICINA',
      amount: params.amount,
      description: params.destinationOrReason || 'Retiro de Recaudo / Utilidad a Oficina Central',
      createdAt: `${dateStamp}T${new Date().toTimeString().split(' ')[0]}`,
    };

        this.cashMovements.unshift(movement);
    await safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements));
    this.notify();
    return movement;
  }

  /**
   * Registrar Inyección de Capital a la Base / Ruta
   */
  public async recordCapitalInjection(params: {
    amount: number;
    sourceOrReason?: string;
    routeId?: string;
    authorizedBy?: string;
    todayStr?: string;
    increaseTargetAdmin?: boolean;
  }): Promise<CashMovement> {
    if (params.amount <= 0) {
      throw new Error('El monto a inyectar debe ser mayor a cero.');
    }

    const dateStamp = params.todayStr || this.activeSession?.date || getLocalTodayStr();
    const effectiveRouteId =
      params.routeId && params.routeId !== 'ALL' ? params.routeId : undefined;
    const session = this.activeSession;
    const targetRouteId = effectiveRouteId || session?.routeId || this.routes[0]?.id || '';

    const movement: CashMovement = {
      id: "csm-inj-" + Date.now(),
      routeId: targetRouteId,
      collectorId: params.authorizedBy || session?.collectorId || 'usr-admin-1',
      sessionId: session?.id,
      type: 'INCOME',
      category: 'CAPITAL_INJECTION',
      amount: params.amount,
      description: params.sourceOrReason || 'Inyección de capital a la base',
      createdAt: dateStamp + "T" + new Date().toTimeString().split(' ')[0],
    };

    this.cashMovements.unshift(movement);

    // La inyección de capital ya incrementa automáticamente la Base Disponible y el Administrativo mediante totalCapitalInjectedAllTime

    await safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements));
    this.notify();
    return movement;
  }

  /**
   * Registrar Retiro de Papelería hacia la Oficina Central
   */
  public async recordPaperworkWithdrawal(params: {
    amount: number;
    destinationOrReason?: string;
    routeId?: string;
    authorizedBy?: string;
    todayStr?: string;
  }): Promise<CashMovement> {
    if (params.amount <= 0) {
      throw new Error('El monto a retirar de papelería debe ser mayor a cero.');
    }

    const dateStamp = params.todayStr || this.activeSession?.date || getLocalTodayStr();
    const effectiveRouteId =
      params.routeId && params.routeId !== 'ALL' ? params.routeId : undefined;
    const session = this.activeSession;
    const targetRouteId = effectiveRouteId || session?.routeId || this.routes[0]?.id || '';

    const movement: CashMovement = {
      id: "csm-pap-" + Date.now(),
      routeId: targetRouteId,
      collectorId: params.authorizedBy || session?.collectorId || 'usr-admin-1',
      sessionId: session?.id,
      type: 'EXPENSE',
      category: 'RETIRO_PAPELERIA',
      amount: params.amount,
      description: params.destinationOrReason || 'Retiro de utilidad por papelería a oficina',
      createdAt: dateStamp + "T" + new Date().toTimeString().split(' ')[0],
    };

    this.cashMovements.unshift(movement);
    await safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements));
    this.notify();
    return movement;
  }

  private isMigratedCardLoan(l: Loan): boolean {
    return Boolean(
      l.notes?.startsWith('Migrado de cartulina física') ||
      l.notes?.startsWith('Migrado de cartulina fisica')
    );
  }

  /**
   * Obtiene la papelería retenida para un préstamo nuevo regular (no renovación, no anulado, no cartulina migrada).
   * Lee el movimiento inmutable LOAN_DISBURSEMENT (principal - neto entregado) cuando existe,
   * garantizando precisión histórica incluso si la oficina cambia después la configuración de papelería.
   */
  private getPaperworkFeeForLoan(l: Loan): number {
    if (l.status === 'CANCELLED' || l.previousLoanId || this.isMigratedCardLoan(l)) {
      return 0;
    }
    const disbMov = this.cashMovements.find(
      (cm) =>
        cm.type === 'EXPENSE' &&
        cm.category === 'LOAN_DISBURSEMENT' &&
        cm.referenceId === l.id
    );
    if (disbMov) {
      return Math.max(0, l.principal - disbMov.amount);
    }
    const isPaperworkEnabled = this.officeConfig.paperworkFeeEnabled ?? true;
    if (!isPaperworkEnabled) return 0;
    return calculatePaperworkFee(l.principal, {
      rate: this.officeConfig.paperworkRate || 5000,
      base: 100000,
      calculationMode: 'PROPORTIONAL',
    });
  }

  /**
   * Saldo real de papelería disponible en caja (físicamente en Base en oficina sin inflar Administrativo).
   */
  public getPaperworkAvailableBalance(routeId?: string): number {
    const isFilter = Boolean(routeId && routeId !== 'ALL');
    const scopedLoans = isFilter
      ? this.loans.filter((l) => this.matchesRouteFilter(l.routeId, routeId!))
      : this.loans;
    const validLoanIds = new Set(
      scopedLoans
        .filter((l) => l.status !== 'CANCELLED')
        .map((l) => l.id)
    );

    const fromNewLoans = scopedLoans.reduce(
      (sum, l) => sum + this.getPaperworkFeeForLoan(l),
      0
    );

    const fromRenewals = this.renewals
      .filter((r) => validLoanIds.has(r.newLoanId))
      .reduce((sum, r) => sum + Math.max(0, r.paperworkDeducted || 0), 0);

    const withdrawn = this.cashMovements
      .filter(
        (cm) =>
          cm.type === 'EXPENSE' &&
          cm.category === 'RETIRO_PAPELERIA' &&
          (!isFilter || this.matchesRouteFilter(cm.routeId, routeId!))
      )
      .reduce((sum, cm) => sum + Math.max(0, cm.amount || 0), 0);

    return Math.max(0, fromNewLoans + fromRenewals - withdrawn);
  }

  /**
   * Devuelve el ajuste manual explícito de Base de inicio para la fecha/ruta, o null si debe usarse la automática.
   */
  public getManualSessionOpeningBase(todayStr: string, routeId?: string): number | null {
    const map = this.officeConfig.dailyOpeningBaseByRouteDate || {};
    const isSpecificRoute = Boolean(routeId && routeId !== 'ALL');

    if (isSpecificRoute) {
      const exactKey = `${routeId}::${todayStr}`;
      if (typeof map[exactKey] === 'number' && Number.isFinite(map[exactKey])) {
        return Math.max(0, map[exactKey]);
      }
      const allKey = `ALL::${todayStr}`;
      if (
        this.routes.length <= 1 &&
        typeof map[allKey] === 'number' &&
        Number.isFinite(map[allKey])
      ) {
        return Math.max(0, map[allKey]);
      }
      if (
        this.activeSession?.date === todayStr &&
        this.activeSession.routeId === routeId &&
        typeof this.activeSession.openingRouteBase === 'number'
      ) {
        return Math.max(0, this.activeSession.openingRouteBase);
      }
      return null;
    }

    const suffix = `::${todayStr}`;
    let perRouteSum = 0;
    let hasPerRouteEntry = false;
    for (const [k, v] of Object.entries(map)) {
      if (
        k.endsWith(suffix) &&
        k !== `ALL${suffix}` &&
        typeof v === 'number' &&
        Number.isFinite(v)
      ) {
        perRouteSum += Math.max(0, v);
        hasPerRouteEntry = true;
      }
    }
    if (hasPerRouteEntry) {
      return perRouteSum;
    }
    const allKey = `ALL::${todayStr}`;
    if (typeof map[allKey] === 'number' && Number.isFinite(map[allKey])) {
      return Math.max(0, map[allKey]);
    }
    if (
      this.activeSession?.date === todayStr &&
      typeof this.activeSession.openingRouteBase === 'number'
    ) {
      return Math.max(0, this.activeSession.openingRouteBase);
    }
    return null;
  }

  /**
   * Obtiene la base de inicio efectiva de la ruta para la fecha indicada:
   * usa el ajuste manual si el Admin definió uno para ese día; en caso contrario,
   * devuelve automáticamente el efectivo base real de arranque (excluyendo papelería).
   */
  public getSessionOpeningBase(todayStr: string, routeId?: string): number {
    const manual = this.getManualSessionOpeningBase(todayStr, routeId);
    if (manual !== null) return manual;
    const metrics = this.getDailyRouteMetrics(todayStr, routeId);
    return metrics.autoOpeningRouteBase || 0;
  }

  /**
   * Elimina el ajuste manual de Base de inicio para volver al cálculo automático.
   */
  public async clearSessionOpeningBaseOverride(
    todayStr: string,
    routeId?: string
  ): Promise<void> {
    const targetRoute =
      routeId && routeId !== 'ALL'
        ? routeId
        : this.routes.length === 1
        ? this.routes[0].id
        : 'ALL';
    const nextMap = { ...(this.officeConfig.dailyOpeningBaseByRouteDate || {}) };
    const nextMeta = { ...(this.officeConfig.dailyOpeningBaseMeta || {}) };
    delete nextMap[`${targetRoute}::${todayStr}`];
    delete nextMeta[`${targetRoute}::${todayStr}`];
    delete nextMap[`ALL::${todayStr}`];
    delete nextMeta[`ALL::${todayStr}`];

    this.officeConfig = {
      ...this.officeConfig,
      dailyOpeningBaseByRouteDate: nextMap,
      dailyOpeningBaseMeta: nextMeta,
    };

    if (
      this.activeSession &&
      this.activeSession.date === todayStr &&
      (targetRoute === 'ALL' || this.activeSession.routeId === targetRoute)
    ) {
      const { openingRouteBase: _removed, ...restSession } = this.activeSession;
      this.activeSession = restSession;
    }

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.OFFICE_CONFIG, JSON.stringify(this.officeConfig)),
      this.activeSession
        ? safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession))
        : Promise.resolve(),
    ]);
    this.notify();
  }

  /**
   * Define la base de inicio entregada al cobrador para la jornada actual (sin afectar Cartera ni Administrativo).
   */
  public async setSessionOpeningBase(
    amount: number,
    todayStr: string,
    routeId?: string
  ): Promise<number> {
    const sanitized = Math.max(0, Math.round(Number(amount) || 0));
    const nowIso = new Date().toISOString();
    const targetRoute =
      routeId && routeId !== 'ALL'
        ? routeId
        : this.routes.length === 1
        ? this.routes[0].id
        : 'ALL';
    const key = `${targetRoute}::${todayStr}`;

    const nextMap = {
      ...(this.officeConfig.dailyOpeningBaseByRouteDate || {}),
      [key]: sanitized,
    };
    const nextMeta = {
      ...(this.officeConfig.dailyOpeningBaseMeta || {}),
      [key]: { amount: sanitized, updatedAt: nowIso },
    };

    if (targetRoute !== 'ALL' && `ALL::${todayStr}` in nextMap) {
      delete nextMap[`ALL::${todayStr}`];
      nextMeta[`ALL::${todayStr}`] = { amount: 0, updatedAt: nowIso };
    }

    this.officeConfig = {
      ...this.officeConfig,
      dailyOpeningBaseByRouteDate: nextMap,
      dailyOpeningBaseMeta: nextMeta,
    };

    if (
      this.activeSession &&
      this.activeSession.date === todayStr &&
      (targetRoute === 'ALL' || this.activeSession.routeId === targetRoute)
    ) {
      this.activeSession = {
        ...this.activeSession,
        openingRouteBase: sanitized,
      };
    }

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.OFFICE_CONFIG, JSON.stringify(this.officeConfig)),
      this.activeSession
        ? safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession))
        : Promise.resolve(),
    ]);
    this.notify();
    return sanitized;
  }

  /**
   * Obtener Historial de Papelería (Cobrada en préstamos/renovaciones y retirada con fecha)
   */
  public getPaperworkHistory(routeId?: string): Array<{
    id: string;
    date: string;
    type: 'NUEVO_PRESTAMO' | 'RENOVACION' | 'RETIRO_PAPELERIA';
    customerName?: string;
    loanNumber?: string;
    amount: number;
    notes?: string;
    routeId: string;
  }> {
    const isFilter = Boolean(routeId && routeId !== 'ALL');
    const items: Array<{
      id: string;
      date: string;
      type: 'NUEVO_PRESTAMO' | 'RENOVACION' | 'RETIRO_PAPELERIA';
      customerName?: string;
      loanNumber?: string;
      amount: number;
      notes?: string;
      routeId: string;
    }> = [];

    // 1. Préstamos nuevos regulares con papelería retenida (excluye cartulinas físicas migradas y anulados)
    this.loans.forEach((l) => {
      if (isFilter && l.routeId !== routeId) return;
      const fee = this.getPaperworkFeeForLoan(l);
      if (fee > 0) {
        const cust = this.customers.find((c) => c.id === l.customerId);
        items.push({
          id: "pap-loan-" + l.id,
          date: l.createdAt,
          type: 'NUEVO_PRESTAMO',
          customerName: cust ? cust.fullName : 'Cliente',
          loanNumber: l.loanNumber,
          amount: fee,
          notes: "Papelería en crédito nuevo de $" + l.principal.toLocaleString('es-CO'),
          routeId: l.routeId,
        });
      }
    });

    // 2. Renovaciones con papelería (excluye renovaciones cuyo crédito nuevo fue anulado)
    this.renewals.forEach((r) => {
      const assocLoan = this.loans.find((l) => l.id === r.newLoanId);
      if (assocLoan && assocLoan.status === 'CANCELLED') return;
      const rRouteId = assocLoan ? assocLoan.routeId : (this.routes[0] ? this.routes[0].id : '');
      if (isFilter && rRouteId !== routeId) return;
      if (r.paperworkDeducted > 0) {
        const cust = this.customers.find((c) => c.id === r.customerId);
        items.push({
          id: "pap-ren-" + r.id,
          date: r.createdAt,
          type: 'RENOVACION',
          customerName: cust ? cust.fullName : 'Cliente',
          loanNumber: assocLoan ? assocLoan.loanNumber : '#Renovación',
          amount: r.paperworkDeducted,
          notes: "Papelería en renovación de $" + r.newPrincipal.toLocaleString('es-CO'),
          routeId: rRouteId,
        });
      }
    });

    // 3. Retiros de papelería
    this.cashMovements.forEach((cm) => {
      if (cm.category === 'RETIRO_PAPELERIA') {
        if (isFilter && cm.routeId !== routeId) return;
        items.push({
          id: cm.id,
          date: cm.createdAt,
          type: 'RETIRO_PAPELERIA',
          amount: cm.amount,
          notes: cm.description,
          routeId: cm.routeId,
        });
      }
    });

    return items.sort((a, b) => (b.date > a.date ? 1 : -1));
  }

  /**
   * Obtener Historial de Movimientos de Recaudo e Inyecciones con fecha
   */
  public getRecaudoHistory(routeId?: string): CashMovement[] {
    const isFilter = Boolean(routeId && routeId !== 'ALL');
    return this.cashMovements
      .filter((cm) => {
        if (isFilter && cm.routeId !== routeId) return false;
        return (
          cm.category === 'RECAUDO_OFICINA' ||
          cm.category === 'CAPITAL_INJECTION' ||
          cm.category === 'RETIRO_PAPELERIA'
        );
      })
      .sort((a, b) => (b.createdAt > a.createdAt ? 1 : -1));
  }

  /**
   * Cerrar Jornada y Liquidar Ruta con Arqueo de Caja (Efectivo vs Digital Nequi/Transferencia)
   */
  public async closeDailySettlement(params: {
    cashHandedOver: number;
    openingRouteBase?: number;
    differenceJustification?: string;
    auditedBy?: string;
    payrollDeductionAmount?: number;
    payrollDeductionReason?: string;
    routeId?: string;
    collectorId?: string;
  }): Promise<DailySettlement> {
    const session = this.getActiveSession();
    const effectiveRouteFilter =
      params.routeId && params.routeId !== 'ALL' ? params.routeId : undefined;
    const targetRouteId = effectiveRouteFilter || session.routeId || this.routes[0]?.id || '';
    const targetRouteObj = this.routes.find((r) => r.id === targetRouteId);
    const targetCollectorId =
      params.collectorId ||
      targetRouteObj?.collectorId ||
      session.collectorId ||
      this.users.find((u) => u.role === 'COBRADOR')?.id ||
      this.users[0]?.id ||
      '';

    // Inmutabilidad e idempotencia: jamás permitir liquidar dos veces la misma ruta y fecha.
    const existingSettlement = this.getSettlementForRouteDate(targetRouteId, session.date);
    if (existingSettlement) {
      const nextDayStr = this.computeNextOperatingDateAfterSettlement(session.date, targetRouteId);
      if (this.activeSession?.date === session.date) {
        await this.renewCollectionDayAfterSettlement(nextDayStr, {
          routeId: targetRouteId,
          collectorId: targetCollectorId,
        });
      }
      throw new Error(
        `La jornada del día ${session.date} para esta ruta ya fue liquidada y sellada (Folio #${existingSettlement.id.toUpperCase()}). Por seguridad contable, los cierres son inmutables y no pueden duplicarse.`
      );
    }

    if (params.openingRouteBase !== undefined) {
      await this.setSessionOpeningBase(
        params.openingRouteBase,
        session.date,
        effectiveRouteFilter || targetRouteId
      );
    }

    const metrics = this.getDailyRouteMetrics(session.date, effectiveRouteFilter);
    const collectedCash = metrics.collectedCashToday;
    const collectedTransfers = metrics.collectedDigitalToday;
    const actualCollection = metrics.collectedToday;
    const expectedCollection = metrics.expectedDailyGoal;
    const pendingCollection = Math.max(0, expectedCollection - actualCollection);

    const sessionExpenses = metrics.expensesToday || 0;
    const disbursedToday = metrics.disbursedToday || 0;
    const recaudoRetiradoToday = metrics.recaudoRetiradoToday || 0;
    const openingRouteBase =
      params.openingRouteBase !== undefined
        ? Math.max(0, Math.round(params.openingRouteBase))
        : (metrics.openingRouteBase || 0);

    const reconciliation = calculateDailyCashReconciliation({
      collectedCash,
      openingRouteBase,
      expensesToday: sessionExpenses,
      disbursedToday,
      recaudoRetiradoToday,
    });
    const netCashExpected = reconciliation.cashToHandOver;
    const cashDifference = netCashExpected - params.cashHandedOver;
    if (cashDifference !== 0 && !params.differenceJustification) {
      throw new Error('Es obligatoria una justificación cuando existe diferencia en el arqueo de caja');
    }

    const isMigratedCardLoan = (l: Loan) =>
      Boolean(l.notes?.startsWith('Migrado de cartulina física'));
    const scopedLoans = effectiveRouteFilter
      ? this.loans.filter((l) => (l.routeId || this.routes[0]?.id || '') === effectiveRouteFilter)
      : this.loans;
    const scopedLoanIds = new Set(scopedLoans.map((l) => l.id));

    const todayNewLoans = scopedLoans.filter(
      (l) =>
        l.createdAt.startsWith(session.date) &&
        !l.previousLoanId &&
        l.status !== 'CANCELLED' &&
        !isMigratedCardLoan(l)
    );
    const todayRenewals = this.renewals.filter(
      (r) =>
        r.createdAt.startsWith(session.date) &&
        (!effectiveRouteFilter || scopedLoanIds.has(r.newLoanId))
    );

    const salidasCount = todayNewLoans.length + todayRenewals.length;
    const salidasCapitalPlaced =
      todayNewLoans.reduce((sum, l) => sum + l.principal, 0) +
      todayRenewals.reduce((sum, r) => sum + r.newPrincipal, 0);
    const salidasRefinancedBalance = todayRenewals.reduce(
      (sum, r) => sum + r.previousBalanceDeducted,
      0
    );
    const isPaperworkEnabled = this.officeConfig.paperworkFeeEnabled ?? true;
    const salidasNetCashDisbursed =
      disbursedToday > 0
        ? disbursedToday
        : todayRenewals.reduce((sum, r) => sum + r.actualCashDisbursed, 0) +
          todayNewLoans.reduce(
            (sum, l) =>
              sum +
              (l.principal -
                (isPaperworkEnabled
                  ? calculatePaperworkFee(l.principal, {
                      rate: this.officeConfig.paperworkRate || 5000,
                      base: 100000,
                      calculationMode: 'PROPORTIONAL',
                    })
                  : 0)),
            0
          );

    let justificationText = params.differenceJustification || '';
    if (params.payrollDeductionAmount && params.payrollDeductionAmount > 0) {
      const payrollReason = params.payrollDeductionReason || 'Consumo personal / descuadre cobrador';
      justificationText += ` [DEDUCCIÓN NÓMINA: $${params.payrollDeductionAmount.toLocaleString('es-CO')} (${payrollReason})]`;

      // Registrar movimiento de ajuste para nómina
      const payrollMov: CashMovement = {
        id: `csm-nom-${Date.now()}`,
        routeId: targetRouteId,
        collectorId: targetCollectorId,
        sessionId: session.id,
        type: 'EXPENSE',
        category: 'ADJUSTMENT',
        amount: params.payrollDeductionAmount,
        description: `Deducción nómina: ${payrollReason}`,
        createdAt: new Date().toISOString(),
      };
      this.cashMovements.unshift(payrollMov);
    }

    const settlementId = `set-${Date.now()}`;
    const settlement: DailySettlement = {
      id: settlementId,
      sessionId: session.id,
      date: session.date,
      routeId: targetRouteId,
      collectorId: targetCollectorId,
      plenoCollection: actualCollection,
      expectedCollection,
      actualCollection,
      pendingCollection,
      salidasCount,
      salidasCapitalPlaced,
      salidasRefinancedBalance,
      salidasNetCashDisbursed,
      newLoansCount: todayNewLoans.length,
      newLoansCapitalPlaced: todayNewLoans.reduce((sum, l) => sum + l.principal, 0),
      renewalsCount: todayRenewals.length,
      renewalsCapitalPlaced: todayRenewals.reduce((sum, r) => sum + r.newPrincipal, 0),
      actualCashDisbursedTotal: salidasNetCashDisbursed,
      recoveredDelinquency: 0,
      openingRouteBase: reconciliation.openingRouteBase,
      collectedPlusBase: reconciliation.collectedPlusBase,
      collectedCash,
      collectedTransfers,
      cashHandedOver: params.cashHandedOver,
      cashDifference,
      differenceJustification: justificationText.trim() || undefined,
      closingDisposition: 'KEEP_IN_ROUTE',
      withdrawnToOffice: 0,
      // Al cambiar de fecha el acumulado incluye los pagos digitales. Excluirlos de la base física.
      openingAdjustment: openingRouteBase - (metrics.autoOpeningRouteBase ?? openingRouteBase)
        - cashDifference - collectedTransfers,
      status: 'SETTLED',
      settledAt: new Date().toISOString(),
      auditedBy: params.auditedBy,
    };

    // 1. Guardar la liquidación en el registro histórico inmutable
    this.settlements.unshift(settlement);

    const audit: AuditLog = {
      id: `audit-${Date.now()}`,
      userId: targetCollectorId,
      timestamp: new Date().toISOString(),
      entity: 'SETTLEMENT',
      entityId: settlement.id,
      action: 'CLOSE',
      newValue: JSON.stringify(settlement),
      reason: params.differenceJustification,
    };
    this.auditLogs.unshift(audit);

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.SETTLEMENTS, JSON.stringify(this.settlements)),
      safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements)),
      safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
    ]);

    // 2. REGLA FUNDAMENTAL DE NEGOCIO:
    // El día de cobro se renueva DESPUÉS de realizar la liquidación del día.
    // Al liquidar con éxito la jornada, el sistema renueva la ruta para el siguiente día hábil (Spec 026):
    const nextDayStr = this.computeNextOperatingDateAfterSettlement(session.date, targetRouteId);
    await this.renewCollectionDayAfterSettlement(nextDayStr, {
      routeId: targetRouteId,
      collectorId: targetCollectorId,
    });

    return settlement;
  }

  public getNonPaymentVisits(date?: string): NonPaymentVisit[] {
    if (!date) return [...this.nonPaymentVisits];
    return this.nonPaymentVisits.filter((v) => v.date === date);
  }

  public async recordNonPaymentVisit(visit: Omit<NonPaymentVisit, 'id' | 'createdAt'>): Promise<NonPaymentVisit> {
    const newRecord: NonPaymentVisit = {
      ...visit,
      id: `npv-${Date.now()}-${Math.floor(Math.random() * 1000)}`,
      createdAt: new Date().toISOString(),
    };
    // Reemplaza si ya existía para el mismo cliente en la misma fecha
    this.nonPaymentVisits = this.nonPaymentVisits.filter(
      (v) => !(v.customerId === visit.customerId && v.date === visit.date)
    );
    this.nonPaymentVisits.unshift(newRecord);

    await safeStorage.setItem(STORAGE_KEYS.NON_PAYMENT_VISITS, JSON.stringify(this.nonPaymentVisits));
    this.notify();
    return newRecord;
  }

  public async recordRouteExpense(params: {
    amount: number;
    category: string;
    description: string;
    todayStr: string;
    routeId?: string;
    collectorId?: string;
    callerRole?: UserRole;
  }): Promise<CashMovement> {
    if (params.callerRole === 'COBRADOR' && this.officeConfig.allowCollectorExpenses === false) {
      throw new Error('La oficina desactivó el registro de gastos de ruta para cobradores.');
    }
    const routeId =
      (params.routeId && params.routeId !== 'ALL' ? params.routeId : undefined) ||
      this.activeSession?.routeId ||
      this.routes[0]?.id ||
      '';
    const routeObj = this.routes.find((r) => r.id === routeId);
    const collectorId =
      params.collectorId || routeObj?.collectorId || this.activeSession?.collectorId || 'usr-col-1';

    const movement: CashMovement = {
      id: `csm-${Date.now()}-${Math.floor(Math.random() * 1000)}`,
      routeId,
      collectorId,
      sessionId: this.activeSession?.id,
      type: 'EXPENSE',
      category: 'EXPENSE',
      amount: Math.round(params.amount),
      description: `${params.category}: ${params.description}`.trim(),
      createdAt: `${params.todayStr}T${new Date().toTimeString().split(' ')[0]}Z`,
    };

    this.cashMovements.unshift(movement);
    await safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements));
    this.notify();
    return movement;
  }

  /**
   * Exporta el paquete de sincronización móvil en formato JSON exacto para cartera.db (BigDecimal string safe)
   */
  public exportMobileSyncPackage(todayStr: string): MobileSyncPackage {
    const metrics = this.getDailyRouteMetrics(todayStr);
    const routeId = this.activeSession?.routeId || this.routes[0]?.id || '';
    const collectorId = this.activeSession?.collectorId || this.routes[0]?.collectorId || '';

    return {
      packageVersion: '1.0.0',
      exportedAt: new Date().toISOString(),
      operatingDate: todayStr,
      routeId,
      collectorId,
      metrics,
      payments: this.payments.map((p) => {
        const assocLoan = this.loans.find((l) => l.id === p.loanId);
        return {
          id: p.id,
          idempotencyKey: p.idempotencyKey,
          loanId: p.loanId,
          customerId: p.customerId,
          collectorId: p.collectorId || assocLoan?.collectorId || collectorId,
          routeId: assocLoan?.routeId || routeId,
          amountReceived: Math.round(p.amountReceived).toString(),
          paymentMethod: p.paymentMethod,
          createdAt: p.createdAt,
          notes: p.notes,
          allocations: (p.installmentsBreakdown || []).map((b) => ({
            installmentId: b.installmentId,
            installmentNumber: b.installmentNumber,
            amountApplied: Math.round(b.amountApplied).toString(),
            resultingStatus: b.resultingStatus,
          })),
        };
      }),
      promises: this.promises,
      newCustomers: this.customers,
      newLoans: this.loans,
      installments: this.installments,
      renewals: this.renewals,
      settlements: this.settlements,
      cashMovements: this.cashMovements,
      nonPaymentVisits: this.nonPaymentVisits,
    };
  }

  /**
   * Exporta la copia de seguridad de la ruta cifrada con contraseña y verificación de integridad SHA-256
   */
  public exportEncryptedMobileSyncPackage(todayStr: string, passwordKey: string): string {
    const pkg = this.exportMobileSyncPackage(todayStr);
    const jsonStr = JSON.stringify(pkg, null, 2);
    return encryptBackupData(jsonStr, passwordKey);
  }

  /**
   * Importa un paquete JSON de Ruta (proveniente de cartera.db o respaldo móvil cifrado/plano) y lo persiste en AsyncStorage
   * haciendo merge inteligente por ID para nunca destruir registros existentes.
   */
  public async importMobileSyncPackage(
    rawJson: string,
    passwordKey?: string
  ): Promise<{
    importedCustomers: number;
    importedLoans: number;
  }> {
    let effectiveJson = rawJson.trim();
    if (effectiveJson.includes('kredia_backup_enc_v1')) {
      if (!passwordKey) {
        throw new Error('Esta copia de seguridad está protegida con contraseña. Ingrese la clave para restaurarla.');
      }
      effectiveJson = decryptBackupData(effectiveJson, passwordKey);
    }

    let parsed: any;
    try {
      parsed = JSON.parse(effectiveJson);
    } catch {
      throw new Error('El archivo no contiene un formato JSON válido de respaldo.');
    }

    if (!parsed || typeof parsed !== 'object') {
      throw new Error('Paquete de sincronización vacío o inválido.');
    }

    const mergeById = <T extends { id: string }>(existing: T[], incoming: T[]): T[] => {
      const map = new Map<string, T>();
      for (const item of existing) {
        if (item && item.id) map.set(item.id, item);
      }
      for (const item of incoming) {
        if (item && item.id) {
          const prev = map.get(item.id);
          map.set(item.id, prev ? { ...prev, ...item } : item);
        }
      }
      return Array.from(map.values());
    };

    const incomingCustomers = Array.isArray(parsed.newCustomers)
      ? parsed.newCustomers
      : Array.isArray(parsed.customers)
      ? parsed.customers
      : [];
    if (incomingCustomers.length > 0) {
      this.customers = mergeById(this.customers, incomingCustomers);
    }

    const incomingLoans = Array.isArray(parsed.newLoans)
      ? parsed.newLoans
      : Array.isArray(parsed.loans)
      ? parsed.loans
      : [];
    if (incomingLoans.length > 0) {
      this.loans = mergeById(this.loans, incomingLoans);
    }

    if (Array.isArray(parsed.installments) && parsed.installments.length > 0) {
      this.installments = mergeById(this.installments, parsed.installments);
    }

    if (Array.isArray(parsed.promises) && parsed.promises.length > 0) {
      this.promises = mergeById(this.promises, parsed.promises);
    }

    if (Array.isArray(parsed.renewals) && parsed.renewals.length > 0) {
      this.renewals = mergeById(this.renewals, parsed.renewals);
    }

    if (Array.isArray(parsed.settlements) && parsed.settlements.length > 0) {
      this.settlements = mergeById(this.settlements, parsed.settlements);
    }

    if (Array.isArray(parsed.cashMovements) && parsed.cashMovements.length > 0) {
      this.cashMovements = mergeById(this.cashMovements, parsed.cashMovements);
    }

    if (Array.isArray(parsed.nonPaymentVisits) && parsed.nonPaymentVisits.length > 0) {
      this.nonPaymentVisits = mergeById(this.nonPaymentVisits, parsed.nonPaymentVisits);
    }

    if (Array.isArray(parsed.payments) && parsed.payments.length > 0) {
      const normalizedPayments: Payment[] = parsed.payments.map((p: any) => ({
        id: p.id,
        idempotencyKey: p.idempotencyKey || `idem-${p.id}`,
        loanId: p.loanId,
        customerId: p.customerId,
        collectorId: p.collectorId || parsed.collectorId || 'usr-col-1',
        sessionId: p.sessionId || this.activeSession?.id || 'session-sync',
        amountReceived:
          typeof p.amountReceived === 'string'
            ? Number(p.amountReceived)
            : Number(p.amountReceived || 0),
        paymentMethod: p.paymentMethod || 'CASH',
        installmentsBreakdown: Array.isArray(p.installmentsBreakdown)
          ? p.installmentsBreakdown
          : Array.isArray(p.allocations)
          ? p.allocations.map((a: any) => ({
              installmentId: a.installmentId,
              installmentNumber: a.installmentNumber,
              amountApplied:
                typeof a.amountApplied === 'string'
                  ? Number(a.amountApplied)
                  : Number(a.amountApplied || 0),
              previousPending: 0,
              newPending: 0,
              resultingStatus: a.resultingStatus || 'PAGADA',
            }))
          : [],
        notes: p.notes,
        status: p.status || 'COMPLETED',
        createdAt: p.createdAt || parsed.operatingDate || getLocalTodayStr(),
      }));
      this.payments = mergeById(this.payments, normalizedPayments);
    }

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify(this.customers)),
      safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
      safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
      safeStorage.setItem(STORAGE_KEYS.PROMISES, JSON.stringify(this.promises)),
      safeStorage.setItem(STORAGE_KEYS.RENEWALS, JSON.stringify(this.renewals)),
      safeStorage.setItem(STORAGE_KEYS.SETTLEMENTS, JSON.stringify(this.settlements)),
      safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements)),
      safeStorage.setItem(STORAGE_KEYS.NON_PAYMENT_VISITS, JSON.stringify(this.nonPaymentVisits)),
      safeStorage.setItem(STORAGE_KEYS.PAYMENTS, JSON.stringify(this.payments)),
    ]);

    this.notify();
    return {
      importedCustomers: incomingCustomers.length || this.customers.length,
      importedLoans: incomingLoans.length || this.loans.length,
    };
  }

  /**
   * Exporta la base de datos completa de la cartera a formato JSON estructurado
   * (incluyendo rutas con initialCashBase, usuarios y sesión activa para fidelidad 100%).
   */
  public exportFullBackupJSON(): string {
    const backup = {
      version: '1.1',
      exportedAt: new Date().toISOString(),
      companyName: this.officeConfig.companyName,
      users: this.users,
      routes: this.routes,
      activeSession: this.activeSession,
      customers: this.customers,
      loans: this.loans,
      installments: this.installments,
      payments: this.payments,
      renewals: this.renewals,
      settlements: this.settlements,
      promises: this.promises,
      cashMovements: this.cashMovements,
      nonPaymentVisits: this.nonPaymentVisits,
      auditLogs: this.auditLogs,
      officeConfig: this.officeConfig,
    };
    return JSON.stringify(backup, null, 2);
  }

  /**
   * Restaura la base de datos completa desde un paquete de respaldo JSON
   */
  public async restoreFullBackupJSON(jsonStr: string): Promise<{ customersCount: number; loansCount: number }> {
    let data: any;
    try {
      data = JSON.parse(jsonStr);
    } catch {
      throw new Error('El archivo o texto provisto no contiene un formato JSON válido.');
    }
    if (!data || typeof data !== 'object') {
      throw new Error('El respaldo JSON está vacío o no es un objeto válido.');
    }

    if (Array.isArray(data.users) && data.users.length > 0) this.users = data.users;
    if (Array.isArray(data.routes) && data.routes.length > 0) this.routes = data.routes;
    if (data.activeSession && typeof data.activeSession === 'object') this.activeSession = data.activeSession;
    if (Array.isArray(data.customers)) this.customers = data.customers;
    if (Array.isArray(data.loans)) this.loans = data.loans;
    if (Array.isArray(data.installments)) this.installments = data.installments;
    if (Array.isArray(data.payments)) this.payments = data.payments;
    if (Array.isArray(data.renewals)) this.renewals = data.renewals;
    if (Array.isArray(data.settlements)) this.settlements = data.settlements;
    if (Array.isArray(data.promises)) this.promises = data.promises;
    if (Array.isArray(data.cashMovements)) this.cashMovements = data.cashMovements;
    if (Array.isArray(data.nonPaymentVisits)) this.nonPaymentVisits = data.nonPaymentVisits;
    if (Array.isArray(data.auditLogs)) this.auditLogs = data.auditLogs;
    if (data.officeConfig && typeof data.officeConfig === 'object') this.officeConfig = data.officeConfig;

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.USERS, JSON.stringify(this.users)),
      safeStorage.setItem(STORAGE_KEYS.ROUTES, JSON.stringify(this.routes)),
      safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession)),
      safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify(this.customers)),
      safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
      safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
      safeStorage.setItem(STORAGE_KEYS.PAYMENTS, JSON.stringify(this.payments)),
      safeStorage.setItem(STORAGE_KEYS.RENEWALS, JSON.stringify(this.renewals)),
      safeStorage.setItem(STORAGE_KEYS.SETTLEMENTS, JSON.stringify(this.settlements)),
      safeStorage.setItem(STORAGE_KEYS.PROMISES, JSON.stringify(this.promises)),
      safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements)),
      safeStorage.setItem(STORAGE_KEYS.NON_PAYMENT_VISITS, JSON.stringify(this.nonPaymentVisits)),
      safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
      safeStorage.setItem(STORAGE_KEYS.OFFICE_CONFIG, JSON.stringify(this.officeConfig)),
    ]);

    this.notify();
    return {
      customersCount: this.customers.length,
      loansCount: this.loans.length,
    };
  }

  /**
   * Fase 3: Compactación y Archivado de Cuotas de Créditos Cerrados (PAID / RENEWED / CANCELLED)
   * Mueve las cuotas ya liquidadas a la bóveda fría (@prestamos_mobile_archived_ledger_v1)
   * conservando intactos los encabezados de los préstamos para que el Administrativo, la Base Disponible,
   * la Cartera en Calle y la Papelería permanezcan 100% inalterados.
   */
  public async archiveCompletedHistory(
    daysThreshold: number = 0
  ): Promise<{ archivedInstallmentsCount: number; closedLoansCount: number }> {
    const cutoffDateStr =
      daysThreshold > 0 ? addDaysToDate(getLocalTodayStr(), -daysThreshold) : '9999-12-31';

    const archivableLoanIds = new Set<string>();
    for (const loan of this.loans) {
      if (
        (loan.status === 'PAID' || loan.status === 'RENEWED' || loan.status === 'CANCELLED') &&
        (loan.updatedAt || loan.createdAt) <= cutoffDateStr
      ) {
        archivableLoanIds.add(loan.id);
      }
    }

    if (archivableLoanIds.size === 0) {
      return { archivedInstallmentsCount: 0, closedLoansCount: 0 };
    }

    const toArchive: Installment[] = [];
    const activeInstallments: Installment[] = [];

    for (const inst of this.installments) {
      if (archivableLoanIds.has(inst.loanId) && inst.pendingAmount <= 0) {
        toArchive.push(inst);
      } else {
        activeInstallments.push(inst);
      }
    }

    if (toArchive.length === 0) {
      return { archivedInstallmentsCount: 0, closedLoansCount: archivableLoanIds.size };
    }

    let existingArchive: Installment[] = [];
    try {
      const raw = await safeStorage.getItem(STORAGE_KEYS.ARCHIVED_LEDGER);
      if (raw) {
        const parsed = JSON.parse(raw);
        if (Array.isArray(parsed)) existingArchive = parsed;
      }
    } catch {}

    const mergedArchive = [...existingArchive, ...toArchive];
    this.installments = activeInstallments;

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
      safeStorage.setItem(STORAGE_KEYS.ARCHIVED_LEDGER, JSON.stringify(mergedArchive)),
    ]);

    this.notify();
    return {
      archivedInstallmentsCount: toArchive.length,
      closedLoansCount: archivableLoanIds.size,
    };
  }

  /**
   * Limpia toda la cartera (clientes, préstamos, cuotas, pagos, etc.)
   * dejando el sistema 100% en blanco listo para registrar clientes reales uno a uno.
   */
  public async clearPortfolioToEmpty(): Promise<void> {
    this.customers = [];
    this.loans = [];
    this.installments = [];
    this.payments = [];
    this.renewals = [];
    this.settlements = [];
    this.promises = [];
    this.cashMovements = [];
    this.nonPaymentVisits = [];
    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify([])),
      safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify([])),
      safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify([])),
      safeStorage.setItem(STORAGE_KEYS.PAYMENTS, JSON.stringify([])),
      safeStorage.setItem(STORAGE_KEYS.RENEWALS, JSON.stringify([])),
      safeStorage.setItem(STORAGE_KEYS.SETTLEMENTS, JSON.stringify([])),
      safeStorage.setItem(STORAGE_KEYS.PROMISES, JSON.stringify([])),
      safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify([])),
      safeStorage.setItem(STORAGE_KEYS.NON_PAYMENT_VISITS, JSON.stringify([])),
    ]);
    this.notify();
  }

  /**
   * Restaura los datos semilla de demostración en 1 toque y limpia el almacenamiento local
   */
  public async resetToDemoSeed(): Promise<void> {
    await Promise.all(
      Object.values(STORAGE_KEYS).map((key) => safeStorage.removeItem(key))
    );

    this.users = [...INITIAL_USERS];
    this.routes = [...INITIAL_ROUTES];
    this.customers = [...INITIAL_CUSTOMERS];
    this.loans = [...INITIAL_LOANS];
    this.installments = [...INITIAL_INSTALLMENTS];
    this.activeSession = { ...INITIAL_SESSION };
    this.payments = [];
    this.renewals = [];
    this.settlements = [];
    this.promises = [...INITIAL_PROMISES];
    this.cashMovements = [...INITIAL_CASH_MOVEMENTS];
    this.auditLogs = [];

    this.notify();
  }

  /**
   * Carga el escenario oficial de prueba: 40 clientes y Administrativo de $20.000.000 COP
   */
  public async load20MillionScenario(): Promise<void> {
    await this.resetToDemoSeed();
  }

  /**
   * Ítem 3: Crear nueva Ruta y asignarle cobrador
   */
  public async createRoute(params: {
    name: string;
    code: string;
    collectorId: string;
    description?: string;
  }): Promise<Route> {
    if (!params.name.trim() || !params.code.trim()) {
      throw new Error('El nombre y el código de la ruta son obligatorios.');
    }
    const newRoute: Route = {
      id: `route-${Date.now()}`,
      name: params.name.trim(),
      code: params.code.trim().toUpperCase(),
      collectorId: params.collectorId || 'usr-col-1',
      description: params.description?.trim() || 'Ruta operativa de cobro diario',
      isActive: true,
      createdAt: new Date().toISOString(),
    };
    this.routes.push(newRoute);
    await safeStorage.setItem(STORAGE_KEYS.ROUTES, JSON.stringify(this.routes));
    this.notify();
    return newRoute;
  }

  /**
   * Ítem 1: Sincronización por Red Local Wi-Fi (REST HTTP directo al PC de Oficina)
   */
  public async testOfficeConnection(
    serverUrl?: string
  ): Promise<{ ok: boolean; statusText: string; companyName?: string }> {
    const baseUrl = (serverUrl || this.officeConfig.officeServerUrl || 'http://192.168.1.10:8765')
      .trim()
      .replace(/\/+$/, '');
    const dedupKey = `status:${baseUrl}`;
    const existing = this.inFlightRequests.get(dedupKey);
    if (existing) {
      return existing;
    }
    const promise = (async () => {
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), 5000);
      try {
        const res = await fetch(`${baseUrl}/api/sync/status`, {
          method: 'GET',
          headers: { Accept: 'application/json' },
          signal: controller.signal,
        });
        clearTimeout(timer);
        if (!res.ok) {
          return {
            ok: false,
            statusText: `Servidor respondió HTTP ${res.status}`,
          };
        }
        const data = await res.json().catch(() => ({}));
        return {
          ok: true,
          statusText: data.message || 'Conectado a Oficina Central',
          companyName: data.companyName || this.officeConfig.companyName,
        };
      } catch (err: any) {
        clearTimeout(timer);
        return {
          ok: false,
          statusText:
            err?.name === 'AbortError'
              ? 'Tiempo de espera agotado (5s). Verifique IP y red Wi-Fi.'
              : `No se pudo conectar a ${baseUrl}. Verifique que el PC de Oficina esté encendido en la misma red Wi-Fi.`,
        };
      } finally {
        this.inFlightRequests.delete(dedupKey);
      }
    })();
    this.inFlightRequests.set(dedupKey, promise);
    return promise;
  }

  public async pushSyncToOfficeServer(
    serverUrl: string | undefined,
    todayStr: string
  ): Promise<{ ok: boolean; message: string }> {
    const baseUrl = (serverUrl || this.officeConfig.officeServerUrl || 'http://192.168.1.10:8765')
      .trim()
      .replace(/\/+$/, '');
    const payload = this.exportMobileSyncPackage(todayStr);
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 8000);
    try {
      const res = await fetch(`${baseUrl}/api/sync/push`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Accept: 'application/json',
        },
        body: JSON.stringify(payload),
        signal: controller.signal,
      });
      clearTimeout(timer);
      if (!res.ok) {
        const errText = await res.text().catch(() => '');
        throw new Error(`Error HTTP ${res.status}: ${errText || 'Rechazado por el servidor'}`);
      }
      const data = await res.json().catch(() => ({}));
      await this.updateOfficeConfig({ officeServerUrl: baseUrl });
      return {
        ok: true,
        message:
          data.message ||
          `Recaudo del día (${payload.payments.length} cobros y ${payload.newLoans.length} créditos) enviado exitosamente al PC de Oficina.`,
      };
    } catch (err: any) {
      clearTimeout(timer);
      throw new Error(
        err?.name === 'AbortError'
          ? 'Tiempo de espera agotado al enviar datos al PC de Oficina.'
          : err?.message || 'Error de red al enviar paquete al PC de Oficina.'
      );
    }
  }

  public async pullRouteFromOfficeServer(
    serverUrl: string | undefined,
    routeId?: string,
    limit: number = 500,
    offset: number = 0
  ): Promise<{ importedCustomers: number; importedLoans: number }> {
    const baseUrl = (serverUrl || this.officeConfig.officeServerUrl || 'http://192.168.1.10:8765')
      .trim()
      .replace(/\/+$/, '');
    const params: string[] = [];
    if (routeId && routeId !== 'ALL') {
      params.push(`routeId=${encodeURIComponent(routeId)}`);
    }
    params.push(`limit=${Math.max(1, limit)}`);
    params.push(`offset=${Math.max(0, offset)}`);
    const query = params.length > 0 ? `?${params.join('&')}` : '';

    const dedupKey = `pull:${baseUrl}:${query}`;
    const existing = this.inFlightRequests.get(dedupKey);
    if (existing) {
      return existing;
    }

    const promise = (async () => {
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), 8000);
      try {
        const res = await fetch(`${baseUrl}/api/sync/pull${query}`, {
          method: 'GET',
          headers: { Accept: 'application/json' },
          signal: controller.signal,
        });
        clearTimeout(timer);
        if (!res.ok) {
          throw new Error(`El servidor de Oficina respondió HTTP ${res.status}`);
        }
        const rawText = await res.text();
        const result = await this.importMobileSyncPackage(rawText);
        await this.updateOfficeConfig({ officeServerUrl: baseUrl });
        return result;
      } catch (err: any) {
        clearTimeout(timer);
        throw new Error(
          err?.name === 'AbortError'
            ? 'Tiempo de espera agotado al descargar cartera desde el PC de Oficina.'
            : err?.message || 'Error al descargar cartera desde el PC de Oficina.'
        );
      } finally {
        this.inFlightRequests.delete(dedupKey);
      }
    })();

    this.inFlightRequests.set(dedupKey, promise);
    return promise;
  }

  /**
   * Ítem 5: Reverso / Anulación Auditada de Abono (EXCLUSIVO ADMIN y SUPERVISOR)
   * Prohibido para el rol COBRADOR / COLLECTOR.
   */
  public async reversePayment(params: {
    paymentId: string;
    reason: string;
    userRole: UserRole;
    userId: string;
    todayStr: string;
  }): Promise<{ reversedPayment: Payment; updatedLoan: Loan }> {
    const isAuthorized =
      params.userRole === 'ADMIN' ||
      params.userRole === 'SUPERVISOR' ||
      params.userRole === 'SUPER_ADMIN';
    if (!isAuthorized) {
      throw new Error(
        'Acceso denegado: La anulación o reverso de abonos es exclusiva para el Administrador o Supervisor.'
      );
    }

    const cleanReason = (params.reason || '').trim();
    if (cleanReason.length < 5) {
      throw new Error(
        'Debe ingresar un motivo de auditoría válido (mínimo 5 caracteres) para anular el abono.'
      );
    }

    const paymentIdx = this.payments.findIndex((p) => p.id === params.paymentId);
    if (paymentIdx === -1) {
      throw new Error('El abono especificado no existe.');
    }

    const payment = this.payments[paymentIdx];
    if (payment.status === 'REVERSED' || payment.status === 'ANNULLED') {
      throw new Error('Este abono ya fue anulado previamente.');
    }
    const alreadyHasReversalMovement = this.cashMovements.some(
      (cm) => cm.category === 'PAYMENT_REVERSAL' && cm.referenceId === payment.id
    );
    if (alreadyHasReversalMovement) {
      throw new Error('Este abono ya cuenta con un movimiento de reverso registrado.');
    }

    const loanIdx = this.loans.findIndex((l) => l.id === payment.loanId);
    if (loanIdx === -1) {
      throw new Error('No se encontró el crédito asociado a este abono.');
    }
    const loan = this.loans[loanIdx];
    if (loan.status === 'RENEWED' || loan.status === 'CANCELLED') {
      throw new Error(
        'Este crédito ya fue renovado o anulado y requiere corrección auditable de esa operación.'
      );
    }

    const paymentDateStr = (payment.createdAt || '').slice(0, 10);
    if (
      paymentDateStr &&
      this.settlements.some(
        (s) => s.routeId === loan.routeId && s.status === 'SETTLED' && s.date === paymentDateStr
      )
    ) {
      throw new Error(
        `No se puede anular este abono porque la jornada ${paymentDateStr} ya fue liquidada y cerrada.`
      );
    }

    const remainingCompletedPaymentsOnLoan = this.payments.filter(
      (p) => p.id !== payment.id && p.loanId === loan.id && p.status === 'COMPLETED'
    );
    const resolveRemainingLastPaymentDate = (
      inst: Installment,
      newPaid: number
    ): string | undefined => {
      if (newPaid <= 0) return undefined;
      let latestForInst = '';
      for (const other of remainingCompletedPaymentsOnLoan) {
        const touched = (other.installmentsBreakdown || []).some(
          (b) => b.installmentId === inst.id && b.amountApplied > 0
        );
        if (touched) {
          const d = (other.createdAt || '').slice(0, 10);
          if (d > latestForInst) latestForInst = d;
        }
      }
      if (latestForInst) return latestForInst;
      if (inst.lastPaymentDate && inst.lastPaymentDate !== paymentDateStr) {
        return inst.lastPaymentDate;
      }
      let latestOnLoan = '';
      for (const other of remainingCompletedPaymentsOnLoan) {
        const d = (other.createdAt || '').slice(0, 10);
        if (d > latestOnLoan) latestOnLoan = d;
      }
      return latestOnLoan || undefined;
    };

    // Revertir los montos aplicados en cada cuota afectada
    const breakdownMap = new Map<string, number>();
    for (const item of payment.installmentsBreakdown || []) {
      breakdownMap.set(
        item.installmentId,
        (breakdownMap.get(item.installmentId) || 0) + item.amountApplied
      );
    }

    this.installments = this.installments.map((inst) => {
      if (inst.loanId !== loan.id) return inst;
      const appliedToRevert = breakdownMap.get(inst.id) || 0;
      if (appliedToRevert <= 0) return inst;

      const newPaid = Math.max(0, inst.paidAmount - appliedToRevert);
      const newPending = Math.min(inst.expectedAmount, inst.expectedAmount - newPaid);
      let newStatus = inst.status;
      if (newPaid <= 0) {
        newStatus = inst.dueDate < params.todayStr ? 'VENCIDA' : 'PENDIENTE';
      } else if (newPending > 0) {
        newStatus = 'PARCIAL';
      } else {
        newStatus = 'PAGADA';
      }

      return {
        ...inst,
        paidAmount: newPaid,
        pendingAmount: newPending,
        status: newStatus,
        lastPaymentDate: resolveRemainingLastPaymentDate(inst, newPaid),
      };
    });

    // Si no tenía desglose por cuotas, revertir sobre las últimas cuotas pagadas del préstamo
    if (breakdownMap.size === 0 && payment.amountReceived > 0) {
      let remainingToRevert = payment.amountReceived;
      const loanInstallmentsDesc = this.installments
        .filter((i) => i.loanId === loan.id && i.paidAmount > 0)
        .sort((a, b) => b.installmentNumber - a.installmentNumber);

      const revertIds = new Map<string, number>();
      for (const inst of loanInstallmentsDesc) {
        if (remainingToRevert <= 0) break;
        const revertHere = Math.min(inst.paidAmount, remainingToRevert);
        revertIds.set(inst.id, revertHere);
        remainingToRevert -= revertHere;
      }

      this.installments = this.installments.map((inst) => {
        const rev = revertIds.get(inst.id);
        if (!rev) return inst;
        const newPaid = Math.max(0, inst.paidAmount - rev);
        const newPending = Math.min(inst.expectedAmount, inst.expectedAmount - newPaid);
        const newStatus =
          newPaid <= 0
            ? inst.dueDate < params.todayStr
              ? 'VENCIDA'
              : 'PENDIENTE'
            : newPending > 0
            ? 'PARCIAL'
            : 'PAGADA';
        return {
          ...inst,
          paidAmount: newPaid,
          pendingAmount: newPending,
          status: newStatus,
          lastPaymentDate: resolveRemainingLastPaymentDate(inst, newPaid),
        };
      });
    }

    // Recalcular estado del préstamo (si estaba COMPLETED y ahora debe saldo, vuelve a ACTIVE)
    const remainingPending = this.installments
      .filter((i) => i.loanId === loan.id)
      .reduce((sum, i) => sum + i.pendingAmount, 0);

    const updatedLoan: Loan = {
      ...loan,
      status: remainingPending > 0 ? 'ACTIVE' : loan.status,
      updatedAt: params.todayStr,
    };
    this.loans[loanIdx] = updatedLoan;

    const reversedPayment: Payment = {
      ...payment,
      status: 'REVERSED',
      notes: `${payment.notes ? payment.notes + ' | ' : ''}[ANULADO por ${params.userRole}: ${cleanReason}]`,
    };
    this.payments[paymentIdx] = reversedPayment;

    // Ajustar el total cobrado en la sesión activa si el abono pertenecía a la jornada actual
    let sessionUpdated = false;
    if (
      this.activeSession &&
      ((payment.sessionId && this.activeSession.id === payment.sessionId) ||
        (paymentDateStr &&
          this.activeSession.date === paymentDateStr &&
          this.activeSession.routeId === loan.routeId))
    ) {
      this.activeSession = {
        ...this.activeSession,
        collectedAmount: Math.max(0, (this.activeSession.collectedAmount || 0) - payment.amountReceived),
      };
      sessionUpdated = true;
    }

    // Registrar movimiento compensatorio en caja (hora local Colombia sin sufijo Z erróneo)
    const nowTimeStr = new Date().toTimeString().split(' ')[0] || '12:00:00';
    const reversalMovement: CashMovement = {
      id: `csm-rev-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
      routeId: loan.routeId,
      collectorId: params.userId,
      sessionId: this.activeSession?.id,
      type: 'EXPENSE',
      category: 'PAYMENT_REVERSAL',
      amount: payment.amountReceived,
      referenceId: payment.id,
      description: `Reverso auditado de abono (${loan.loanNumber}): ${cleanReason}`,
      createdAt: `${params.todayStr} ${nowTimeStr}`,
    };
    this.cashMovements.unshift(reversalMovement);

    // Registrar en log de auditoría inmutable
    const audit: AuditLog = {
      id: `audit-rev-pay-${Date.now()}`,
      userId: params.userId,
      timestamp: new Date().toISOString(),
      entity: 'PAYMENT',
      entityId: payment.id,
      action: 'ANNUL',
      previousValue: JSON.stringify(payment),
      newValue: JSON.stringify(reversedPayment),
      reason: `[${params.userRole}] ${cleanReason}`,
    };
    this.auditLogs.unshift(audit);

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.PAYMENTS, JSON.stringify(this.payments)),
      safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
      safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
      safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements)),
      safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
      ...(sessionUpdated && this.activeSession
        ? [safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession))]
        : []),
    ]);

    this.notify();
    return { reversedPayment, updatedLoan };
  }

  /**
   * Ítem 5: Anulación Auditada de Crédito mal desembolsado (EXCLUSIVO ADMIN y SUPERVISOR)
   * Prohibido para el rol COBRADOR / COLLECTOR.
   */
  public async cancelLoan(params: {
    loanId: string;
    reason: string;
    userRole: UserRole;
    userId: string;
    todayStr: string;
  }): Promise<Loan> {
    const isAuthorized =
      params.userRole === 'ADMIN' ||
      params.userRole === 'SUPERVISOR' ||
      params.userRole === 'SUPER_ADMIN';
    if (!isAuthorized) {
      throw new Error(
        'Acceso denegado: La anulación de créditos es exclusiva para el Administrador o Supervisor.'
      );
    }

    const cleanReason = (params.reason || '').trim();
    if (cleanReason.length < 5) {
      throw new Error(
        'Debe ingresar un motivo de auditoría válido (mínimo 5 caracteres) para anular el crédito.'
      );
    }

    const loanIdx = this.loans.findIndex((l) => l.id === params.loanId);
    if (loanIdx === -1) {
      throw new Error('El crédito especificado no existe.');
    }

    const loan = this.loans[loanIdx];
    if (loan.status === 'CANCELLED') {
      throw new Error('Este crédito ya se encuentra anulado.');
    }
    if (loan.status === 'PAID' || loan.status === 'RENEWED') {
      throw new Error('No se puede anular un crédito ya pagado o renovado.');
    }
    if (loan.previousLoanId) {
      throw new Error(
        'Este crédito proviene de una renovación y requiere corrección contable de ambos contratos.'
      );
    }

    const completedPaymentsOnLoan = this.payments.filter(
      (p) => p.loanId === loan.id && p.status === 'COMPLETED'
    );
    if (completedPaymentsOnLoan.length > 0) {
      throw new Error(
        `El crédito tiene ${completedPaymentsOnLoan.length} abono(s) aplicado(s). Reversa primero los abonos antes de anular el crédito.`
      );
    }

    const isMigrated = Boolean(
      loan.notes?.startsWith('Migrado de cartulina física') ||
        loan.notes?.startsWith('Migrado de cartulina fisica')
    );
    const loanInsts = this.installments.filter((i) => i.loanId === loan.id);
    if (isMigrated && loanInsts.some((i) => (i.paidAmount || 0) > 0)) {
      throw new Error(
        'No se puede anular una cartulina migrada con cuotas ya cobradas en papel porque afectaría la Base histórica.'
      );
    }

    const loanDateStr = (loan.createdAt || loan.startDate || '').slice(0, 10);
    if (
      !isMigrated &&
      loanDateStr &&
      this.settlements.some(
        (s) => s.routeId === loan.routeId && s.status === 'SETTLED' && s.date === loanDateStr
      )
    ) {
      throw new Error(
        `No se puede anular este crédito porque la jornada ${loanDateStr} ya fue liquidada y cerrada.`
      );
    }

    const updatedLoan: Loan = {
      ...loan,
      status: 'CANCELLED',
      notes: `${loan.notes ? loan.notes + ' | ' : ''}[ANULADO por ${params.userRole}: ${cleanReason}]`,
      updatedAt: params.todayStr,
    };
    this.loans[loanIdx] = updatedLoan;

    // Dejar las cuotas con saldo pendiente en 0 para que no sumen a cartera activa en la calle
    this.installments = this.installments.map((inst) =>
      inst.loanId === loan.id
        ? {
            ...inst,
            pendingAmount: 0,
          }
        : inst
    );

    // Revertir salida de caja por el desembolso anulado (exacto al movimiento original, sin inventar efectivo en migraciones)
    const alreadyHasCancelMov = this.cashMovements.some(
      (cm) => cm.category === 'LOAN_CANCELLATION' && cm.referenceId === loan.id
    );
    if (!isMigrated && !alreadyHasCancelMov) {
      const originalDisbMov = this.cashMovements.find(
        (cm) =>
          cm.type === 'EXPENSE' &&
          cm.category === 'LOAN_DISBURSEMENT' &&
          cm.referenceId === loan.id
      );
      let netDisbursedToRestore: number;
      if (originalDisbMov && Number.isFinite(originalDisbMov.amount)) {
        netDisbursedToRestore = Math.max(0, originalDisbMov.amount);
      } else {
        const isPaperworkEnabled = this.officeConfig.paperworkFeeEnabled ?? true;
        const paperworkFee = isPaperworkEnabled
          ? calculatePaperworkFee(loan.principal, {
              rate: this.officeConfig.paperworkRate || 5000,
              base: 100000,
              calculationMode: 'PROPORTIONAL',
            })
          : 0;
        netDisbursedToRestore = Math.max(0, loan.principal - paperworkFee);
      }

      if (netDisbursedToRestore > 0) {
        const cancelMovement: CashMovement = {
          id: `csm-can-${Date.now()}-${Math.random().toString(36).slice(2, 5)}`,
          routeId: loan.routeId,
          collectorId: params.userId,
          sessionId: this.activeSession?.id,
          type: 'INCOME',
          category: 'LOAN_CANCELLATION',
          amount: netDisbursedToRestore,
          referenceId: loan.id,
          description: `Reintegro a caja por anulación de crédito ${loan.loanNumber}: ${cleanReason}`,
          createdAt: `${params.todayStr} ${new Date().toLocaleTimeString('es-CO', {
            hour12: false,
            timeZone: 'America/Bogota',
          })}`,
        };
        this.cashMovements.unshift(cancelMovement);
      }
    }

    const audit: AuditLog = {
      id: `audit-can-loan-${Date.now()}`,
      userId: params.userId,
      timestamp: new Date().toISOString(),
      entity: 'LOAN',
      entityId: loan.id,
      action: 'ANNUL',
      previousValue: JSON.stringify(loan),
      newValue: JSON.stringify(updatedLoan),
      reason: `[${params.userRole}] ${cleanReason}`,
    };
    this.auditLogs.unshift(audit);

    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
      safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
      safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements)),
      safeStorage.setItem(STORAGE_KEYS.AUDIT_LOGS, JSON.stringify(this.auditLogs)),
    ]);

    this.notify();
    return updatedLoan;
  }

  /**
   * Ítem 6: Reordenar cliente hacia arriba o abajo en su ruta (/)
   */
  public async reorderRouteCustomer(
    customerId: string,
    direction: 'UP' | 'DOWN',
    isCollector: boolean = false
  ): Promise<void> {
    if (isCollector && !this.officeConfig.allowRouteReorder) {
      throw new Error(
        'La política de Oficina actual no permite que el cobrador reordene la ruta. Solicite autorización al Administrador o Supervisor.'
      );
    }

    const target = this.customers.find((c) => c.id === customerId);
    if (!target) return;

    const routeCustomers = this.customers
      .filter((c) => c.routeId === target.routeId)
      .sort((a, b) => (a.orderIndex ?? 999) - (b.orderIndex ?? 999));

    const currentIdx = routeCustomers.findIndex((c) => c.id === customerId);
    if (currentIdx === -1) return;

    const swapIdx = direction === 'UP' ? currentIdx - 1 : currentIdx + 1;
    if (swapIdx < 0 || swapIdx >= routeCustomers.length) return;

    const temp = routeCustomers[currentIdx];
    routeCustomers[currentIdx] = routeCustomers[swapIdx];
    routeCustomers[swapIdx] = temp;

    const orderMap = new Map<string, number>();
    routeCustomers.forEach((c, idx) => {
      orderMap.set(c.id, idx + 1);
    });

    this.customers = this.customers.map((c) =>
      orderMap.has(c.id) ? { ...c, orderIndex: orderMap.get(c.id)! } : c
    );

    await safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify(this.customers));
    this.notify();
  }

  /**
   * Ítem 6: Auto-Ordenar Ruta Inteligente por Prioridad Operativa:
   * 1) En Mora (Mayor número de días / saldo en mora primero)
   * 2) Cuota que vence Hoy
   * 3) Promesas de pago activas
   * 4) Al día / Ya visitados hoy
   */
  public async autoSortRouteByPriority(
    todayStr: string,
    routeIdFilter?: string,
    isCollector: boolean = false
  ): Promise<void> {
    if (isCollector && !this.officeConfig.allowRouteReorder) {
      throw new Error(
        'La política de Oficina actual no permite que el cobrador reordene la ruta. Solicite autorización al Administrador o Supervisor.'
      );
    }

    const targetRoutes =
      routeIdFilter && routeIdFilter !== 'ALL'
        ? [routeIdFilter]
        : Array.from(new Set(this.customers.map((c) => c.routeId)));

    const updatedOrderMap = new Map<string, number>();

    for (const rId of targetRoutes) {
      const routeCusts = this.customers.filter((c) => c.routeId === rId);
      const scored = routeCusts.map((cust) => {
        const activeLoan = this.loans.find(
          (l) => l.customerId === cust.id && l.status === 'ACTIVE'
        );
        if (!activeLoan) {
          return { cust, priorityGroup: 5, overdueAmount: 0 };
        }
        const loanInsts = this.installments.filter((i) => i.loanId === activeLoan.id);
        const delinq = calculateDelinquencyMetrics(loanInsts, todayStr);
        const paidToday = this.payments.some(
          (p) =>
            p.loanId === activeLoan.id &&
            p.status === 'COMPLETED' &&
            p.createdAt.startsWith(todayStr)
        );
        const hasTodayInst = loanInsts.some(
          (i) => i.dueDate === todayStr && i.pendingAmount > 0
        );
        const hasActivePromise = this.promises.some(
          (pr) => pr.loanId === activeLoan.id && pr.status === 'PENDIENTE'
        );

        let priorityGroup = 4;
        if (paidToday) {
          priorityGroup = 4;
        } else if (delinq.hasDelinquency) {
          priorityGroup = 1;
        } else if (hasTodayInst) {
          priorityGroup = 2;
        } else if (hasActivePromise) {
          priorityGroup = 3;
        }

        return {
          cust,
          priorityGroup,
          overdueAmount: delinq.overdueAmount,
        };
      });

      scored.sort((a, b) => {
        if (a.priorityGroup !== b.priorityGroup) {
          return a.priorityGroup - b.priorityGroup;
        }
        if (b.overdueAmount !== a.overdueAmount) {
          return b.overdueAmount - a.overdueAmount;
        }
        return (a.cust.orderIndex ?? 999) - (b.cust.orderIndex ?? 999);
      });

      scored.forEach((item, idx) => {
        updatedOrderMap.set(item.cust.id, idx + 1);
      });
    }

    this.customers = this.customers.map((c) =>
      updatedOrderMap.has(c.id) ? { ...c, orderIndex: updatedOrderMap.get(c.id)! } : c
    );

    await safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify(this.customers));
    this.notify();
  }

  /**
   * Ítem 4: Exportación de Reporte Contable Estructurado en Excel (.csv con UTF-8 BOM y separador ;)
   */
  public generateAccountingReportCSV(todayStr: string, routeIdFilter?: string): string {
    const BOM = '\uFEFF';
    const sep = ';';
    const clean = (val: string | number | undefined | null): string => {
      if (val === undefined || val === null) return '';
      return String(val).replace(/;/g, ',').replace(/[\r\n]+/g, ' ').trim();
    };

    const filterByRoute = Boolean(routeIdFilter && routeIdFilter !== 'ALL');
    const metrics = this.getDailyRouteMetrics(todayStr, routeIdFilter);
    const scopedLoans = filterByRoute
      ? this.loans.filter((l) => l.routeId === routeIdFilter)
      : this.loans;
    const scopedLoanIds = new Set(scopedLoans.map((l) => l.id));
    const scopedPayments = this.payments.filter(
      (p) => !filterByRoute || scopedLoanIds.has(p.loanId)
    );
    const scopedCashMovements = filterByRoute
      ? this.cashMovements.filter((cm) => this.matchesRouteFilter(cm.routeId, routeIdFilter!))
      : this.cashMovements;

    const activeLoans = scopedLoans.filter((l) => l.status === 'ACTIVE');
    const totalPrincipalPlaced = activeLoans.reduce((s, l) => s + l.principal, 0);
    const totalExpectedInterest = activeLoans.reduce((s, l) => s + l.interestAmount, 0);
    const isPaperworkEnabled = this.officeConfig.paperworkFeeEnabled ?? true;
    const totalPaperworkGenerated = isPaperworkEnabled
      ? activeLoans.reduce(
          (s, l) =>
            s +
            calculatePaperworkFee(l.principal, {
              rate: this.officeConfig.paperworkRate || 5000,
              base: 100000,
              calculationMode: 'PROPORTIONAL',
            }),
          0
        )
      : 0;

    const lines: string[] = [];

    // SECCIÓN 1: RESUMEN EJECUTIVO DE RENTABILIDAD
    lines.push(`REPORTE CONTABLE ESTRUCTURADO - ${clean(this.officeConfig.companyName)}`);
    lines.push(`NIT${sep}${clean(this.officeConfig.taxId)}${sep}Fecha Operativa${sep}${todayStr}${sep}Filtro Ruta${sep}${filterByRoute ? routeIdFilter : 'TODAS LAS RUTAS'}`);
    lines.push('');
    lines.push('1. RESUMEN EJECUTIVO DE RENTABILIDAD Y CAJA');
    lines.push(['Indicador Financiero', 'Valor (COP)', 'Detalle Operativo'].join(sep));
    lines.push(['Administrativo Total de Ruta', metrics.totalAdministrativeCapital, 'Cartera Activa en Calle + Efectivo Disponible en Base'].join(sep));
    lines.push(['Cartera Activa en la Calle (Saldo Pendiente)', metrics.activeCapitalInStreet, `${activeLoans.length} creditos activos`].join(sep));
    lines.push(['Capital Principal Colocado (Activos)', totalPrincipalPlaced, 'Suma de capitales base'].join(sep));
    lines.push(['Utilidad Proyectada por Intereses (20%)', totalExpectedInterest, 'Intereses sobre creditos activos'].join(sep));
    lines.push(['Ingresos por Papeleria', totalPaperworkGenerated, 'Papeleria descontada en desembolsos'].join(sep));
    lines.push(['Cobrado Hoy (Pleno Total)', metrics.collectedToday, `Efectivo: ${metrics.collectedCashToday} | Digital: ${metrics.collectedDigitalToday}`].join(sep));
    lines.push(['Salidas / Desembolsos Hoy', metrics.disbursedToday, `${metrics.salidasCount} operaciones hoy`].join(sep));
    lines.push(['Gastos Operativos de Ruta Hoy', metrics.expensesToday, 'Gastos registrados en jornada'].join(sep));
    lines.push(['Recaudo Retirado a Oficina Hoy', metrics.recaudoRetiradoToday, 'Transferencia de base a oficina'].join(sep));
    lines.push(['Efectivo Disponible en Mano (Base Actual)', metrics.cashAvailableInHand, 'Arqueo esperado en efectivo'].join(sep));
    lines.push(['Cartera Vencida Acumulada (Mora)', metrics.overdueTotalAmount, `${metrics.overdueCustomersCount} clientes con atraso`].join(sep));
    lines.push('');

    // SECCIÓN 2: CARTERA ACTIVA Y VENCIDA POR CLIENTE
    lines.push('2. DETALLE DE CARTERA ACTIVA Y MOROSIDAD');
    lines.push(
      [
        'Ruta',
        'Orden',
        'Credito No.',
        'Cliente',
        'Cedula',
        'Telefono',
        'Capital Prestado',
        'Total Pactado',
        'Valor Cuota',
        'Saldo Pendiente',
        'Cuotas Vencidas',
        'Monto en Mora',
        'Estado Credito',
      ].join(sep)
    );

    for (const loan of scopedLoans) {
      const cust = this.customers.find((c) => c.id === loan.customerId);
      const route = this.routes.find((r) => r.id === loan.routeId);
      const loanInsts = this.installments.filter((i) => i.loanId === loan.id);
      const pendingBalance = loanInsts.reduce((s, i) => s + i.pendingAmount, 0);
      const delinq = calculateDelinquencyMetrics(loanInsts, todayStr);

      lines.push(
        [
          clean(route?.name || loan.routeId),
          cust?.orderIndex ?? 0,
          clean(loan.loanNumber),
          clean(cust?.fullName || loan.customerId),
          clean(cust?.documentNumber || ''),
          clean(cust?.phone || ''),
          loan.principal,
          loan.totalAgreed,
          loan.installmentAmount,
          pendingBalance,
          delinq.overdueInstallmentsCount,
          delinq.overdueAmount,
          clean(loan.status),
        ].join(sep)
      );
    }
    lines.push('');

    // SECCIÓN 3: HISTORIAL DE ABONOS Y REVERSOS AUDITADOS
    lines.push('3. HISTORIAL DE ABONOS Y COBROS');
    lines.push(
      [
        'ID Abono',
        'Fecha y Hora',
        'Credito No.',
        'Cliente',
        'Monto Recibido (COP)',
        'Medio de Pago',
        'Estado',
        'Observaciones / Auditoria',
      ].join(sep)
    );

    for (const pay of scopedPayments) {
      const loan = this.loans.find((l) => l.id === pay.loanId);
      const cust = this.customers.find((c) => c.id === pay.customerId);
      lines.push(
        [
          clean(pay.id),
          clean(pay.createdAt),
          clean(loan?.loanNumber || pay.loanId),
          clean(cust?.fullName || pay.customerId),
          pay.amountReceived,
          clean(pay.paymentMethod),
          clean(pay.status),
          clean(pay.notes || ''),
        ].join(sep)
      );
    }
    lines.push('');

    // SECCIÓN 4: FLUJO DE CAJA Y GASTOS DE RUTA
    lines.push('4. LIBRO MAYOR DE MOVIMIENTOS DE CAJA');
    lines.push(
      ['ID Movimiento', 'Fecha', 'Ruta', 'Tipo', 'Categoria', 'Monto (COP)', 'Descripcion'].join(sep)
    );
    for (const cm of scopedCashMovements) {
      const route = this.routes.find((r) => r.id === cm.routeId);
      lines.push(
        [
          clean(cm.id),
          clean(cm.createdAt),
          clean(route?.name || cm.routeId),
          clean(cm.type),
          clean(cm.category),
          cm.amount,
          clean(cm.description),
        ].join(sep)
      );
    }

    return BOM + lines.join('\r\n');
  }

  public async resetToCleanProduction(): Promise<void> {
    this.customers = [];
    this.loans = [];
    this.installments = [];
    this.payments = [];
    this.renewals = [];
    this.settlements = [];
    this.promises = [];
    this.cashMovements = [];
    this.nonPaymentVisits = [];
    this.activeSession = {
      id: `ses-${getLocalTodayStr()}`,
      routeId: this.routes[0]?.id || '',
      date: getLocalTodayStr(),
      collectorId: this.routes[0]?.collectorId || this.users.find((u) => u.role === 'COBRADOR')?.id || '',
      status: 'OPEN',
      startTime: '07:30:00',
      expectedCollection: 0,
      collectedAmount: 0,
      expectedCustomersCount: 0,
      visitedCustomersCount: 0,
      notes: 'Operación limpia iniciada',
    };
    await Promise.all([
      safeStorage.setItem(STORAGE_KEYS.CUSTOMERS, JSON.stringify(this.customers)),
      safeStorage.setItem(STORAGE_KEYS.LOANS, JSON.stringify(this.loans)),
      safeStorage.setItem(STORAGE_KEYS.INSTALLMENTS, JSON.stringify(this.installments)),
      safeStorage.setItem(STORAGE_KEYS.PAYMENTS, JSON.stringify(this.payments)),
      safeStorage.setItem(STORAGE_KEYS.RENEWALS, JSON.stringify(this.renewals)),
      safeStorage.setItem(STORAGE_KEYS.SETTLEMENTS, JSON.stringify(this.settlements)),
      safeStorage.setItem(STORAGE_KEYS.PROMISES, JSON.stringify(this.promises)),
      safeStorage.setItem(STORAGE_KEYS.CASH_MOVEMENTS, JSON.stringify(this.cashMovements)),
      safeStorage.setItem(STORAGE_KEYS.SESSION, JSON.stringify(this.activeSession)),
    ]);
    this.notify();
  }

  /**
   * Restablecimiento integral de fábrica (Factory Reset):
   * Purga absolutamente todas las claves locales para actualizar dispositivos con versiones heredadas corruptas.
   */
  public async factoryResetAll(): Promise<void> {
    await Promise.all(Object.values(STORAGE_KEYS).map((k) => safeStorage.removeItem(k)));
    this.users = [];
    this.routes = [];
    this.customers = [];
    this.loans = [];
    this.installments = [];
    this.payments = [];
    this.renewals = [];
    this.settlements = [];
    this.promises = [];
    this.cashMovements = [];
    this.nonPaymentVisits = [];
    this.auditLogs = [];
    this.pendingDeletedCustomerIds = [];
    this.officeConfig = { ...DEFAULT_OFFICE_CONFIG, isSetupCompleted: false, companyName: '' };
    this.activeSession = null;
    this.notify();
  }
}

export const localStore = new LocalStore();
export { safeStorage };
