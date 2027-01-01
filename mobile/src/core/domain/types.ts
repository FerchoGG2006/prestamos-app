/**
 * DOMAIN TYPES - SISTEMA MÓVIL DE GESTIÓN DE CARTERA Y COBROS
 * Definición estricta de entidades de dominio financiero y operativo (Offline-First).
 */

export type UserRole = 'SUPER_ADMIN' | 'ADMIN' | 'SUPERVISOR' | 'COBRADOR' | 'COLLECTOR';

export type CustomerStatus = 'ACTIVE' | 'INACTIVE' | 'BLOCKED';

export type LoanStatus = 'ACTIVE' | 'PAID' | 'RENEWED' | 'DEFAULTED' | 'CANCELLED';

export type InstallmentStatus =
  | 'PENDIENTE'   // No vencida, saldo total pendiente
  | 'PARCIAL'     // Abonada parcialmente, conserva número y fecha
  | 'PAGADA'      // Pagada en o antes de su fecha pactada
  | 'ADELANTADA'  // Pagada con anticipación antes de su fecha de exigibilidad
  | 'VENCIDA';    // Fecha de vencimiento superada sin pago total

export type PaymentMethod = 'CASH' | 'NEQUI' | 'TRANSFER' | 'OTHER';

export type PaymentStatus = 'COMPLETED' | 'ANNULLED' | 'REVERSED';

export type PromiseStatus = 'PENDIENTE' | 'CUMPLIDA' | 'INCUMPLIDA' | 'CANCELADA';

export type SessionStatus = 'OPEN' | 'CLOSED';

export type LoanFrequency = 'DAILY' | 'WEEKLY' | 'BIWEEKLY' | 'MONTHLY' | 'FIXED_DATE';

export type InterestType = 'FLAT_INITIAL_CAPITAL' | 'AMORTIZED';

export interface User {
  id: string;
  name: string;
  username?: string;
  password?: string;
  email: string;
  role: UserRole;
  phone?: string;
  assignedRouteIds: string[];
  routeId?: string;
  isActive: boolean;
  createdAt: string;
}

export interface CustomerReference {
  id: string;
  fullName: string;
  relationship: string;
  phone: string;
  address?: string;
}

export interface Customer {
  id: string;
  fullName: string;
  documentNumber: string; // Cédula de ciudadanía / extranjería
  phone: string;          // Teléfono para llamadas
  whatsappPhone?: string; // Teléfono para WhatsApp
  altPhone?: string;
  address: string;
  neighborhood: string;   // Barrio
  city: string;
  references: CustomerReference[];
  occupation: string;
  businessName?: string;
  notes?: string;
  status: CustomerStatus;
  routeId: string;
  assignedCollectorId: string;
  orderIndex?: number;    // Secuencia de orden de cobro en ruta (1, 2, 3...)
  photoUri?: string;
  videoUri?: string;
  mediaType?: 'PHOTO' | 'VIDEO' | 'NONE';
  habeasDataAcceptedAt?: string;
  habeasDataPolicyVersion?: string;
  habeasDataEvidence?: string;
  isAnonymized?: boolean;
  anonymizedAt?: string;
  createdAt: string;
  updatedAt: string;
}

export interface Route {
  id: string;
  name: string;
  code: string;
  collectorId: string;
  collectorName?: string;
  isActive: boolean;
  description?: string;
  initialCashBase?: number;
  targetAdministrative?: number; // Cupo/Administrativo asignado por la oficina a la ruta (ej. $20.000.000 COP)
  expectedCustomersCount?: number; // Cantidad total de clientes de la ruta (ej. 40 clientes)
  interestRate?: number;
  maxLoanLimit?: number;
  createdAt: string;
}

export interface Loan {
  id: string;
  loanNumber: string;       // Consecutivo legible ej. #00124
  customerId: string;
  routeId: string;
  collectorId: string;

  // Regla financiera: 20% configurable sobre capital inicial
  principal: number;        // Capital inicial
  interestRate: number;     // Tasa ej: 0.20 (20%)
  interestType: InterestType;
  interestAmount: number;   // Interés monetario: principal * interestRate
  totalAgreed: number;      // Capital inicial + interés
  installmentCount: number; // Número de cuotas (ej. 30, o 1 en fecha fija)
  installmentAmount: number;// Valor de cada cuota (totalAgreed / installmentCount)
  frequency: LoanFrequency;
  fixedDueDate?: string;    // Fecha única de vencimiento cuando frequency === 'FIXED_DATE'
  amortizationType?: 'FLAT' | 'FRENCH';
  effectiveAnnualRate?: number;

  startDate: string;        // YYYY-MM-DD
  endDate: string;          // YYYY-MM-DD
  status: LoanStatus;

  // Trazabilidad de renovaciones
  previousLoanId?: string;
  renewalId?: string;

