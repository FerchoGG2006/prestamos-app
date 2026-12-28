package com.cartera.parity;

import com.cartera.CarteraInfrastructureApplication;
import com.cartera.collections.application.OperatingDateResolver;
import com.cartera.collections.application.TodayCollectionsService;
import com.cartera.collections.application.TodayCollectionsService.CollectionItem;
import com.cartera.collections.application.TodayCollectionsService.DailyMetrics;
import com.cartera.infrastructure.backup.DatabaseBackupService;
import com.cartera.infrastructure.licensing.OfficeLicensingService;
import com.cartera.infrastructure.licensing.SupabaseRegistryClient;
import com.cartera.infrastructure.persistence.entity.*;
import com.cartera.infrastructure.persistence.repository.*;
import com.cartera.infrastructure.security.AuthService;
import com.cartera.infrastructure.security.UserSession;
import com.cartera.infrastructure.security.UserSessionContext;
import com.cartera.ledger.application.ImmutableLedgerService;
import com.cartera.settlement.application.CashLedger;
import com.cartera.settlement.application.CashMovementUseCase;
import com.cartera.settlement.application.SettlementUseCase;
import com.cartera.sync.application.DesktopCloudSyncService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Suite "Golden Mirror" de paridad $0 entre Motor Móvil y Escritorio (Spec 022).
 * Verifica:
 * 1) Deduplicación determinista de reversos duplicados (`ANULACION_PAGO` / `PAYMENT_REVERSAL`) en todas las vistas/servicios.
 * 2) Resolución determinista de jornada operativa abierta (réplica exacta de Inversiones FBV: cierre 30-Nov, cobros 01-Dic, reloj PC 04-Dic).
 * 3) Cuotas adelantadas de días previos NO inflan `Cobrados hoy` (`isPaidToday == false`).
 * 4) Separación de Fondos Digitales únicamente en la jornada operativa activa con integración automática a Base en jornadas posteriores.
 * 5) Avance automático de jornada operativa tras cierre de liquidación y sincronización bidireccional en `offices.settings`.
 * 6) Deduplicación de reversos duplicados durante descarga desde Supabase (`DesktopCloudSyncService`).
 */
@SpringBootTest(classes = CarteraInfrastructureApplication.class)
class UnifiedMobileDesktopParityTest {

