package com.cartera.loans.application;

import com.cartera.CarteraInfrastructureApplication;
import com.cartera.infrastructure.persistence.entity.AppUserEntity;
import com.cartera.infrastructure.persistence.entity.CashMovementEntity;
import com.cartera.infrastructure.persistence.entity.CustomerEntity;
import com.cartera.infrastructure.persistence.entity.InstallmentEntity;
import com.cartera.infrastructure.persistence.entity.LoanEntity;
import com.cartera.infrastructure.persistence.entity.RouteEntity;
import com.cartera.infrastructure.persistence.entity.SystemSettingEntity;
import com.cartera.infrastructure.persistence.repository.*;
import com.cartera.infrastructure.security.AuthService;
import com.cartera.infrastructure.security.PasswordHasher;
import com.cartera.infrastructure.security.UserSession;
import com.cartera.infrastructure.security.UserSessionContext;
import com.cartera.loans.application.CreateLoanUseCase.CreateLoanCommand;
import com.cartera.loans.application.EditUnpaidLoanUseCase.EditUnpaidLoanCommand;
import com.cartera.loans.application.RescheduleLoanDueDatesUseCase.RescheduleCommand;
import com.cartera.payments.application.RecordPaymentUseCase;
import com.cartera.payments.application.RecordPaymentUseCase.RecordPaymentCommand;
import com.cartera.renewals.application.RenewLoanUseCase;
import com.cartera.renewals.application.RenewLoanUseCase.RenewLoanCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = CarteraInfrastructureApplication.class)
class LoanGuardrailsAndSafeEditingTest {