  notes?: string;
  createdAt: string;
  updatedAt: string;
}

export interface Installment {
  id: string;
  loanId: string;
  installmentNumber: number; // 1..N
  dueDate: string;           // YYYY-MM-DD
  expectedAmount: number;    // Valor esperado de la cuota
  paidAmount: number;        // Total abonado acumulado
  pendingAmount: number;     // expectedAmount - paidAmount
  status: InstallmentStatus;
  lastPaymentDate?: string;
}

export interface PaymentBreakdownItem {
  installmentId: string;
  installmentNumber: number;
  amountApplied: number;
  previousPending: number;
  newPending: number;
  resultingStatus: InstallmentStatus;
}

export interface Payment {
  id: string;
  idempotencyKey: string;    // Prevención de duplicados en modo offline
  loanId: string;
  customerId: string;
  collectorId: string;
  sessionId: string;         // Jornada en la que se cobró
  amountReceived: number;
  paymentMethod: PaymentMethod;
  installmentsBreakdown: PaymentBreakdownItem[];
  notes?: string;
  status: PaymentStatus;
  annulmentReason?: string;
  geoLat?: number;
  geoLng?: number;
  geoAccuracyM?: number;
  createdAt: string;
}

export interface Renewal {
  id: string;
  customerId: string;
  previousLoanId: string;
  newLoanId: string;
  collectorId: string;
  newPrincipal: number;              // Capital nuevo pactado (ej. $200.000)
  previousBalanceDeducted: number;   // Saldo pendiente del crédito anterior (ej. $60.000)
  paperworkDeducted: number;         // Papelería deducida (ej. $10.000)
  actualCashDisbursed: number;       // Dinero real entregado (ej. $130.000)
  createdAt: string;
}

export interface CollectionSession {
  id: string;
  date: string;               // YYYY-MM-DD
  routeId: string;
  collectorId: string;
  status: SessionStatus;      // ABIERTA o CERRADA
  startTime: string;
  endTime?: string;
  expectedCollection: number; // Cobro esperado total del día en la ruta
  collectedAmount: number;    // Total efectivamente recaudado
  expectedCustomersCount: number;
  visitedCustomersCount: number;
  openingRouteBase?: number;  // Base de efectivo con la que salió el cobrador hoy
  notes?: string;
}

export interface DailySettlement {
  id: string;
  sessionId: string;
  date: string;
  routeId: string;
  collectorId: string;

  // Cobro Pleno (Recaudo puro de cuotas, sin salidas de renovación)
  plenoCollection: number;
  expectedCollection: number;
  actualCollection: number; // Alias retrocompatible con plenoCollection
  pendingCollection: number;

  // Salidas / Salientes (Préstamos Paridos y Renovaciones)
  salidasCount: number;
  salidasCapitalPlaced: number;
  salidasRefinancedBalance: number; // Cruce de cartera (los $150k que van a Salidas y NO al Pleno)
  salidasNetCashDisbursed: number;

  // Colocaciones & Renovaciones (detalle histórico)
  newLoansCount: number;
  newLoansCapitalPlaced: number;
  renewalsCount: number;
  renewalsCapitalPlaced: number;
  actualCashDisbursedTotal: number; // Desembolso neto real

  // Mora
  recoveredDelinquency: number;

  // Arqueo físico de caja
  openingRouteBase?: number;        // Base de inicio con la que arrancó el cobrador hoy (solo efectivo base)
  collectedPlusBase?: number;       // Cobrado efectivo hoy + Base de inicio
  collectedCash: number;
  collectedTransfers: number;       // Incluye NEQUI y TRANSFER
  cashHandedOver: number;           // Efectivo físicamente entregado en caja
  cashDifference: number;           // collectedCash - cashHandedOver
  differenceJustification?: string; // Obligatoria si cashDifference != 0
  openingAdjustment?: number;      // Ajuste de apertura por base manual y diferencia del arqueo
  closingDisposition?: 'KEEP_IN_ROUTE' | 'WITHDRAW_TO_OFFICE'; // Destino del efectivo al cerrar
  withdrawnToOffice?: number;       // Monto retirado a oficina central al cerrar (baja base de mañana)

  status: 'SETTLED' | 'ADJUSTED';
  settledAt: string;
  auditedBy?: string;
}

export interface PaymentPromise {
  id: string;
  customerId: string;
  loanId: string;
  collectorId: string;
  promisedAmount: number;
  promisedDate: string;       // YYYY-MM-DD
  status: PromiseStatus;
  notes?: string;
  createdAt: string;
  updatedAt: string;
}