    private static Path tempDb;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) throws Exception {
        tempDb = Files.createTempFile("kredia-parity-022-", ".db");
        tempDb.toFile().deleteOnExit();
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + tempDb.toAbsolutePath());
        registry.add("cartera.demo-data.enabled", () -> "false");
        registry.add("cartera.cloud.url", () -> "https://example.supabase.co");
        registry.add("cartera.cloud.anon-key", () -> "test-anon-key");
    }

    @Autowired private AuthService authService;
    @Autowired private OfficeLicensingService licensingService;
    @Autowired private DatabaseBackupService backupService;
    @Autowired private ImmutableLedgerService ledgerService;
    @Autowired private PlatformTransactionManager txManager;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private AppUserRepository userRepository;
    @Autowired private RouteRepository routeRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private LoanRepository loanRepository;
    @Autowired private InstallmentRepository installmentRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private PaymentAllocationRepository allocationRepository;
    @Autowired private RenewalRepository renewalRepository;
    @Autowired private CashMovementRepository cashMovementRepository;
    @Autowired private SystemSettingRepository settingRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private CollectionSessionRepository collectionSessionRepository;
    @Autowired private DailySettlementRepository dailySettlementRepository;
    @Autowired private PaymentPromiseRepository paymentPromiseRepository;
    @Autowired private TodayCollectionsService collectionsService;
    @Autowired private OperatingDateResolver operatingDateResolver;
    @Autowired private CashMovementUseCase cashMovementUseCase;
    @Autowired private SettlementUseCase settlementUseCase;

    @BeforeEach
    void cleanDb() {
        UserSessionContext.clear();
        auditLogRepository.deleteAll();
        allocationRepository.deleteAll();
        paymentRepository.deleteAll();
        cashMovementRepository.deleteAll();
        dailySettlementRepository.deleteAll();
        collectionSessionRepository.deleteAll();
        paymentPromiseRepository.deleteAll();
        renewalRepository.deleteAll();
        installmentRepository.deleteAll();
        loanRepository.deleteAll();
        customerRepository.deleteAll();
        routeRepository.deleteAll();
        jdbcTemplate.execute("DELETE FROM user_role");
        userRepository.deleteAll();
        settingRepository.deleteAll();
    }

    @AfterEach
    void tearDownSession() {
        UserSessionContext.clear();
    }

    private void seedRouteAndUsers(String routeId, String collectorId, BigDecimal initialBase) {
        userRepository.save(new AppUserEntity("usr-adm-022", "admin022", "hash", "Admin 022", 1, "2026-11-01T08:00:00"));
        userRepository.save(new AppUserEntity(collectorId, "col022", "hash", "Cobrador 022", 1, "2026-11-01T08:00:00"));
        RouteEntity route = new RouteEntity(routeId, "Ruta 1", collectorId, 1, "2026-11-01T08:00:00");
        route.setInitialCashBase(initialBase);
        routeRepository.save(route);
        UserSessionContext.setSession(new UserSession("usr-adm-022", "admin022", "Admin 022", "ADMIN"));
        UserSessionContext.setSelectedRouteId(routeId);
    }

    private LoanEntity seedCustomerAndLoan(String routeId, String collectorId, String suffix, BigDecimal principal, BigDecimal totalAgreed, int count, LocalDate firstDue) {
        String cid = "cust-" + suffix;
        customerRepository.save(new CustomerEntity(
                cid, "Cliente " + suffix, "DOC-" + suffix, "3000000000", null,
                "Calle 1", "Centro", "Bogota", "Comerciante", "Tienda", null,
                "ACTIVO", routeId, collectorId, "2026-11-01T08:00:00"
        ));
        String lid = "loan-" + suffix;
        BigDecimal interestAmount = totalAgreed.subtract(principal).max(BigDecimal.ZERO);
        LoanEntity loan = new LoanEntity(
                lid, cid, routeId, collectorId, null, "NUEVO", principal, new BigDecimal("0.20"), interestAmount,
                totalAgreed, count, "DIARIO", firstDue.minusDays(1).toString(), firstDue.plusDays(count).toString(),
                "ACTIVO", "2026-11-01T08:00:00"
        );
        loanRepository.save(loan);
        BigDecimal cuota = totalAgreed.divide(BigDecimal.valueOf(count), 0, java.math.RoundingMode.HALF_UP);
        for (int i = 1; i <= count; i++) {
            installmentRepository.save(new InstallmentEntity(
                    "inst-" + suffix + "-" + i,
                    lid,
                    i,
                    firstDue.plusDays(i - 1).toString(),
                    cuota,
                    BigDecimal.ZERO,
                    "PENDIENTE"
            ));
        }
        return loan;
    }

    private static void assertMoney(String expected, BigDecimal actual, String msg) {
        assertNotNull(actual, msg + " (was null)");
        assertEquals(0, new BigDecimal(expected).compareTo(actual), msg + " expected=" + expected + " actual=" + actual.toPlainString());
    }

    @Test
    void duplicateReversalForSamePaymentProducesZeroDriftAcrossAllEngines() {
        String routeId = "route-fbv-1";
        String collectorId = "usr-col-fbv-1";
        seedRouteAndUsers(routeId, collectorId, new BigDecimal("376000"));
        LoanEntity loan = seedCustomerAndLoan(routeId, collectorId, "dup1",
                new BigDecimal("500000"), new BigDecimal("600000"), 10, LocalDate.of(2026, 12, 1));

        // Réplica exacta del bug observado en cartera.db:
        // 1 pago ANULADO ($10.000), 1 PAGO_CUOTA (+$10.000) y 2 ANULACION_PAGO (-$10.000 x2 = -$20.000)
        String payId = "pay-1796133742095-wk1kx";
        paymentRepository.save(new PaymentEntity(
                payId, "idem-" + payId, loan.getId(), loan.getCustomerId(), collectorId, null,
                new BigDecimal("10000"), "EFECTIVO", "ANULADO", "2026-11-30T10:00:00", "Anulado por error"
        ));
        cashMovementRepository.save(new CashMovementEntity(
                "cm-1796133742097", routeId, collectorId, null, "ENTRADA", "PAGO_CUOTA",
                new BigDecimal("10000"), payId, "Cobro", "2026-11-30T10:00:00"
        ));
        cashMovementRepository.save(new CashMovementEntity(
                "csm-rev-1796133876658", routeId, collectorId, null, "SALIDA", "ANULACION_PAGO",
                new BigDecimal("10000"), payId, "Reverso #1", "2026-11-30T04:04:36"
        ));
        cashMovementRepository.save(new CashMovementEntity(
                "csm-rev-1796133904080", routeId, collectorId, null, "SALIDA", "ANULACION_PAGO",
                new BigDecimal("10000"), payId, "Reverso #2 duplicado", "2026-11-30T04:05:04"
        ));

        DailyMetrics metrics = collectionsService.getDailyMetricsForRoute(LocalDate.of(2026, 12, 1), routeId);
        assertMoney("376000", metrics.cashBalance(), "Base en caja debe ignorar segundo reverso duplicado");
        assertMoney("600000", metrics.totalActiveDebt(), "Cartera activa exacta");
        assertMoney("976000", metrics.totalAdministrativeCapital(), "Patrimonio = Cartera + Base sin -$10.000 fantasma");

        assertMoney("376000", cashMovementUseCase.availableBalance(routeId), "Caja de Ruta debe cuadrar en $376.000");
        long reversalRowsVisible = cashMovementUseCase.listPhysicalMovements(routeId).stream()
                .filter(m -> CashLedger.isPaymentReversalCategory(m.getCategory()))
                .count();
        assertEquals(1, reversalRowsVisible, "Historial físico debe mostrar exactamente 1 reverso por payment_id");

        BigDecimal openingBase = settlementUseCase.computeAutomaticOpeningRouteBase(collectorId, LocalDate.of(2026, 12, 1));
        assertMoney("376000", openingBase, "Base de inicio automática debe cuadrar en $376.000");
    }

    @Test
    void openOperatingDateMatchesMobileWhenCalendarIsAheadAndComputesExactCollectedAndOverdue() {
        String routeId = "route-fbv-open";
        String collectorId = "usr-col-fbv-open";
        seedRouteAndUsers(routeId, collectorId, BigDecimal.ZERO);

        // Última jornada liquidada: 2026-11-30
        collectionSessionRepository.save(new CollectionSessionEntity(
                "ses-2026-11-30", routeId, collectorId, "2026-11-30",
                "2026-11-30T07:00:00", "2026-11-30T19:00:00", "CERRADA",
                BigDecimal.ZERO, BigDecimal.ZERO, "Cierre 30 Nov"
        ));
        dailySettlementRepository.save(new DailySettlementEntity(
                "set-2026-11-30", "ses-2026-11-30", BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, "Cuadrado", "CERRADO", "2026-11-30T19:00:00"
        ));

        // 5 clientes con mora previa a 2026-12-01 sumando exactamente $355.000 (71.000 c/u)
        // y cuotas futuras 2026-12-01, 12-02, 12-03 que NO deben contar como mora mientras jornada activa sea 2026-12-01
        for (int c = 1; c <= 5; c++) {
            String suffix = "mora" + c;
            String cid = "cust-" + suffix;
            customerRepository.save(new CustomerEntity(
                    cid, "Moroso " + c, "DOCM-" + c, "300000000" + c, null,
                    "Calle", "Barrio", "Bogota", "Comerciante", "Negocio", null,
                    "ACTIVO", routeId, collectorId, "2026-11-01T08:00:00"
            ));
            String lid = "loan-" + suffix;
            loanRepository.save(new LoanEntity(
                    lid, cid, routeId, collectorId, null, "NUEVO", new BigDecimal("200000"), new BigDecimal("0.20"),
                    new BigDecimal("40000"), new BigDecimal("240000"), 4, "DIARIO", "2026-11-28", "2026-12-03",
                    "ACTIVO", "2026-11-28T08:00:00"
            ));
            // Cuota 1 vencida (2026-11-30): $71.000 pendiente (5 * 71.000 = $355.000)
            installmentRepository.save(new InstallmentEntity(
                    "inst-" + suffix + "-1", lid, 1, "2026-11-30",
                    new BigDecimal("71000"), BigDecimal.ZERO, "VENCIDA"
            ));
            // Cuotas 2, 3, 4 (12-01, 12-02, 12-03): $12.000 c/u (si se evaluara al 04-Dic sumaría +$180.000 extra de mora!)
            installmentRepository.save(new InstallmentEntity(
                    "inst-" + suffix + "-2", lid, 2, "2026-12-01",
                    new BigDecimal("12000"), BigDecimal.ZERO, "PENDIENTE"
            ));
            installmentRepository.save(new InstallmentEntity(
                    "inst-" + suffix + "-3", lid, 3, "2026-12-02",
                    new BigDecimal("12000"), BigDecimal.ZERO, "PENDIENTE"
            ));
            installmentRepository.save(new InstallmentEntity(
                    "inst-" + suffix + "-4", lid, 4, "2026-12-03",
                    new BigDecimal("12000"), BigDecimal.ZERO, "PENDIENTE"
            ));
        }

        // 10 pagos aplicados sobre la jornada abierta 2026-12-01 sumando exactamente $805.000
        LoanEntity paidLoan = seedCustomerAndLoan(routeId, collectorId, "active1",
                new BigDecimal("1000000"), new BigDecimal("1200000"), 10, LocalDate.of(2026, 12, 1));
        for (int p = 1; p <= 10; p++) {
            BigDecimal amt = (p == 10) ? new BigDecimal("85000") : new BigDecimal("80000"); // 9*80k + 85k = 805k
            paymentRepository.save(new PaymentEntity(
                    "pay-open-" + p, "idem-open-" + p, paidLoan.getId(), paidLoan.getCustomerId(),
                    collectorId, null, amt, "EFECTIVO", "APLICADO", "2026-12-01T14:0" + (p % 10) + ":00", "Abono"
            ));
        }

        // Con reloj de PC en 2026-12-04, OperatingDateResolver debe resolver exactamente 2026-12-01
        LocalDate resolved = operatingDateResolver.resolveOperatingDate(routeId, LocalDate.of(2026, 12, 4));
        assertEquals(LocalDate.of(2026, 12, 1), resolved, "Debe mantener abierta la jornada 2026-12-01 igual que Móvil");

        DailyMetrics metrics = collectionsService.getDailyMetricsForRoute(resolved, routeId);
        assertEquals(LocalDate.of(2026, 12, 1), metrics.operatingDate());
        assertMoney("805000", metrics.collectedToday(), "Cobrado hoy debe ser exactamente $805.000");
        assertMoney("355000", metrics.overdueAmount(), "En mora debe ser $355.000 (sin sumar cuotas del 01-03 Dic)");
        assertEquals(5, metrics.overdueCustomersCount(), "Exactamente 5 clientes en mora");
        // expectedTodayFromInstallments = 5*12.000 (morosos) + 120.000 (active1) = 180.000 -> + 355.000 mora = 535.000
        assertMoney("535000", metrics.expectedDailyGoal(), "Meta esperada debe sumar cuotas de hoy + mora vencida (paridad Móvil)");
    }

    @Test
    void prepaidInstallmentFromPriorDayDoesNotInflatePaidTodayCount() {
        String routeId = "route-prepaid";
        String collectorId = "usr-col-prepaid";
        seedRouteAndUsers(routeId, collectorId, BigDecimal.ZERO);

        String cid = "cust-prepaid";
        customerRepository.save(new CustomerEntity(
                cid, "Cliente Adelantado", "DOC-PRE", "3001112233", null,
                "Calle 10", "Norte", "Bogota", "Comerciante", "Bodega", null,
                "ACTIVO", routeId, collectorId, "2026-11-20T08:00:00"
        ));
        String lid = "loan-prepaid";
        loanRepository.save(new LoanEntity(
                lid, cid, routeId, collectorId, null, "NUEVO", new BigDecimal("100000"), new BigDecimal("0.20"),
                new BigDecimal("20000"), new BigDecimal("120000"), 3, "DIARIO", "2026-12-01", "2026-12-06",
                "ACTIVO", "2026-12-01T08:00:00"
        ));
        // Cuota del 04-Dic ya fue pagada el 01-Dic (pending = 0), pero HOY 04-Dic hubo 0 pagos
        installmentRepository.save(new InstallmentEntity(
                "inst-pre-1", lid, 1, "2026-12-04",
                new BigDecimal("40000"), new BigDecimal("40000"), "PAGADA"
        ));
        installmentRepository.save(new InstallmentEntity(
                "inst-pre-2", lid, 2, "2026-12-05",
                new BigDecimal("40000"), BigDecimal.ZERO, "PENDIENTE"
        ));
        paymentRepository.save(new PaymentEntity(
                "pay-pre-1", "idem-pre-1", lid, cid, collectorId, null,
                new BigDecimal("40000"), "EFECTIVO", "APLICADO", "2026-12-01T11:00:00", "Pago adelantado"
        ));

        List<CollectionItem> items = collectionsService.getTodayCollectionItemsForRoute(LocalDate.of(2026, 12, 4), routeId);
        assertEquals(1, items.size());
        assertFalse(items.get(0).isPaidToday(), "Cuota pre-pagada días atrás NO puede contarse como PAGADO HOY");
        assertEquals("PRÓXIMA CUOTA", items.get(0).statusText());

        // Spec 026: La cuota del 04-Dic ya adelantada el 01-Dic tampoco debe inflar la Meta del 04-Dic
        DailyMetrics prepaidMetrics = collectionsService.getDailyMetricsForRoute(LocalDate.of(2026, 12, 4), routeId);
        assertMoney("0", prepaidMetrics.expectedDailyGoal(), "Cuota adelantada en días anteriores debe aportar $0 a la Meta de hoy");
    }

    @Test
    void digitalCollectionsSeparateOnActiveOperatingDateAndRollIntoCashOnLaterDay() {
        String routeId = "route-dig";
        String collectorId = "usr-col-dig";
        seedRouteAndUsers(routeId, collectorId, new BigDecimal("100000"));
        LoanEntity loan = seedCustomerAndLoan(routeId, collectorId, "dig1",
                new BigDecimal("200000"), new BigDecimal("240000"), 10, LocalDate.of(2026, 12, 1));

        String payId = "pay-nequi-1";
        paymentRepository.save(new PaymentEntity(
                payId, "idem-nequi-1", loan.getId(), loan.getCustomerId(), collectorId, null,
                new BigDecimal("25000"), "NEQUI", "APLICADO", "2026-12-01T10:30:00", "Nequi"
        ));
        cashMovementRepository.save(new CashMovementEntity(
                "cm-nequi-1", routeId, collectorId, null, "ENTRADA", "PAGO_CUOTA",
                new BigDecimal("25000"), payId, "Cobro Nequi", "2026-12-01T10:30:00"
        ));

        // En la jornada activa del pago (2026-12-01): Fondos digitales = $25.000, Base = $100.000
        DailyMetrics sameDay = collectionsService.getDailyMetricsForRoute(LocalDate.of(2026, 12, 1), routeId);
        assertMoney("100000", sameDay.cashBalance(), "Mismo día: efectivo base se mantiene en $100.000");
        assertMoney("25000", sameDay.digitalBalance(), "Mismo día: fondos digitales = $25.000");
        assertMoney("365000", sameDay.totalAdministrativeCapital(), "Patrimonio = 240k + 100k + 25k");

        // En jornada posterior (2026-12-02): Fondos digitales = $0, Base absorbe los $25.000 (paridad 1:1 con Móvil)
        DailyMetrics nextDay = collectionsService.getDailyMetricsForRoute(LocalDate.of(2026, 12, 2), routeId);
        assertMoney("125000", nextDay.cashBalance(), "Día siguiente: digital previo pasa a Base en caja ($125.000)");
        assertMoney("0", nextDay.digitalBalance(), "Día siguiente: fondos digitales del día = $0");
        assertMoney("365000", nextDay.totalAdministrativeCapital(), "Patrimonio inalterado ($365.000)");
    }

    @Test
    void closingSettlementAdvancesOperatingDateAndSyncsBidirectionallyWithCloudSettings() {
        String routeId = "route-adv";
        String collectorId = "usr-col-adv";
        seedRouteAndUsers(routeId, collectorId, new BigDecimal("50000"));

        var summary = settlementUseCase.getOrCreateDaySummary(collectorId, LocalDate.of(2026, 12, 1), new BigDecimal("50000"));
        settlementUseCase.closeSettlement(
                summary.sessionId(),
                new BigDecimal("50000"),
                new BigDecimal("50000"),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                null,
                "Cuadre exacto",
                "usr-adm-022"
        );

        // Spec 026: Verificar avance exacto mismo día (12-01 -> 12-02) y publicación bidireccional en offices.settings
        LocalDate sameDayNext = operatingDateResolver.advanceAfterSettlement(routeId, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 1));
        assertEquals(LocalDate.of(2026, 12, 2), sameDayNext,
                "Cerrar 2026-12-01 el mismo día debe avanzar exactamente a 2026-12-02");
        assertEquals(Optional.of(LocalDate.of(2026, 12, 2)), operatingDateResolver.getPersistedOperatingDate(routeId),
                "Cerrar 2026-12-01 debe persistir jornada operativa 2026-12-02");
        assertEquals(LocalDate.of(2026, 12, 2),
                operatingDateResolver.resolveOperatingDate(routeId, LocalDate.of(2026, 12, 1)),
                "Resolver en el mismo día debe devolver 2026-12-02 tras el cierre");

        // Verificar que DesktopCloudSyncService publica activeOperatingDateByRoute en offices.settings
        SupabaseRegistryClient stubClient = new SupabaseRegistryClient();
        DesktopCloudSyncService syncService = new DesktopCloudSyncService(
                authService, licensingService, stubClient, backupService, ledgerService, txManager, jdbcTemplate,
                userRepository, routeRepository, customerRepository, loanRepository, installmentRepository,
                paymentRepository, allocationRepository, renewalRepository, cashMovementRepository,
                settingRepository, auditLogRepository, collectionSessionRepository, dailySettlementRepository,
                paymentPromiseRepository
        );
        ObjectNode remoteSettings = MAPPER.createObjectNode();
        ObjectNode merged = syncService.buildMergedOfficeSettings(remoteSettings);
        assertEquals("2026-12-02", merged.path("activeOperatingDateByRoute").path(routeId).asText(),
                "offices.settings debe publicar activeOperatingDateByRoute para Móvil");
        assertEquals("2026-12-02", merged.path("activeOperatingDateMeta").path(routeId).path("date").asText());
        assertFalse(merged.path("activeOperatingDateMeta").path(routeId).path("updatedAt").asText().isBlank());

        // Spec 026: Si han pasado días sin operar (12-02 y 12-03 vacíos) y llega 12-04, auto-alinea a 2026-12-04
        assertEquals(LocalDate.of(2026, 12, 4),
                operatingDateResolver.resolveOperatingDate(routeId, LocalDate.of(2026, 12, 4)),
                "Jornada pasada vacía (2026-12-02) debe auto-alinearse al calendario real (2026-12-04)");
    }

    @Test
    void spec026MetaExcludesPrepaidAndCountsPartialPrepaidAndPaidTodayAccurately() {
        String routeId = "route-meta-026";
        String collectorId = "usr-col-meta026";
        seedRouteAndUsers(routeId, collectorId, BigDecimal.ZERO);

        LocalDate today = LocalDate.of(2026, 12, 16);

        // Cliente 1: Cuota de hoy ($10.000) ya adelantada el 12-13 -> aporta $0
        customerRepository.save(new CustomerEntity(
                "c26-1", "Adelantado Total", "D26-1", "3000001", null,
                "C1", "B1", "Bogota", "Comerciante", "T1", null, "ACTIVO", routeId, collectorId, "2026-12-01T08:00:00"
        ));
        loanRepository.save(new LoanEntity(
                "l26-1", "c26-1", routeId, collectorId, null, "NUEVO", new BigDecimal("100000"), new BigDecimal("0.20"),
                new BigDecimal("20000"), new BigDecimal("120000"), 12, "DIARIO", "2026-12-10", "2026-12-24",
                "ACTIVO", "2026-12-10T08:00:00"
        ));
        installmentRepository.save(new InstallmentEntity(
                "i26-1-1", "l26-1", 1, today.toString(), new BigDecimal("10000"), new BigDecimal("10000"), "ADELANTADA"
        ));

        // Cliente 2: Cuota de hoy ($10.000) con abono parcial previo de $4.000 el 12-14 -> aporta solo $6.000
        customerRepository.save(new CustomerEntity(
                "c26-2", "Adelantado Parcial", "D26-2", "3000002", null,
                "C2", "B2", "Bogota", "Comerciante", "T2", null, "ACTIVO", routeId, collectorId, "2026-12-01T08:00:00"
        ));
        loanRepository.save(new LoanEntity(
                "l26-2", "c26-2", routeId, collectorId, null, "NUEVO", new BigDecimal("100000"), new BigDecimal("0.20"),
                new BigDecimal("20000"), new BigDecimal("120000"), 12, "DIARIO", "2026-12-10", "2026-12-24",
                "ACTIVO", "2026-12-10T08:00:00"
        ));
        installmentRepository.save(new InstallmentEntity(
                "i26-2-1", "l26-2", 1, today.toString(), new BigDecimal("10000"), new BigDecimal("4000"), "PARCIAL"
        ));

        // Cliente 3: Cuota de hoy ($15.000) pagada HOY con Payment + PaymentAllocation -> sigue aportando $15.000
        customerRepository.save(new CustomerEntity(
                "c26-3", "Pagado Hoy", "D26-3", "3000003", null,
                "C3", "B3", "Bogota", "Comerciante", "T3", null, "ACTIVO", routeId, collectorId, "2026-12-01T08:00:00"
        ));
        loanRepository.save(new LoanEntity(
                "l26-3", "c26-3", routeId, collectorId, null, "NUEVO", new BigDecimal("150000"), new BigDecimal("0.20"),
                new BigDecimal("30000"), new BigDecimal("180000"), 12, "DIARIO", "2026-12-10", "2026-12-24",
                "ACTIVO", "2026-12-10T08:00:00"
        ));
        installmentRepository.save(new InstallmentEntity(
                "i26-3-1", "l26-3", 1, today.toString(), new BigDecimal("15000"), new BigDecimal("15000"), "PAGADA"
        ));
        paymentRepository.save(new PaymentEntity(
                "p26-3", "idem-p26-3", "l26-3", "c26-3", collectorId, null,
                new BigDecimal("15000"), "EFECTIVO", "APLICADO", today + "T10:00:00", "Pago de hoy"
        ));
        allocationRepository.save(new PaymentAllocationEntity("alloc-26-3", "p26-3", "i26-3-1", new BigDecimal("15000")));

        // Cliente 4: Diario sin cuota hoy cuya próxima pendiente es futura (12-18) -> aporta $0
        customerRepository.save(new CustomerEntity(
                "c26-4", "Futuro Diario", "D26-4", "3000004", null,
                "C4", "B4", "Bogota", "Comerciante", "T4", null, "ACTIVO", routeId, collectorId, "2026-12-01T08:00:00"
        ));
        loanRepository.save(new LoanEntity(
                "l26-4", "c26-4", routeId, collectorId, null, "NUEVO", new BigDecimal("100000"), new BigDecimal("0.20"),
                new BigDecimal("20000"), new BigDecimal("120000"), 12, "DIARIO", "2026-12-10", "2026-12-24",
                "ACTIVO", "2026-12-10T08:00:00"
        ));
        installmentRepository.save(new InstallmentEntity(
                "i26-4-1", "l26-4", 1, "2026-12-18", new BigDecimal("10000"), BigDecimal.ZERO, "PENDIENTE"
        ));

        DailyMetrics m = collectionsService.getDailyMetricsForRoute(today, routeId);
        // Meta = $0 (c1) + $6.000 (c2) + $15.000 (c3) + $0 (c4) = $21.000
        assertMoney("21000", m.expectedDailyGoal(), "Meta debe ser exactamente $21.000 ($6k parcial + $15k pagado hoy)");
        assertMoney("15000", m.collectedToday(), "Cobrado hoy debe ser $15.000");
    }

    @Test
    void spec026SaturdayCloseSkipsSundayAndHealsEmptyPastDates() {
        String routeId = "route-sun-026";
        String collectorId = "usr-col-sun026";
        seedRouteAndUsers(routeId, collectorId, BigDecimal.ZERO);
        settingRepository.save(new SystemSettingEntity("exclude_sundays", "true", "2026-12-01T00:00:00"));

        // Sábado 2026-12-26 cerrado el mismo día -> debe saltar domingo 12-27 y abrir lunes 2026-12-28
        LocalDate afterSat = operatingDateResolver.advanceAfterSettlement(
                routeId, LocalDate.of(2026, 12, 26), LocalDate.of(2026, 12, 26)
        );
        assertEquals(LocalDate.of(2026, 12, 28), afterSat,
                "Cerrar sábado con exclude_sundays=true debe saltar domingo y abrir lunes");

        // Fecha pasada vacía 2026-12-16 cuando hoy real es 2026-12-25 -> debe auto-sanar a 2026-12-25
        operatingDateResolver.recordRouteOperatingDate(routeId, LocalDate.of(2026, 12, 16), "2026-12-24T23:33:00Z", false);
        LocalDate healed = operatingDateResolver.resolveOperatingDate(routeId, LocalDate.of(2026, 12, 25));
        assertEquals(LocalDate.of(2026, 12, 25), healed,
                "Jornada pasada vacía (2026-12-16) debe auto-alinearse a hoy real (2026-12-25)");
    }

    @Test
    void cloudPullDeduplicatesDuplicateRemotePaymentReversals() {
        String routeId = "route-cloud-dedup";
        String collectorId = "usr-col-cdedup";
        seedRouteAndUsers(routeId, collectorId, new BigDecimal("200000"));
        LoanEntity loan = seedCustomerAndLoan(routeId, collectorId, "cd1",
                new BigDecimal("100000"), new BigDecimal("120000"), 10, LocalDate.of(2026, 12, 1));

        // Simular pagos + doble PAYMENT_REVERSAL en tabla remota
        List<CashMovementEntity> raw = List.of(
                new CashMovementEntity("cm-c1", routeId, collectorId, null, "ENTRADA", "PAGO_CUOTA",
                        new BigDecimal("15000"), "pay-x", "Cobro", "2026-11-30T10:00:00"),
                new CashMovementEntity("cm-r1", routeId, collectorId, null, "SALIDA", "ANULACION_PAGO",
                        new BigDecimal("15000"), "pay-x", "Rev 1", "2026-11-30T10:05:00"),
                new CashMovementEntity("cm-r2", routeId, collectorId, null, "SALIDA", "ANULACION_PAGO",
                        new BigDecimal("15000"), "pay-x", "Rev 2 dup", "2026-11-30T10:05:30")
        );
        Map<String, PaymentEntity> payIdx = CashLedger.index(List.of(
                new PaymentEntity("pay-x", "idem-x", loan.getId(), loan.getCustomerId(), collectorId, null,
                        new BigDecimal("15000"), "EFECTIVO", "ANULADO", "2026-11-30T10:00:00", "Anulado")
        ));
        List<CashMovementEntity> deduped = CashLedger.deduplicateMovements(raw, payIdx);
        assertEquals(2, deduped.size(), "Debe conservar exactamente 1 PAGO_CUOTA y 1 ANULACION_PAGO");
        assertEquals("cm-c1", deduped.get(0).getId());
        assertEquals("cm-r1", deduped.get(1).getId());
    }

    @Test
    void remoteSettledHydrationClosesExistingOpenSessionAndAdvancesOperatingDateToZero() throws Exception {
        String routeId = "route-sat-set";
        String collectorId = "usr-col-sat";
        seedRouteAndUsers(routeId, collectorId, BigDecimal.ZERO);

        LoanEntity loan = seedCustomerAndLoan(routeId, collectorId, "sat1",
                new BigDecimal("100000"), new BigDecimal("120000"), 10, LocalDate.of(2026, 12, 1));

        // 3 cobros del sábado en jornada 2026-12-03 sumando $37.000 + sesión local abierta
        String sessionId = "session-2026-12-03-" + routeId;
        collectionSessionRepository.saveAndFlush(new CollectionSessionEntity(
                sessionId, routeId, collectorId, "2026-12-03",
                "2026-12-05T13:00:00", null, "ABIERTA",
                new BigDecimal("50000"), new BigDecimal("37000"), "Jornada abierta"
        ));
        paymentRepository.save(new PaymentEntity(
                "pay-sat-1", "idem-sat-1", loan.getId(), loan.getCustomerId(), collectorId, sessionId,
                new BigDecimal("15000"), "EFECTIVO", "APLICADO", "2026-12-03", "Abono 1"
        ));
        paymentRepository.save(new PaymentEntity(
                "pay-sat-2", "idem-sat-2", loan.getId(), loan.getCustomerId(), collectorId, sessionId,
                new BigDecimal("10000"), "EFECTIVO", "APLICADO", "2026-12-03", "Abono 2"
        ));
        paymentRepository.save(new PaymentEntity(
                "pay-sat-3", "idem-sat-3", loan.getId(), loan.getCustomerId(), collectorId, sessionId,
                new BigDecimal("12000"), "EFECTIVO", "APLICADO", "2026-12-03", "Abono 3"
        ));

        // Antes de llegar la liquidación remota: Desktop muestra 2026-12-03 con $37.000
        LocalDate beforeDate = operatingDateResolver.resolveOperatingDate(routeId, LocalDate.of(2026, 12, 7));
        assertEquals(LocalDate.of(2026, 12, 3), beforeDate);
        assertMoney("37000", collectionsService.getDailyMetricsForRoute(beforeDate, routeId).collectedToday(),
                "Antes de sincronizar la liquidación del móvil, la jornada 2026-12-03 sigue abierta con $37.000");

        // Simular llegada desde Supabase de la liquidación SETTLED hecha en el celular
        ObjectNode remoteSet = MAPPER.createObjectNode();
        remoteSet.put("id", "set-mobile-2026-12-03");
        remoteSet.put("session_id", sessionId);
        remoteSet.put("route_id", routeId);
        remoteSet.put("collector_id", collectorId);
        remoteSet.put("settlement_date", "2026-12-03");
        remoteSet.put("status", "SETTLED");
        remoteSet.put("settled_at", "2026-12-05T23:50:00Z");
        ObjectNode payload = remoteSet.putObject("payload");
        payload.put("expectedCollection", 50000);
        payload.put("actualCollection", 37000);
        payload.put("cashDifference", 0);

        ObjectNode remoteUser = MAPPER.createObjectNode();
        remoteUser.put("id", collectorId);
        remoteUser.put("username", "cob_" + collectorId);
        remoteUser.put("name", "Cobrador Sabado");
        remoteUser.put("role", "COBRADOR");
        remoteUser.put("is_active", true);

        ObjectNode remoteRoute = MAPPER.createObjectNode();
        remoteRoute.put("id", routeId);
        remoteRoute.put("name", "Galeria");
        remoteRoute.put("collector_id", collectorId);
        remoteRoute.put("initial_cash_base", 0);
        remoteRoute.put("is_active", true);

        SupabaseRegistryClient stubClient = new SupabaseRegistryClient() {
            @Override
            public List<com.fasterxml.jackson.databind.JsonNode> fetchOfficeRows(String url, String key, String table, String officeId) {
                return switch (table) {
                    case "users" -> List.of(remoteUser);
                    case "routes" -> List.of(remoteRoute);
                    case "daily_settlements" -> List.of(remoteSet);
                    default -> List.of();
                };
            }
            @Override
            public Optional<com.fasterxml.jackson.databind.JsonNode> fetchOfficeSettings(String url, String key, String officeId) {
                return Optional.empty();
            }
            @Override
            public java.util.Set<String> fetchDeletedCustomerIds(String url, String key, String officeId) {
                return java.util.Set.of();
            }
        };

        DesktopCloudSyncService syncService = new DesktopCloudSyncService(
                authService, licensingService, stubClient, backupService, ledgerService, txManager, jdbcTemplate,
                userRepository, routeRepository, customerRepository, loanRepository, installmentRepository,
                paymentRepository, allocationRepository, renewalRepository, cashMovementRepository,
                settingRepository, auditLogRepository, collectionSessionRepository, dailySettlementRepository,
                paymentPromiseRepository
        );
        var remoteOffice = new SupabaseRegistryClient.RemoteOffice(
                "off-fbv-test", "Inversiones FBV", "KRD-FBV-TEST", "ACTIVE", "LIFETIME", "", "Dueño", "Bogota", "300"
        );
        var m = DesktopCloudSyncService.class.getDeclaredMethod(
                "hydrateOfficeFromCloud",
                String.class, String.class, SupabaseRegistryClient.RemoteOffice.class,
                boolean.class, com.fasterxml.jackson.databind.JsonNode.class, String.class
        );
        m.setAccessible(true);
        m.invoke(syncService, "https://example.supabase.co", "anon", remoteOffice, false, null, null);

        // Verificar que la sesión abierta local pasó a CERRADA y la jornada avanza a 2026-12-07 con $0 cobrado
        CollectionSessionEntity hydratedSession = collectionSessionRepository.findById(sessionId).orElseThrow();
        assertEquals("CERRADA", hydratedSession.getStatus(), "La sesión local ABIERTA debe cerrarse al llegar el SETTLED remoto");
        assertTrue(dailySettlementRepository.findById("set-mobile-2026-12-03").isPresent(), "Liquidación remota debe persistirse en SQLite");

        LocalDate afterDate = operatingDateResolver.resolveOperatingDate(routeId, LocalDate.of(2026, 12, 7));
        assertEquals(LocalDate.of(2026, 12, 7), afterDate, "Tras llegar el cierre de 2026-12-03, la jornada debe avanzar al día abierto actual");
        assertMoney("0", collectionsService.getDailyMetricsForRoute(afterDate, routeId).collectedToday(),
                "En la nueva jornada tras liquidar el sábado en el celular, Cobrado Hoy en Desktop debe quedar en $0");
    }

    @Test
    void multiRouteConsolidatedActiveMetricsAggregatesRoutesOnDistinctOperatingDates() {
        String r1 = "rt-multi-galeria";
        String r2 = "rt-multi-pello";
        String r3 = "rt-multi-vacia";
        LocalDate date1 = LocalDate.now().plusDays(1);
        LocalDate date2 = LocalDate.now();
        String nowTs = java.time.Instant.now().toString();

        userRepository.save(new AppUserEntity("col-m1", "colm1", "hash", "Cobrador 1", 1, nowTs));
        userRepository.save(new AppUserEntity("col-m2", "colm2", "hash", "Cobrador 2", 1, nowTs));
        userRepository.save(new AppUserEntity("col-m3", "colm3", "hash", "Cobrador 3", 1, nowTs));

        RouteEntity route1 = new RouteEntity(r1, "Galería", "col-m1", 1, nowTs);
        route1.setInitialCashBase(new BigDecimal("211000"));
        RouteEntity route2 = new RouteEntity(r2, "pello", "col-m2", 1, nowTs);
        route2.setInitialCashBase(new BigDecimal("400000"));
        RouteEntity route3 = new RouteEntity(r3, "Vacía", "col-m3", 1, nowTs);
        route3.setInitialCashBase(BigDecimal.ZERO);
        routeRepository.saveAll(List.of(route1, route2, route3));

        operatingDateResolver.recordRouteOperatingDate(r1, date1, nowTs, false);
        operatingDateResolver.recordRouteOperatingDate(r2, date2, nowTs, false);
        operatingDateResolver.recordRouteOperatingDate(r3, date2, nowTs, false);

        CustomerEntity c1 = new CustomerEntity(
                "c-multi-1", "Melissa Mora", "DOC-M1", "3001111111", null,
                "Calle 1", "Centro", "Valledupar", "Comerciante", "Tienda", null,
                "ACTIVO", r1, "col-m1", nowTs
        );
        CustomerEntity c2 = new CustomerEntity(
                "c-multi-2", "Cliente Pello", "DOC-M2", "3002222222", null,
                "Calle 2", "Norte", "Valledupar", "Tendero", "Tienda", null,
                "ACTIVO", r2, "col-m2", nowTs
        );
        customerRepository.saveAll(List.of(c1, c2));

        LoanEntity l1 = new LoanEntity(
                "l-multi-1", c1.getId(), r1, "col-m1", null, "MIGRACION",
                new BigDecimal("100000"), new BigDecimal("0.20"), new BigDecimal("20000"),
                new BigDecimal("120000"), 2, "DIARIO",
                date2.minusDays(5).toString(), date1.plusDays(1).toString(),
                "ACTIVO", date2.minusDays(5).toString()
        );
        LoanEntity l2 = new LoanEntity(
                "l-multi-2", c2.getId(), r2, "col-m2", null, "NUEVO",
                new BigDecimal("100000"), new BigDecimal("0.20"), new BigDecimal("20000"),
                new BigDecimal("120000"), 1, "DIARIO",
                date2.toString(), date2.plusDays(1).toString(),
                "ACTIVO", date2.toString()
        );
        loanRepository.saveAll(List.of(l1, l2));

        InstallmentEntity i1 = new InstallmentEntity("i-m1-1", l1.getId(), 1, date1.toString(),
                new BigDecimal("30000"), new BigDecimal("30000"), "PAGADA");
        InstallmentEntity i2 = new InstallmentEntity("i-m1-2", l1.getId(), 2, date1.plusDays(1).toString(),
                new BigDecimal("90000"), BigDecimal.ZERO, "PENDIENTE");
        InstallmentEntity i3 = new InstallmentEntity("i-m2-1", l2.getId(), 1, date2.toString(),
                new BigDecimal("120000"), new BigDecimal("50000"), "PARCIAL");
        installmentRepository.saveAll(List.of(i1, i2, i3));

        PaymentEntity p1 = new PaymentEntity(
                "p-m1", "idem-p-m1", l1.getId(), c1.getId(), "col-m1", null,
                new BigDecimal("30000"), "EFECTIVO", "APLICADO", date1.toString() + "T10:01:07", "Cobro r1"
        );
        PaymentEntity p2 = new PaymentEntity(
                "p-m2", "idem-p-m2", l2.getId(), c2.getId(), "col-m2", null,
                new BigDecimal("50000"), "EFECTIVO", "APLICADO", date2.toString() + "T15:00:00", "Cobro r2"
        );
        paymentRepository.saveAll(List.of(p1, p2));

        cashMovementRepository.save(new CashMovementEntity(
                "cm-m1-p", r1, "col-m1", null, "ENTRADA", "PAGO_CUOTA",
                new BigDecimal("30000"), p1.getId(), "Cobro r1", date1.toString() + "T10:01:07"
        ));
        cashMovementRepository.save(new CashMovementEntity(
                "cm-m2-d", r2, "col-m2", null, "SALIDA", "DESEMBOLSO",
                new BigDecimal("100000"), l2.getId(), "Desembolso r2", date2.toString() + "T14:00:00"
        ));
        cashMovementRepository.save(new CashMovementEntity(
                "cm-m2-p", r2, "col-m2", null, "ENTRADA", "PAGO_CUOTA",
                new BigDecimal("50000"), p2.getId(), "Cobro r2", date2.toString() + "T15:00:00"
        ));

        var m1 = collectionsService.getDailyMetricsForRoute(date1, r1);
        var m2 = collectionsService.getDailyMetricsForRoute(date2, r2);
        var m3 = collectionsService.getDailyMetricsForRoute(date2, r3);
        assertMoney("30000", m1.collectedToday(), "Ruta 1 cobró $30.000 en su jornada date1");
        assertMoney("50000", m2.collectedToday(), "Ruta 2 cobró $50.000 en su jornada date2");
        assertMoney("0", m3.collectedToday(), "Ruta 3 vacía debe reportar $0");
        assertMoney("0", m3.totalActiveDebt(), "Ruta 3 vacía debe reportar $0 en cartera");

        var consolidated = collectionsService.getConsolidatedActiveMetrics();
        assertMoney("80000", consolidated.collectedToday(),
                "Consolidado ALL debe sumar $30.000 (date1) + $50.000 (date2) = $80.000");
        assertMoney("160000", consolidated.totalActiveDebt(),
                "Consolidado ALL cartera activa = $90.000 + $70.000 + $0");
        assertMoney("591000", consolidated.cashBalance(),
                "Consolidado ALL efectivo = ($211k + $30k) + ($400k - $100k + $50k) = $591.000");
        assertMoney("751000", consolidated.totalAdministrativeCapital(),
                "Consolidado ALL patrimonio = $160.000 + $591.000 = $751.000");
    }
}