    private static Path tempDb;

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) throws Exception {
        tempDb = Files.createTempFile("kredia-spec025-", ".db");
        tempDb.toFile().deleteOnExit();
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + tempDb.toAbsolutePath());
        registry.add("cartera.demo-data.enabled", () -> "false");
    }

    @Autowired private AuthService authService;
    @Autowired private AppUserRepository userRepository;
    @Autowired private RouteRepository routeRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private LoanRepository loanRepository;
    @Autowired private InstallmentRepository installmentRepository;
    @Autowired private CashMovementRepository cashMovementRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private SystemSettingRepository settingRepository;
    @Autowired private CreateLoanUseCase createLoanUseCase;
    @Autowired private RenewLoanUseCase renewLoanUseCase;
    @Autowired private EditUnpaidLoanUseCase editUnpaidLoanUseCase;
    @Autowired private RescheduleLoanDueDatesUseCase rescheduleLoanDueDatesUseCase;
    @Autowired private RecordPaymentUseCase recordPaymentUseCase;

    private String adminId;
    private String collectorId;
    private String routeId;

    @BeforeEach
    void setUp() {
        adminId = "adm-025";
        collectorId = "col-025";
        routeId = "rt-025";

        if (userRepository.findById(adminId).isEmpty()) {
            userRepository.saveAndFlush(new AppUserEntity(
                    adminId, "admin025", PasswordHasher.hash("Test1234!"), "Admin 025", 1, "2026-12-16T08:00:00"
            ));
            authService.assignRole(adminId, "ADMIN");
        }
        if (userRepository.findById(collectorId).isEmpty()) {
            userRepository.saveAndFlush(new AppUserEntity(
                    collectorId, "col025", PasswordHasher.hash("Test1234!"), "Cobrador 025", 1, "2026-12-16T08:00:00"
            ));
            authService.assignRole(collectorId, "COBRADOR");
        }
        if (routeRepository.findById(routeId).isEmpty()) {
            RouteEntity r = new RouteEntity(routeId, "Ruta 025", collectorId, 1, "2026-12-16T08:00:00");
            r.setInitialCashBase(new BigDecimal("1000000"));
            routeRepository.saveAndFlush(r);
        }
        settingRepository.saveAndFlush(new SystemSettingEntity("paperwork_enabled", "false", "2026-12-16T08:00:00"));
        settingRepository.saveAndFlush(new SystemSettingEntity("exclude_sundays", "true", "2026-12-16T08:00:00"));
        settingRepository.saveAndFlush(new SystemSettingEntity("route_allow_new_loans", "true", "2026-12-16T08:00:00"));
        UserSessionContext.setSession(new UserSession(adminId, "admin025", "Admin 025", "ADMIN"));
    }

    @AfterEach
    void tearDown() {
        UserSessionContext.clear();
    }

    private CustomerEntity createTestCustomer(String suffix) {
        String id = "cust-025-" + suffix;
        CustomerEntity c = new CustomerEntity(
                id, "Isabella Bermúdez " + suffix, "100331" + suffix, "3046482271", "",
                "Centro", "Galería", "Barranquilla", "Comercio", "Tienda", "",
                "ACTIVO", routeId, collectorId, "2026-12-16T08:00:00"
        );
        return customerRepository.saveAndFlush(c);
    }

    @Test
    void collectorAgreedSaturdayFirstDueDateOnWednesdayCreatesExactWeeklyScheduleAndRenewal() {
        CustomerEntity cust = createTestCustomer("wed-sat");
        LocalDate wednesday = LocalDate.of(2026, 12, 16);
        LocalDate saturday = CreateLoanUseCase.nextAgreedWeekday(wednesday, DayOfWeek.SATURDAY);
        assertEquals(LocalDate.of(2026, 12, 19), saturday);
        assertEquals(LocalDate.of(2026, 12, 26), CreateLoanUseCase.nextAgreedWeekday(saturday, DayOfWeek.SATURDAY));

        // Sesión de COBRADOR
        UserSessionContext.setSession(new UserSession(collectorId, "col025", "Cobrador 025", "COBRADOR"));

        // Tope de 45 días para cobrador
        assertThrows(IllegalArgumentException.class, () ->
                createLoanUseCase.execute(new CreateLoanCommand(
                        cust.getId(), routeId, collectorId,
                        new BigDecimal("400000"), new BigDecimal("0.2000"), new BigDecimal("480000"),
                        4, "SEMANAL", wednesday, collectorId,
                        BigDecimal.ZERO, false, Set.of(), null, null,
                        wednesday.plusDays(60)
                )));

        LoanEntity loan = createLoanUseCase.execute(new CreateLoanCommand(
                cust.getId(), routeId, collectorId,
                new BigDecimal("400000"), new BigDecimal("0.2000"), new BigDecimal("480000"),
                4, "SEMANAL", wednesday, collectorId,
                BigDecimal.ZERO, false, Set.of(), null, null,
                saturday
        ));

        assertEquals("2026-12-16", loan.getStartDate());
        List<InstallmentEntity> insts = installmentRepository.findByLoanIdOrderByInstallmentNumberAsc(loan.getId());
        assertEquals(4, insts.size());
        assertEquals("2026-12-19", insts.get(0).getDueDate());
        assertEquals("2026-12-26", insts.get(1).getDueDate());
        assertEquals("2027-01-02", insts.get(2).getDueDate());
        assertEquals("2027-01-09", insts.get(3).getDueDate());
        assertEquals("2027-01-09", loan.getEndDate());

        // Renovar con fecha acordada Sábado 2026-12-26
        UserSessionContext.setSession(new UserSession(adminId, "admin025", "Admin 025", "ADMIN"));
        recordPaymentUseCase.execute(new RecordPaymentCommand(
                loan.getId(), new BigDecimal("240000"), "EFECTIVO", collectorId, wednesday, UUID.randomUUID().toString()
        ));

        LocalDate renewalStart = LocalDate.of(2026, 12, 23); // Miércoles
        LocalDate renewalFirstSat = LocalDate.of(2026, 12, 26); // Sábado
        var renRes = renewLoanUseCase.execute(new RenewLoanCommand(
                loan.getId(), new BigDecimal("400000"), new BigDecimal("0.20"), new BigDecimal("480000"),
                4, "SEMANAL", renewalStart, BigDecimal.ZERO, adminId
        ).withFirstDueDate(renewalFirstSat));

        List<InstallmentEntity> renInsts = installmentRepository.findByLoanIdOrderByInstallmentNumberAsc(renRes.newLoanId());
        assertEquals(4, renInsts.size());
        assertEquals("2026-12-26", renInsts.get(0).getDueDate());
        assertEquals("2027-01-02", renInsts.get(1).getDueDate());
    }

    @Test
    void editUnpaidLoanSwitches30DailyTo4WeeklyWithZeroBaseDriftAndAdjustsOnCapitalChange() {
        CustomerEntity cust = createTestCustomer("edit-unpaid");
        LocalDate start = LocalDate.of(2026, 12, 16);

        LoanEntity loan = createLoanUseCase.execute(new CreateLoanCommand(
                cust.getId(), routeId, collectorId,
                new BigDecimal("400000"), new BigDecimal("0.2000"), new BigDecimal("480000"),
                30, "DIARIO", start, adminId, BigDecimal.ZERO
        ));
        assertEquals(30, installmentRepository.findByLoanIdOrderByInstallmentNumberAsc(loan.getId()).size());

        // Cobrador bloqueado
        UserSessionContext.setSession(new UserSession(collectorId, "col025", "Cobrador 025", "COBRADOR"));
        assertThrows(SecurityException.class, () -> editUnpaidLoanUseCase.execute(new EditUnpaidLoanCommand(
                loan.getId(), new BigDecimal("400000"), new BigDecimal("20"), 4, "SEMANAL",
                LocalDate.of(2026, 12, 19), "Intento cobrador"
        )));

        // Admin corrige 30 DIARIO -> 4 SEMANAL Sábados con mismo capital ($400k -> $0 drift)
        UserSessionContext.setSession(new UserSession(adminId, "admin025", "Admin 025", "ADMIN"));
        var edited = editUnpaidLoanUseCase.execute(new EditUnpaidLoanCommand(
                loan.getId(), new BigDecimal("400000"), new BigDecimal("20"), 4, "SEMANAL",
                LocalDate.of(2026, 12, 19), "Error de modalidad diario vs semanal"
        ));

        assertTrue(edited.prunedSurplusInstallments());
        assertEquals("SEMANAL", edited.loan().getFrequency());
        assertEquals(4, edited.loan().getInstallmentCount());
        assertEquals(0, new BigDecimal("480000").compareTo(edited.loan().getTotalAgreed()));
        List<InstallmentEntity> afterEdit = installmentRepository.findByLoanIdOrderByInstallmentNumberAsc(loan.getId());
        assertEquals(4, afterEdit.size());
        assertEquals("2026-12-19", afterEdit.get(0).getDueDate());
        assertEquals(0, new BigDecimal("120000").compareTo(afterEdit.get(0).getAmount()));

        BigDecimal disbBeforeCapChange = cashMovementRepository.findByRouteId(routeId).stream()
                .filter(m -> loan.getId().equals(m.getReferenceId()) && "DESEMBOLSO".equalsIgnoreCase(m.getCategory()))
                .map(CashMovementEntity::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, new BigDecimal("400000").compareTo(disbBeforeCapChange));

        // Cambiar capital $400k -> $300k actualiza exactamente DESEMBOLSO a $300k
        editUnpaidLoanUseCase.execute(new EditUnpaidLoanCommand(
                loan.getId(), new BigDecimal("300000"), new BigDecimal("20"), 4, "SEMANAL",
                LocalDate.of(2026, 12, 19), "Corrección capital a 300k"
        ));
        BigDecimal disbAfterCapChange = cashMovementRepository.findByRouteId(routeId).stream()
                .filter(m -> loan.getId().equals(m.getReferenceId()) && "DESEMBOLSO".equalsIgnoreCase(m.getCategory()))
                .map(CashMovementEntity::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, new BigDecimal("300000").compareTo(disbAfterCapChange));

        // Con un abono aplicado, EditUnpaidLoan debe bloquearse y RescheduleLoanDueDates solo mueve cuotas pendientes
        recordPaymentUseCase.execute(new RecordPaymentCommand(
                loan.getId(), new BigDecimal("90000"), "EFECTIVO", collectorId, start, UUID.randomUUID().toString()
        ));

        assertThrows(IllegalStateException.class, () -> editUnpaidLoanUseCase.execute(new EditUnpaidLoanCommand(
                loan.getId(), new BigDecimal("300000"), new BigDecimal("20"), 6, "SEMANAL",
                LocalDate.of(2026, 12, 19), "Ya tiene abono"
        )));

        long cashCountBefore = cashMovementRepository.findByRouteId(routeId).size();
        var resched = rescheduleLoanDueDatesUseCase.execute(new RescheduleCommand(
                loan.getId(), LocalDate.of(2026, 12, 28), "Cambio a lunes acordado"
        ));
        assertEquals(3, resched.updatedCount());
        List<InstallmentEntity> afterResched = installmentRepository.findByLoanIdOrderByInstallmentNumberAsc(loan.getId());
        assertEquals("2026-12-19", afterResched.get(0).getDueDate());
        assertEquals(0, BigDecimal.ZERO.compareTo(afterResched.get(0).getPendingAmount()));
        assertTrue("PAGADA".equalsIgnoreCase(afterResched.get(0).getStatus()) || "ADELANTADA".equalsIgnoreCase(afterResched.get(0).getStatus()));
        assertEquals("2026-12-28", afterResched.get(1).getDueDate());
        assertEquals("2027-01-04", afterResched.get(2).getDueDate());
        assertEquals("2027-01-11", afterResched.get(3).getDueDate());
        assertEquals("2027-01-11", resched.loan().getEndDate());
        assertEquals(cashCountBefore, cashMovementRepository.findByRouteId(routeId).size());
        assertTrue(auditLogRepository.findAll().stream().anyMatch(a -> "REPROGRAMAR_FECHAS_CUOTAS".equals(a.getAction())));
    }
}