export interface CashMovement {
  id: string;
  routeId: string;
  collectorId: string;
  sessionId?: string;
  type: 'INCOME' | 'EXPENSE';
  category:
    | 'COLLECTION'
    | 'LOAN_DISBURSEMENT'
    | 'RENEWAL_DISBURSEMENT'
    | 'EXPENSE'
    | 'ADJUSTMENT'
    | 'RECAUDO_OFICINA'
    | 'CAPITAL_INJECTION'
    | 'RETIRO_PAPELERIA'
    | 'PAYMENT_REVERSAL'
    | 'LOAN_CANCELLATION';
  amount: number;
  referenceId?: string; // loanId, paymentId, etc.
  description: string;
  createdAt: string;
}

export interface AuditLog {
  id: string;
  userId: string;
  timestamp: string;
  entity: 'CUSTOMER' | 'LOAN' | 'INSTALLMENT' | 'PAYMENT' | 'RENEWAL' | 'SETTLEMENT' | 'CONFIG' | 'SESSION';
  entityId: string;
  action: 'CREATE' | 'UPDATE' | 'ANNUL' | 'CLOSE' | 'ADJUST' | 'DELETE';
  previousValue?: string; // JSON serializado
  newValue?: string;      // JSON serializado
  reason?: string;
}

/**
 * Métricas agregadas en tiempo real para el Hero Balance Card y Gráficos de Ruta (Figma 7020-3430)
 */
export interface DailyRouteMetrics {
  plenoCollected: number;        // Cobro Pleno de la ruta (recaudo puro de cuotas sin salidas)
  collectedToday: number;        // Alias retrocompatible
  expectedDailyGoal: number;
  progressRatio: number;         // 0.0 .. 1.0
  progressPercentage: number;    // 0 .. 100
  activeCapitalInStreet: number; // Suma de pendingAmount en préstamos ACTIVE
  overdueTotalAmount: number;    // Mora fáctica total acumulada
  overdueCustomersCount: number; // Clientes con cuotas vencidas
  collectedCashToday: number;    // Cobrado hoy en CASH
  collectedDigitalToday: number; // Cobrado hoy en NEQUI + TRANSFER
  disbursedToday: number;        // Desembolsos de hoy (préstamos nuevos + renovaciones netas)
  expensesToday: number;         // Gastos operativos de ruta de hoy (pinchazos, datos, gasolina)
  recaudoRetiradoToday: number;  // Retiros de recaudo de la base a oficina hoy (Audio 3)
  capitalInjectedToday?: number; // Inyecciones de capital registradas hoy
  paperworkRetiradoToday?: number; // Retiros de papelería registrados hoy
  paperworkGeneratedToday?: number; // Papelería retenida en créditos/renovaciones de hoy
  paperworkAvailableBalance?: number; // Saldo disponible de papelería en caja (se muestra bajo Base, NO suma al Administrativo)
  totalOfficeBaseWithPaperwork?: number; // Dinero total en caja: Efectivo base + Papelería disponible + Transf/Nequi
  autoOpeningRouteBase?: number; // Base de inicio calculada automáticamente (solo efectivo base, excluye papelería)
  openingRouteBase?: number; // Base de inicio efectiva de la jornada actual (manual si existe, si no automática)
  cashAvailableInHand: number;   // Base en efectivo físico disponible en la ruta (Audio 3)
  totalAdministrativeCapital: number; // Administrativo de la ruta: Cartera en Calle + Base en Caja (Audio 3)
  visitedCustomersCount: number;
  expectedCustomersCount: number;
  routeTargetCustomers?: number; // Total clientes fijados para la ruta en configuración

  // Desglose de Salidas / Salientes (Préstamos Paridos & Renovaciones)
  salidasCount: number;             // Préstamos paridos + renovaciones de hoy
  salidasCapitalPlaced: number;     // Capital total saliente colocado
  salidasRefinancedBalance: number; // Saldo anterior refinanciado / cruzado (los $150k que van a Salidas y NO al Pleno)
  salidasNetCashDisbursed: number;  // Efectivo neto desembolsado en mano
}

/**
 * Paquete de sincronización Offline-First compatible con cartera.db (SQLite / Spring Boot)
 * Todos los montos se exportan además como cadenas exactas para conversión directa a BigDecimal en Java 21.
 */
export interface MobileSyncPackage {
  packageVersion: string;
  exportedAt: string;
  operatingDate: string;
  routeId: string;
  collectorId: string;
  metrics: DailyRouteMetrics;
  payments: Array<{
    id: string;
    idempotencyKey: string;
    loanId: string;
    customerId: string;
    collectorId?: string;
    routeId?: string;
    amountReceived: string; // Representación exacta para new BigDecimal(str)
    paymentMethod: PaymentMethod;
    createdAt: string;
    notes?: string;
    allocations: Array<{
      installmentId: string;
      installmentNumber: number;
      amountApplied: string;
      resultingStatus: InstallmentStatus;
    }>;
  }>;
  promises: PaymentPromise[];
  newCustomers: Customer[];
  newLoans: Loan[];
  installments?: Installment[];
  renewals: Renewal[];
  settlements: DailySettlement[];
  cashMovements?: CashMovement[];
  nonPaymentVisits?: NonPaymentVisit[];
}

