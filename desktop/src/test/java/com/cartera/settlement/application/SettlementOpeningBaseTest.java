package com.cartera.settlement.application;

import com.cartera.collections.application.TodayCollectionsService;
import com.cartera.infrastructure.persistence.entity.CashMovementEntity;
import com.cartera.infrastructure.persistence.entity.CustomerEntity;
import com.cartera.infrastructure.persistence.entity.LoanEntity;
import com.cartera.infrastructure.persistence.entity.PaymentEntity;
import com.cartera.infrastructure.persistence.entity.RouteEntity;
import com.cartera.infrastructure.persistence.repository.CashMovementRepository;
import com.cartera.infrastructure.persistence.repository.CustomerRepository;
import com.cartera.infrastructure.persistence.repository.LoanRepository;
import com.cartera.infrastructure.persistence.repository.PaymentRepository;
import com.cartera.infrastructure.persistence.repository.RouteRepository;
import com.cartera.infrastructure.security.UserSession;
import com.cartera.infrastructure.security.UserSessionContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class SettlementOpeningBaseTest {

    @Autowired
    private SettlementUseCase settlementUseCase;

    @Autowired
    private TodayCollectionsService todayCollectionsService;

    @Autowired
    private CashMovementUseCase cashMovementUseCase;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private CashMovementRepository cashMovementRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private RouteRepository routeRepository;

    @BeforeEach
    void authenticate() {
        UserSessionContext.setSession(new UserSession("usr-admin-1", "admin", "Admin", "ADMIN"));
    }

    @AfterEach
    void clearSession() {
        UserSessionContext.clear();
    }

    @Test
    void openingRouteBaseAddsToCollectedTodayAndClosesExact() {
        LocalDate testDate = LocalDate.of(2026, 12, 2);
        String dateStr = testDate.format(DateTimeFormatter.ISO_LOCAL_DATE);
        String collectorId = "usr-col-1";
        String[] ids = createSampleCustomerAndLoan("route-norte", collectorId, new BigDecimal("300000"));
        String customerId = ids[0];
        String loanId = ids[1];

        // Cobrado hoy: $175.000 en efectivo
        paymentRepository.save(new PaymentEntity(
                UUID.randomUUID().toString(),
                UUID.randomUUID().toString(),
                loanId,
                customerId,
                collectorId,
                null,
                new BigDecimal("175000"),
                "EFECTIVO",
                "APLICADO",
                dateStr + "T10:15:00",
                null
        ));

        // 1. Compatibilidad hacia atrás (sin base -> openingRouteBase = 0)
        var legacySummary = settlementUseCase.getOrCreateDaySummary(collectorId, testDate);
        assertEquals(0, BigDecimal.ZERO.compareTo(legacySummary.openingRouteBase()));
        assertEquals(0, new BigDecimal("175000").compareTo(legacySummary.collectedPlusBase()));
        assertEquals(0, new BigDecimal("175000").compareTo(legacySummary.netExpectedCash()));

        // 2. Opción B: Base de inicio $50.000 -> Cobrado + Base = $225.000
        var withBase = settlementUseCase.getOrCreateDaySummary(collectorId, testDate, new BigDecimal("50000"));
        assertEquals(0, new BigDecimal("50000").compareTo(withBase.openingRouteBase()));
        assertEquals(0, new BigDecimal("225000").compareTo(withBase.collectedPlusBase()));
        assertEquals(0, new BigDecimal("225000").compareTo(withBase.netExpectedCash()));

        // 3. Rechaza base negativa
        assertThrows(IllegalArgumentException.class, () -> settlementUseCase.closeSettlement(
                withBase.sessionId(),
                new BigDecimal("225000"),
                new BigDecimal("-1000"),
                BigDecimal.ZERO,
                null,
                null,
                "usr-admin-1"
        ));

        // 4. Cierre exacto entregando $225.000 -> diferencia = $0, inmutable
        var closed = settlementUseCase.closeSettlement(
                withBase.sessionId(),
                new BigDecimal("225000"),
                new BigDecimal("50000"),
                BigDecimal.ZERO,
                null,
                null,
                "usr-admin-1"
        );
        assertEquals(0, new BigDecimal("225000").compareTo(closed.getExpectedCollection()));
        assertEquals(0, new BigDecimal("225000").compareTo(closed.getActualCollection()));
        assertEquals(0, BigDecimal.ZERO.compareTo(closed.getCashDifference()));
        assertTrue(closed.getDifferenceJustification().contains("Base inicio ruta"));
    }

    @Test
    void nextOpeningUsesCountedCashAcrossSkippedDaysAndAddsNewFunding() {
        String collector = "usr-col-1";
        LocalDate day = LocalDate.of(2026, 12, 16);
        BigDecimal base = new BigDecimal("300000");
        var summary = settlementUseCase.getOrCreateDaySummary(collector, day, base);
        var counted = new BigDecimal("290000");
        var closed = settlementUseCase.closeSettlement(summary.sessionId(), counted, base,
                BigDecimal.ZERO, null, "Faltante documentado", "usr-admin-1");
        LocalDate next = day.plusDays(3);
        assertEquals(0, counted.compareTo(settlementUseCase.resolveOpeningRouteBase(collector, next)));

        cashMovementRepository.save(new CashMovementEntity(UUID.randomUUID().toString(),
                "route-norte", collector, null, "INGRESO", "INYECCION_CAPITAL",
                new BigDecimal("20000"), null, "Fondeo", next + "T07:00:00"));
        assertEquals(0, new BigDecimal("310000").compareTo(
                settlementUseCase.resolveOpeningRouteBase(collector, next)));

        // Compatibilidad con retiros asociados a liquidaciones antiguas.
        cashMovementRepository.save(new CashMovementEntity(UUID.randomUUID().toString(),
                "route-norte", collector, summary.sessionId(), "EGRESO", "RECAUDO_OFICINA",
                new BigDecimal("50000"), closed.getId(), "Retiro histórico", day + "T23:59:00"));
        assertEquals(0, new BigDecimal("260000").compareTo(
                settlementUseCase.resolveOpeningRouteBase(collector, next)));
    }

    @Test
    void openingRouteBaseSubtractsRouteExpensesAccurately() {
        LocalDate testDate = LocalDate.of(2026, 12, 3);
        String dateStr = testDate.format(DateTimeFormatter.ISO_LOCAL_DATE);
        String collectorId = "usr-col-1";
        String[] ids = createSampleCustomerAndLoan("route-norte", collectorId, new BigDecimal("300000"));
        String customerId = ids[0];
        String loanId = ids[1];

        paymentRepository.save(new PaymentEntity(
                UUID.randomUUID().toString(),
                UUID.randomUUID().toString(),
                loanId,
                customerId,
                collectorId,
                null,
                new BigDecimal("175000"),
                "EFECTIVO",
                "APLICADO",
                dateStr + "T10:30:00",
                null
        ));

        var initial = settlementUseCase.getOrCreateDaySummary(collectorId, testDate, new BigDecimal("50000"));
        cashMovementRepository.save(new CashMovementEntity(
                UUID.randomUUID().toString(),
                "route-norte",
                collectorId,
                initial.sessionId(),
                "EGRESO",
                SettlementUseCase.CAT_GASTO_GASOLINA,
                new BigDecimal("10000"),
                initial.sessionId(),
                "Gasolina",
                dateStr + "T11:00:00"
        ));

        var updated = settlementUseCase.getOrCreateDaySummary(collectorId, testDate, new BigDecimal("50000"));
        assertEquals(0, new BigDecimal("225000").compareTo(updated.collectedPlusBase()));
        assertEquals(0, new BigDecimal("10000").compareTo(updated.routeExpenses()));
        assertEquals(0, new BigDecimal("215000").compareTo(updated.netExpectedCash()));
    }

    @Test
    void paperworkWithdrawalDropsPaperworkWithoutChangingAdministrative() {
        String routeId = "route-pap-test-" + UUID.randomUUID().toString().substring(0, 6);
        String collectorId = "usr-col-1";
        LocalDate today = LocalDate.now();
        String now = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        routeRepository.save(new RouteEntity(routeId, "Ruta Papelería Test", collectorId, 1, now));
        String loanId = createSampleCustomerAndLoan(routeId, collectorId, new BigDecimal("300000"))[1];

        // Simular préstamo nuevo de $300.000 con $15.000 de papelería retenida (desembolso físico = $285.000)
        cashMovementRepository.save(new CashMovementEntity(
                UUID.randomUUID().toString(),
                routeId,
                collectorId,
                null,
                "EGRESO",
                "DESEMBOLSO",
                new BigDecimal("285000"),
                loanId,
                "Desembolso neto prueba papelería",
                now
        ));

        assertEquals(0, new BigDecimal("15000").compareTo(todayCollectionsService.getPaperworkAvailableBalance(routeId)));
        BigDecimal adminBefore = todayCollectionsService.getDailyMetricsForRoute(today, routeId).totalAdministrativeCapital();

        // Retirar $15.000 de papelería -> papelería queda en $0 y Administrativo permanece idéntico
        cashMovementRepository.save(new CashMovementEntity(
                UUID.randomUUID().toString(),
                routeId,
                collectorId,
                null,
                "EGRESO",
                "RETIRO_PAPELERIA",
                new BigDecimal("15000"),
                null,
                "Retiro utilidad papelería",
                now
        ));

        assertEquals(0, BigDecimal.ZERO.compareTo(todayCollectionsService.getPaperworkAvailableBalance(routeId)));
        BigDecimal adminAfter = todayCollectionsService.getDailyMetricsForRoute(today, routeId).totalAdministrativeCapital();
        assertEquals(0, adminBefore.compareTo(adminAfter), "Retirar papelería nunca debe cambiar el Administrativo");
    }

    @Test
    void automaticOpeningBaseExcludesPaperworkAndSubtractsRecaudoOnce() {
        String collectorId = "usr-col-1";
        LocalDate day1 = LocalDate.of(2026, 12, 10);
        LocalDate day2 = LocalDate.of(2026, 12, 11);
        LocalDate day3 = LocalDate.of(2026, 12, 12);
        String day1Str = day1.format(DateTimeFormatter.ISO_LOCAL_DATE);

        // Limpiar saldo previo de route-norte midiendo delta sobre la base automática existente
        BigDecimal baselineBefore = settlementUseCase.computeAutomaticOpeningRouteBase(collectorId, day1);
        String[] ids = createSampleCustomerAndLoan("route-norte", collectorId, new BigDecimal("300000"));
        String customerId = ids[0];
        String loanId = ids[1];

        // Día 1: Inyección de $380.000 + préstamo de $300.000 con $15.000 papelería (desembolso físico $285.000)
        cashMovementRepository.save(new CashMovementEntity(
                UUID.randomUUID().toString(),
                "route-norte",
                collectorId,
                null,
                "INGRESO",
                "INYECCION_CAPITAL",
                new BigDecimal("380000"),
                null,
                "Base inicial prueba automática",
                day1Str + "T07:00:00"
        ));
        cashMovementRepository.save(new CashMovementEntity(
                UUID.randomUUID().toString(),
                "route-norte",
                collectorId,
                null,
                "EGRESO",
                "DESEMBOLSO",
                new BigDecimal("285000"),
                loanId,
                "Desembolso neto con $15k papelería",
                day1Str + "T09:00:00"
        ));

        // En Día 2 (dejando en ruta), la base automática debe subir exactamente +$80.000 ($380k - $300k), EXCLUYENDO los $15k de papelería!
        BigDecimal day2AutoBase = settlementUseCase.computeAutomaticOpeningRouteBase(collectorId, day2);
        assertEquals(0, baselineBefore.add(new BigDecimal("80000")).compareTo(day2AutoBase),
                "La base automática del Día 2 debe excluir los $15.000 de papelería");

        cashMovementRepository.save(new CashMovementEntity(
                UUID.randomUUID().toString(), "route-norte", collectorId, null,
                "EGRESO", "RECAUDO_OFICINA", new BigDecimal("50000"), null,
                "Recaudo antes del cierre", day2 + "T15:00:00"));
        var day2Summary = settlementUseCase.getOrCreateDaySummary(collectorId, day2, day2AutoBase);
        assertEquals(0, new BigDecimal("50000").compareTo(day2Summary.withdrawnToOfficeToday()));
        assertEquals(0, day2AutoBase.subtract(new BigDecimal("50000")).compareTo(day2Summary.netExpectedCash()));
        long movements = cashMovementRepository.count();
        settlementUseCase.closeSettlement(
                day2Summary.sessionId(),
                day2Summary.netExpectedCash(),
                day2AutoBase,
                BigDecimal.ZERO,
                null,
                null,
                "usr-admin-1"
        );

        assertEquals(movements, cashMovementRepository.count());
        BigDecimal day3AutoBase = settlementUseCase.computeAutomaticOpeningRouteBase(collectorId, day3);
        assertEquals(0, day2AutoBase.subtract(new BigDecimal("50000")).compareTo(day3AutoBase),
                "El recaudo de $50.000 debe bajar exactamente $50.000 la base automática de mañana");
    }

    @Test
    void settlementSubtractsTodayDisbursementsAndIgnoresOrphanMovementsForExactMobileParity() {
        String routeId = "rt-parity-" + UUID.randomUUID().toString().substring(0, 8);
        String collectorId = "usr-col-1";
        LocalDate priorDay = LocalDate.of(2026, 11, 27);
        LocalDate today = LocalDate.of(2026, 11, 28);
        String priorStr = priorDay.format(DateTimeFormatter.ISO_LOCAL_DATE);
        String todayStr = today.format(DateTimeFormatter.ISO_LOCAL_DATE);

        routeRepository.save(new RouteEntity(routeId, "Galeria Paridad Test", collectorId, 1, priorStr + "T08:00:00"));
        UserSessionContext.setSelectedRouteId(routeId);

        // Base física real al cierre del día anterior: $656.000
        cashMovementRepository.save(new CashMovementEntity(
                UUID.randomUUID().toString(), routeId, collectorId, null,
                "ENTRADA", "INYECCION_CAPITAL", new BigDecimal("656000"), null,
                "Saldo real día anterior", priorStr + "T08:00:00"
        ));
        // Movimientos huérfanos históricos (NO deben alterar ni Base de Inicio ni Panel Principal):
        // +$530.000 COBRO_HISTORICO sin pago padre + -$500.000 DESEMBOLSO sin préstamo padre (+$30.000 ruido!)
        cashMovementRepository.save(new CashMovementEntity(
                UUID.randomUUID().toString(), routeId, collectorId, null,
                "ENTRADA", "COBRO_HISTORICO", new BigDecimal("530000"), "pay-deleted-orphan",
                "Cobro histórico huérfano", priorStr + "T09:00:00"
        ));
        cashMovementRepository.save(new CashMovementEntity(
                UUID.randomUUID().toString(), routeId, collectorId, null,
                "SALIDA", "DESEMBOLSO", new BigDecimal("500000"), "loan-deleted-orphan-130",
                "Desembolso huérfano crédito eliminado", priorStr + "T10:00:00"
        ));

        // 1. Base de Inicio automática al amanecer del 28/11 debe ser exactamente $656.000 (0 ruido de huérfanos)
        BigDecimal openingBase = settlementUseCase.computeAutomaticOpeningRouteBase(collectorId, today);
        assertEquals(0, new BigDecimal("656000").compareTo(openingBase),
                "La base automática debe ignorar COBRO_HISTORICO y DESEMBOLSO huérfanos ($656.000 exactos)");

        // 2. Hoy (28/11): Cobro efectivo $52.000 + 2 préstamos nuevos desembolsados por $200.000 y $500.000 ($700.000)
        String[] loan1 = createSampleCustomerAndLoan(routeId, collectorId, new BigDecimal("200000"));
        String[] loan2 = createSampleCustomerAndLoan(routeId, collectorId, new BigDecimal("500000"));

        String payId = "pay-parity-" + UUID.randomUUID();
        paymentRepository.save(new PaymentEntity(
                payId, "idem-" + payId, loan1[1], loan1[0], collectorId, null,
                new BigDecimal("52000"), "EFECTIVO", "APLICADO",
                todayStr + "T10:00:00", "Cobro efectivo del día"
        ));
        cashMovementRepository.save(new CashMovementEntity(
                UUID.randomUUID().toString(), routeId, collectorId, null,
                "ENTRADA", "PAGO_CUOTA", new BigDecimal("52000"), payId,
                "Cobro efectivo del día", todayStr + "T10:00:00"
        ));
        cashMovementRepository.save(new CashMovementEntity(
                UUID.randomUUID().toString(), routeId, collectorId, null,
                "SALIDA", "DESEMBOLSO", new BigDecimal("200000"), loan1[1],
                "Desembolso préstamo #1", todayStr + "T13:44:00"
        ));
        cashMovementRepository.save(new CashMovementEntity(
                UUID.randomUUID().toString(), routeId, collectorId, null,
                "SALIDA", "DESEMBOLSO", new BigDecimal("500000"), loan2[1],
                "Desembolso préstamo #2", todayStr + "T16:29:00"
        ));

        // 3. Paridad exacta con Móvil: $52.000 + $656.000 - $0 gastos - $700.000 salidas = $8.000
        var preview = settlementUseCase.previewDaySummary(collectorId, today, openingBase);
        assertEquals(0, new BigDecimal("708000").compareTo(preview.collectedPlusBase()));
        assertEquals(0, new BigDecimal("700000").compareTo(preview.disbursedToday()));
        assertEquals(0, new BigDecimal("8000").compareTo(preview.netExpectedCash()),
                "Efectivo Neto a Rendir debe descontar Salidas/Desembolsos ($700.000) -> $8.000 exactos");

        // 4. Panel Principal (TodayCollectionsService) y Caja de Ruta (CashMovementUseCase) deben cuadrar en $8.000
        var dailyMetrics = todayCollectionsService.getDailyMetricsForRoute(today, routeId);
        assertEquals(0, new BigDecimal("8000").compareTo(dailyMetrics.cashBalance()),
                "Panel Principal debe ignorar desembolso huérfano y cuadrar exactamente en $8.000");
        assertEquals(0, new BigDecimal("8000").compareTo(cashMovementUseCase.availableBalance(routeId)),
                "Caja de Ruta debe ignorar COBRO_HISTORICO y DESEMBOLSO huérfanos y cuadrar en $8.000 (no -$492.000)");
        var visibleMovements = cashMovementUseCase.listPhysicalMovements(routeId);
        assertEquals(4, visibleMovements.size(),
                "Historial de Caja de Ruta debe omitir movimientos huérfanos para que Entradas - Salidas = Base en Caja");

        // 5. Cerrar liquidación con $8.000 entregados -> $0 de diferencia (cuadrado exacto)
        var summary = settlementUseCase.getOrCreateDaySummary(collectorId, today, openingBase);
        var closed = settlementUseCase.closeSettlement(
                summary.sessionId(), new BigDecimal("8000"), openingBase,
                BigDecimal.ZERO, null, null, "usr-admin-1"
        );
        assertEquals(0, new BigDecimal("8000").compareTo(closed.getExpectedCollection()));
        assertEquals(0, BigDecimal.ZERO.compareTo(closed.getCashDifference()));
    }

    private String[] createSampleCustomerAndLoan(String routeId, String collectorId, BigDecimal principal) {
        String now = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        String customerId = "cust-" + UUID.randomUUID();
        customerRepository.save(new CustomerEntity(
                customerId,
                "Cliente Test " + customerId.substring(0, 8),
                "DOC-" + UUID.randomUUID().toString().substring(0, 8),
                "3000000000",
                null,
                "Calle Test",
                "Centro",
                "Sincelejo",
                "Comerciante",
                "Negocio",
                null,
                "ACTIVO",
                routeId,
                collectorId,
                now
        ));

        String loanId = "loan-" + UUID.randomUUID();
        BigDecimal interest = principal.multiply(new BigDecimal("0.20"));
        BigDecimal totalAgreed = principal.add(interest);
        loanRepository.save(new LoanEntity(
                loanId,
                customerId,
                routeId,
                collectorId,
                null,
                "NUEVO",
                principal,
                new BigDecimal("20"),
                interest,
                totalAgreed,
                30,
                "DIARIO",
                LocalDate.now().toString(),
                LocalDate.now().plusDays(30).toString(),
                "ACTIVO",
                now
        ));
        return new String[]{customerId, loanId};
    }
}