export type NonPaymentReason =
  | 'NO_ESTABA'       // No se encontraba en el domicilio
  | 'LOCAL_CERRADO'   // Negocio / local cerrado
  | 'PASAR_TARDE'     // Pidió pasar más tarde
  | 'SIN_DINERO'      // Sin dinero hoy
  | 'OTRO';           // Otro motivo

export interface NonPaymentVisit {
  id: string;
  customerId: string;
  loanId: string;
  reason: NonPaymentReason;
  reasonLabel: string;
  notes?: string;
  date: string;       // YYYY-MM-DD
  createdAt: string;  // ISO
}

/**
 * Configuración Integral de la Oficina / Empresa compradora del sistema
 */
export interface OfficeCompanyConfig {
  companyName: string;          // Razón Social / Nombre Comercial
  taxId: string;                // NIT / Identificación Tributaria
  city: string;                 // Ciudad sede principal
  address: string;              // Dirección física de la oficina
  supportPhone: string;         // Teléfono / WhatsApp oficial de atención
  receiptFooterMessage: string; // Mensaje oficial en pie de comprobante

  // Reglas comerciales por defecto
  paperworkFeeEnabled?: boolean; // ¿Cobrar papelería / cartulina? (Audio 2: opción para oficinas que no cobran papelería)
  defaultInterestRate: number;  // Tasa de interés predeterminada (ej. 0.20 = 20%)
  defaultInstallmentsCount: number; // Plazo predeterminado (ej. 30 días)
  defaultFrequency: LoanFrequency;  // 'DAILY' | 'WEEKLY' | 'BIWEEKLY' | 'MONTHLY'
  excludeSundays: boolean;      // Excluir domingos del calendario
  paperworkRate: number;        // Cobro de papelería por cada $100.000 (ej. 5.000)
  graceDays: number;            // Días de gracia antes de marcar mora

  // Reglas operativas para cobradores ("Qué cosas sí, qué cosas no")
  allowRouteNewLoans?: boolean;     // ¿Permitir a cobradores crear préstamos desde el móvil?
  allowCollectorExpenses: boolean;  // ¿Permitir al cobrador registrar gastos de ruta?
  allowRouteReorder?: boolean;      // ¿Permitir al cobrador reordenar clientes en ruta?
  allowPartialPayments?: boolean;   // ¿Permitir abonos parciales?
  maxNewLoanLimit: number;          // Límite de crédito inicial para nuevos clientes
  routeInitialCashBase: number;     // Base de efectivo entregada al cobrador en la mañana
  dailyOpeningBaseByRouteDate?: Record<string, number>; // Base de inicio por ruta y fecha ("routeId::YYYY-MM-DD")
  dailyOpeningBaseMeta?: Record<string, { amount: number; updatedAt: string }>; // Control LWW para sincronización multi-dispositivo
  activeOperatingDateByRoute?: Record<string, string>; // Jornada operativa activa por ruta ("routeId" -> "YYYY-MM-DD") sincronizada con Escritorio
  activeOperatingDateMeta?: Record<string, { date: string; updatedAt: string }>; // Control LWW de jornada operativa por ruta
  officeServerUrl?: string;         // URL del servidor Desktop en Red Local Wi-Fi o Nube (ej. http://192.168.1.10:8765)
  recoveryPin?: string;             // PIN maestro de recuperación de contraseña de Admin (sin perder cartera)
  autoCloudSyncEnabled?: boolean;   // Sincronización automática en segundo plano cuando hay conexión
  lastSyncedAt?: string;            // Fecha/hora ISO de la última sincronización exitosa
  isSetupCompleted?: boolean;       // Indica si la oficina ya creó sus credenciales personalizadas y rutas
  officeId?: string;                // Identificador único e inmutable de la oficina (ej. off-fbv-001)
  activationCode?: string;          // Código de activación único con el que se vinculó el equipo
  licenseStatus?: 'ACTIVE' | 'SUSPENDED' | 'EXPIRED'; // Estado comercial de la licencia
  licensePlan?: 'LIFETIME' | 'MONTHLY' | 'ANNUAL';    // Modalidad de licencia
  licenseExpiresAt?: string | null; // Fecha ISO de expiración opcional (null = vitalicia)
  cloudSessionToken?: string;       // Token de sesión criptográfico emitido tras autenticar (x-kredia-session)
  settingsUpdatedAt?: string;       // ISO timestamp del último cambio de políticas/perfil de oficina (LWW)
  settingsLocalDirty?: boolean;     // true solo cuando un Admin modificó políticas localmente pendientes de subir
}

