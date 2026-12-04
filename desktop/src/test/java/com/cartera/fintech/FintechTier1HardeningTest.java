package com.cartera.fintech;

import com.cartera.analytics.application.FraudDetectionService;
import com.cartera.analytics.application.PortfolioAnalyticsService;
import com.cartera.customers.application.HabeasDataArcoService;
import com.cartera.domain.money.Money;
import com.cartera.infrastructure.persistence.entity.*;
import com.cartera.infrastructure.persistence.repository.*;
import com.cartera.infrastructure.security.AuthService;
import com.cartera.infrastructure.security.LoginLockoutService;
import com.cartera.infrastructure.security.PasswordHasher;
import com.cartera.infrastructure.security.RememberedLoginStore;
import com.cartera.infrastructure.security.TotpMfaService;
import com.cartera.infrastructure.telemetry.DesktopTelemetryService;
import com.cartera.infrastructure.version.DesktopOtaService;
import com.cartera.infrastructure.version.DesktopUpdateChecker;
import com.cartera.infrastructure.version.OtaSignatureVerifier;
import com.cartera.ledger.application.DoubleEntryAccountingService;
import com.cartera.ledger.application.ImmutableLedgerService;
import com.cartera.loans.domain.DelinquencyStrategy;
import com.cartera.loans.domain.LoanCalculator;
import com.cartera.reports.application.ExcelReportExporter;
import com.cartera.sync.infrastructure.LanSyncServerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:sqlite:file:fintech_tier1_hardening_test?mode=memory&cache=shared",
        "cartera.demo-data.enabled=false",
        "cartera.sync.port=0"
})
class FintechTier1HardeningTest {

    @Autowired AuthService authService;
    @Autowired LoginLockoutService lockoutService;
    @Autowired TotpMfaService totpMfaService;
    @Autowired AppUserRepository userRepository;
    @Autowired CustomerRepository customerRepository;
    @Autowired LoanRepository loanRepository;
    @Autowired InstallmentRepository installmentRepository;
    @Autowired PaymentRepository paymentRepository;
    @Autowired CashMovementRepository cashMovementRepository;
    @Autowired DailySettlementRepository settlementRepository;
    @Autowired CollectionSessionRepository sessionRepository;
    @Autowired RouteRepository routeRepository;
    @Autowired AuditLogRepository auditLogRepository;
    @Autowired ImmutableLedgerService ledgerService;
    @Autowired DoubleEntryAccountingService doubleEntryService;
    @Autowired HabeasDataArcoService habeasDataArcoService;
    @Autowired PortfolioAnalyticsService analyticsService;
    @Autowired FraudDetectionService fraudDetectionService;
    @Autowired DesktopTelemetryService telemetryService;
    @Autowired ExcelReportExporter excelReportExporter;
    @Autowired JdbcTemplate jdbcTemplate;

    @BeforeEach
    void resetLockout() {
        lockoutService.resetAll();
    }

    @Test
    void bruteForceLockoutBlocksAfterFiveFailedAttempts() {
        String uname = "admin_lock_" + UUID.randomUUID().toString().substring(0, 6);
        String uid = "usr-" + uname;
        userRepository.save(new AppUserEntity(uid, uname, PasswordHasher.hash("ClaveFuerte2026!"), "Admin Lock", 1, Instant.now().toString()));
        authService.assignRole(uid, "ADMIN");

        for (int i = 0; i < 4; i++) {
            var res = authService.authenticateWithDetails(uname, "mala-clave", null);
            assertFalse(res.ok());
            assertFalse(res.locked());
        }
        var fifth = authService.authenticateWithDetails(uname, "mala-clave", null);
        assertFalse(fifth.ok());
        assertTrue(fifth.locked(), "5to fallo debe activar bloqueo temporal");

        // Incluso con la contraseña correcta, debe seguir bloqueado
        var blockedEvenWithValid = authService.authenticateWithDetails(uname, "ClaveFuerte2026!", null);
        assertFalse(blockedEvenWithValid.ok());
        assertTrue(blockedEvenWithValid.locked());

        lockoutService.recordSuccess(uname);
        var okAfterReset = authService.authenticateWithDetails(uname, "ClaveFuerte2026!", null);
        assertTrue(okAfterReset.ok());
    }

    @Test
    void totp2faEnrollmentVerificationAntiReplayAndRecoveryCodes() {
        String uname = "admin_mfa_" + UUID.randomUUID().toString().substring(0, 6);
        String uid = "usr-" + uname;
        userRepository.save(new AppUserEntity(uid, uname, PasswordHasher.hash("MfaClave2026!"), "Admin MFA", 1, Instant.now().toString()));
        authService.assignRole(uid, "ADMIN");

        var enrollment = totpMfaService.beginEnrollment(uid, uname, "Kredia");
        assertNotNull(enrollment.base32Secret());
        assertTrue(enrollment.otpAuthUri().startsWith("otpauth://totp/"));
        assertEquals(8, enrollment.recoveryCodes().size());
        assertFalse(totpMfaService.isMfaEnabled(uid));

        Instant t0 = Instant.ofEpochSecond(1_700_000_010L);
        String code0 = TotpMfaService.generateCurrentCode(enrollment.base32Secret(), t0);
        assertTrue(totpMfaService.confirmEnrollment(uid, code0, t0));
        assertTrue(totpMfaService.isMfaEnabled(uid));

        // Login sin código 2FA debe pedir MFA
        var noCode = authService.authenticateWithDetails(uname, "MfaClave2026!", null);
        assertFalse(noCode.ok());
        assertTrue(noCode.mfaRequired());

        // Anti-replay: reutilizar el mismo código de la ventana t0 debe rechazarse
        assertFalse(totpMfaService.verifyCode(uid, code0, t0));

        // Siguiente ventana de 30s acepta nuevo código
        Instant t1 = t0.plusSeconds(30);
        String code1 = TotpMfaService.generateCurrentCode(enrollment.base32Secret(), t1);
        assertTrue(totpMfaService.verifyCode(uid, code1, t1));

        // Código de recuperación funciona 1 sola vez
        String recovery = enrollment.recoveryCodes().get(0);
        var withRecovery = authService.authenticateWithDetails(uname, "MfaClave2026!", recovery);
        assertTrue(withRecovery.ok());
        assertFalse(totpMfaService.verifyCode(uid, recovery, t1));

        totpMfaService.disableMfa(uid);
        assertFalse(totpMfaService.isMfaEnabled(uid));
    }

    @Test
    void rememberedLoginStoreProtectsSecretsOnDiskWithoutPlaintext(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("remembered.dat");
        RememberedLoginStore store = new RememberedLoginStore(file);
        store.save("admin.fintech", "SuperSecreta#2026");

        byte[] diskBytes = Files.readAllBytes(file);
        String rawText = new String(diskBytes, StandardCharsets.UTF_8);
        assertFalse(rawText.contains("SuperSecreta#2026"), "La contraseña nunca debe quedar en texto claro en disco");

        var loaded = store.load();
        assertTrue(loaded.isPresent());
        assertEquals("admin.fintech", loaded.get().username());
        assertEquals("SuperSecreta#2026", loaded.get().password());
    }

    @Test
    void otaEd25519SignatureVerificationRejectsTamperedManifest(@TempDir Path updatesDir) {
        KeyPair kp = OtaSignatureVerifier.generateKeyPair();
        String pubB64 = OtaSignatureVerifier.encodePublicKeyBase64(kp.getPublic());
        String payload = OtaSignatureVerifier.canonicalPayload("1.3.0", "abcd1234", 1_600_000L, "https://example.com/kredia.jar");
        String sig = OtaSignatureVerifier.signBase64(payload, kp.getPrivate());

        DesktopOtaService ota = new DesktopOtaService(updatesDir);
        ota.configureSignaturePolicy(pubB64, true);

        var validInfo = new DesktopUpdateChecker.UpdateInfo(
                "1.2.11", "1.3.0", "1.2.0", "1.2.0",
                "https://example.com/kredia.jar", "abcd1234", 1_600_000L,
                "", "Notas", true, false, sig
        );
        assertTrue(ota.verifyManifestSignature(validInfo));

        // Alterar 1 caracter del hash rompe la verificación Ed25519
        var tamperedInfo = new DesktopUpdateChecker.UpdateInfo(
                "1.2.11", "1.3.0", "1.2.0", "1.2.0",
                "https://example.com/kredia.jar", "abcd1235", 1_600_000L,
                "", "Notas", true, false, sig
        );
        assertFalse(ota.verifyManifestSignature(tamperedInfo));
        assertFalse(ota.stageOtaUpdate(tamperedInfo).success());

        // Sin firma en modo estricto debe rechazarse
        var unsignedInfo = new DesktopUpdateChecker.UpdateInfo(
                "1.2.11", "1.3.0", "1.2.0", "1.2.0",
                "https://example.com/kredia.jar", "abcd1234", 1_600_000L,
                "", "Notas", true, false, ""
        );
        assertFalse(ota.verifyManifestSignature(unsignedInfo));
    }

    @Test
    void lanSyncHmacSignatureIsDeterministicAndRejectsWrongInputs() {
        long ts = Instant.now().getEpochSecond();
        String sig1 = LanSyncServerService.computeHmacSignature("998877", "POST", "/api/sync/push", ts);
        String sig2 = LanSyncServerService.computeHmacSignature("998877", "POST", "/api/sync/push", ts);
        String wrongPin = LanSyncServerService.computeHmacSignature("000000", "POST", "/api/sync/push", ts);
        String wrongTs = LanSyncServerService.computeHmacSignature("998877", "POST", "/api/sync/push", ts - 600);

        assertEquals(64, sig1.length());
        assertEquals(sig1, sig2);
        assertNotEquals(sig1, wrongPin);
        assertNotEquals(sig1, wrongTs);
    }

    @Test
    void doubleEntryLedgerHashChainVerifiesAndDetectsTampering(@TempDir Path exportDir) throws Exception {
        String office = "off-ledger-" + UUID.randomUUID().toString().substring(0, 6);

        var e1 = ledgerService.appendIdempotent(new ImmutableLedgerService.AppendEventCommand(
                office, "open-1", "OFFICE_OPENING_BALANCE", "OFFICE", office, "rt-1", null, "usr-1",
                new BigDecimal("1000000"), new BigDecimal("1000000"), BigDecimal.ZERO, BigDecimal.ZERO, "{}", Instant.now().toString()));
        var e2 = ledgerService.appendIdempotent(new ImmutableLedgerService.AppendEventCommand(
                office, "loan-1", "LOAN_DISBURSED", "LOAN", "ln-1", "rt-1", "c-1", "usr-1",
                new BigDecimal("200000"), new BigDecimal("-190000"), BigDecimal.ZERO, new BigDecimal("240000"), "{}", Instant.now().toString()));
        var e3 = ledgerService.appendIdempotent(new ImmutableLedgerService.AppendEventCommand(
                office, "pay-1", "PAYMENT_RECEIVED", "PAYMENT", "p-1", "rt-1", "c-1", "usr-1",
                new BigDecimal("20000"), new BigDecimal("20000"), BigDecimal.ZERO, new BigDecimal("-20000"), "{}", Instant.now().toString()));
        ledgerService.appendIdempotent(new ImmutableLedgerService.AppendEventCommand(
                office, "exp-1", "EXPENSE_RECORDED", "CASH", "cm-1", "rt-1", null, "usr-1",
                new BigDecimal("15000"), new BigDecimal("-15000"), BigDecimal.ZERO, BigDecimal.ZERO, "{}", Instant.now().toString()));

        assertEquals("GENESIS", e1.getPrevHash());
        assertEquals(64, e1.getEntryHash().length());
        assertEquals(e1.getEntryHash(), e2.getPrevHash());
        assertEquals(e2.getEntryHash(), e3.getPrevHash());

        var report = ledgerService.verifyIntegrity(office);
        assertTrue(report.verified(), report.summary());
        assertTrue(report.hashChainIntact());
        assertTrue(report.doubleEntryBalanced());
        assertEquals(0, report.totalDebits().compareTo(report.totalCredits()));
        assertTrue(report.totalDebits().compareTo(BigDecimal.ZERO) > 0);

        // Exportación PUC CSV
        Path pucCsv = exportDir.resolve("libro_puc.csv");
        excelReportExporter.exportPucJournalCsv(pucCsv, doubleEntryService, office);
        String csvText = Files.readString(pucCsv, StandardCharsets.UTF_8);
        assertTrue(csvText.contains("110505"));
        assertTrue(csvText.contains("130505"));
        assertTrue(csvText.contains("CUADRADO"));

        // Simular manipulación externa en SQLite (deshabilitando temporalmente trigger solo en el test)
        jdbcTemplate.execute("DROP TRIGGER IF EXISTS trg_financial_event_no_update");
        jdbcTemplate.update("UPDATE financial_event SET amount = '999999.00' WHERE id = ?", e2.getId());
        jdbcTemplate.execute("CREATE TRIGGER trg_financial_event_no_update BEFORE UPDATE ON financial_event BEGIN SELECT RAISE(ABORT, 'IMMUTABLE_LEDGER_VIOLATION'); END;");

        var tampered = ledgerService.verifyIntegrity(office);
        assertFalse(tampered.verified());
        assertFalse(tampered.hashChainIntact());
        assertEquals(e2.getSequenceNo(), tampered.brokenSequenceNo());
    }

    @Test
    void frenchAmortizationEffectiveAnnualRateUsuryAndNoOpDelinquency() {
        // 1. Amortización Francesa sobre saldos: suma de capital amortizado == capital exacto
        var french = LoanCalculator.quoteFrench(Money.of(1_000_000), new BigDecimal("0.02"), 12, BigDecimal.ZERO);
        assertEquals(12, french.schedule().size());
        BigDecimal principalSum = french.schedule().stream()
                .map(r -> r.principalPortion().amount())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, principalSum.compareTo(new BigDecimal("1000000.00")));
        assertEquals(0, french.schedule().get(11).remainingPrincipal().amount().compareTo(BigDecimal.ZERO));

        // 2. EA% y cumplimiento de usura SFC (2% mensual -> ~26.82% EA)
        BigDecimal eaMonthly = LoanCalculator.calculateEffectiveAnnualRatePercent(
                Money.of(1_000_000), french.regularInstallment(), 12, "MONTHLY");
        assertTrue(eaMonthly.compareTo(new BigDecimal("25.00")) > 0 && eaMonthly.compareTo(new BigDecimal("28.50")) < 0,
                "EA esperada ~26.82%, fue: " + eaMonthly);

        var okUsury = LoanCalculator.evaluateUsuryCompliance(eaMonthly, new BigDecimal("30.00"));
        assertFalse(okUsury.exceedsCap());

        var highUsury = LoanCalculator.evaluateUsuryCompliance(eaMonthly, new BigDecimal("20.00"));
        assertTrue(highUsury.exceedsCap());

        // 3. Mora desactivada por defecto (Constitución: no inventar fórmulas)
        var defaultDelinq = DelinquencyStrategy.none();
        assertEquals(DelinquencyStrategy.Mode.NONE, defaultDelinq.mode());
        assertEquals(Money.ZERO, defaultDelinq.calculateSurcharge(
                new DelinquencyStrategy.DelinquencyInput(Money.of(100_000), 60, 0, new BigDecimal("0.01"), Money.of(50_000))));

        // Solo cobra si se activa estrategia explícita
        var explicitDelinq = DelinquencyStrategy.fromMode(DelinquencyStrategy.Mode.DAILY_PERCENT_OF_OVERDUE);
        Money surcharge = explicitDelinq.calculateSurcharge(
                new DelinquencyStrategy.DelinquencyInput(Money.of(100_000), 10, 2, new BigDecimal("0.001"), Money.of(50_000)));
        assertEquals(0, surcharge.amount().compareTo(new BigDecimal("800.00")));
    }

    @Test
    void habeasDataConsentArcoExportAndAnonymizationRules() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String cidActive = "cust-act-" + suffix;
        String cidPaid = "cust-paid-" + suffix;
        customerRepository.save(new CustomerEntity(cidActive, "Juan Activo", "102030" + suffix, "3001112233", null, "Calle 1", "Centro", "Bogota", "Comerciante", null, null, "ACTIVE", null, null, Instant.now().toString()));
        customerRepository.save(new CustomerEntity(cidPaid, "Maria Saldada", "104050" + suffix, "3004445566", null, "Calle 2", "Norte", "Bogota", "Estilista", null, null, "ACTIVE", null, null, Instant.now().toString()));

        loanRepository.save(new LoanEntity("ln-act-" + suffix, cidActive, null, null, null, "NEW",
                new BigDecimal("200000"), new BigDecimal("0.20"), new BigDecimal("40000"), new BigDecimal("240000"),
                10, "DAILY", "2026-11-01", "2026-11-15", "ACTIVE", Instant.now().toString()));
        installmentRepository.save(new InstallmentEntity("inst-act-" + suffix, "ln-act-" + suffix, 1, "2026-11-02",
                new BigDecimal("24000"), BigDecimal.ZERO, "PENDIENTE"));

        loanRepository.save(new LoanEntity("ln-paid-" + suffix, cidPaid, null, null, null, "NEW",
                new BigDecimal("100000"), new BigDecimal("0.20"), new BigDecimal("20000"), new BigDecimal("120000"),
                1, "DAILY", "2026-10-01", "2026-10-02", "PAID", Instant.now().toString()));

        // Registrar consentimiento y exportar ARCO
        var consented = habeasDataArcoService.recordConsent(cidPaid, "LEY-1581-v1.0", "Firma física #44");
        assertNotNull(consented.getHabeasDataAcceptedAt());
        String dossier = habeasDataArcoService.exportCustomerArcoDossierJson(cidPaid);
        assertTrue(dossier.contains("Maria Saldada"));
        assertTrue(dossier.contains("LEY-1581-v1.0"));

        // Bloqueo en cliente con deuda activa
        var blocked = habeasDataArcoService.anonymizeCustomer(cidActive, "Solicitud cliente");
        assertFalse(blocked.ok());

        // Anonimización exitosa en cliente sin deuda activa
        var anon = habeasDataArcoService.anonymizeCustomer(cidPaid, "Derecho de supresión");
        assertTrue(anon.ok());
        var reloaded = customerRepository.findById(cidPaid).orElseThrow();
        assertTrue(reloaded.isAnonymized());
        assertFalse(reloaded.getFullName().contains("Maria"));
        assertTrue(reloaded.getDocumentNumber().startsWith("ANON-"));
    }

    @Test
    void biAnalyticsParVintagesCashflowScoringAndFraudDetection() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String routeId = "rt-bi-" + suffix;
        String colId = "usr-bi-" + suffix;
        userRepository.save(new AppUserEntity(colId, "col_" + suffix, PasswordHasher.hash("Clave2026!"), "Cobrador BI", 1, Instant.now().toString()));
        routeRepository.save(new RouteEntity(routeId, "Ruta BI", colId, 1, Instant.now().toString()));

        String goodCust = "c-good-" + suffix;
        String badCust = "c-bad-" + suffix;
        customerRepository.save(new CustomerEntity(goodCust, "Cliente Puntual", "881" + suffix, "3001", null, null, null, null, null, null, null, "ACTIVE", routeId, colId, Instant.now().toString()));
        customerRepository.save(new CustomerEntity(badCust, "Cliente Moroso", "882" + suffix, "3002", null, null, null, null, null, null, null, "ACTIVE", routeId, colId, Instant.now().toString()));

        LocalDate today = LocalDate.of(2026, 11, 30);

        // Crédito bueno (al día + cuota futura en 5 días)
        loanRepository.save(new LoanEntity("ln-good-" + suffix, goodCust, routeId, colId, null, "NEW",
                new BigDecimal("300000"), new BigDecimal("0.20"), new BigDecimal("60000"), new BigDecimal("360000"),
                2, "WEEKLY", "2026-11-01", "2026-12-10", "ACTIVE", "2026-11-01T10:00:00"));
        installmentRepository.save(new InstallmentEntity("ig1-" + suffix, "ln-good-" + suffix, 1, "2026-11-15", new BigDecimal("180000"), new BigDecimal("180000"), "PAGADA"));
        installmentRepository.save(new InstallmentEntity("ig2-" + suffix, "ln-good-" + suffix, 2, "2026-12-05", new BigDecimal("180000"), BigDecimal.ZERO, "PENDIENTE"));

        // Crédito moroso (40 días vencido -> entra en PAR 1, PAR 7 y PAR 30, NO en PAR 90)
        loanRepository.save(new LoanEntity("ln-bad-" + suffix, badCust, routeId, colId, null, "NEW",
                new BigDecimal("200000"), new BigDecimal("0.20"), new BigDecimal("40000"), new BigDecimal("240000"),
                1, "MONTHLY", "2026-09-20", "2026-10-21", "ACTIVE", "2026-09-20T10:00:00"));
        installmentRepository.save(new InstallmentEntity("ib1-" + suffix, "ln-bad-" + suffix, 1, "2026-10-21", new BigDecimal("240000"), BigDecimal.ZERO, "VENCIDA"));

        var par = analyticsService.computeParMetrics(today, routeId);
        assertEquals(0, par.totalActivePortfolio().compareTo(new BigDecimal("420000.00")));
        assertEquals(0, par.par30Amount().compareTo(new BigDecimal("240000.00")));
        assertEquals(0, par.par90Amount().compareTo(BigDecimal.ZERO));

        var cf = analyticsService.computeCashflowProjection(today, routeId);
        assertEquals(0, cf.expectedNext7Days().compareTo(new BigDecimal("180000.00")));

        var vintages = analyticsService.computeMonthlyVintages(today, routeId);
        assertTrue(vintages.size() >= 2);

        var goodScore = analyticsService.computeCustomerScore(goodCust, today);
        var badScore = analyticsService.computeCustomerScore(badCust, today);
        assertTrue(goodScore.score() > badScore.score(), "Cliente puntual debe tener mayor puntaje que moroso");

        // Antifraude: pago a las 23:30 + 3 anulaciones el mismo día
        paymentRepository.save(new PaymentEntity("p-night-" + suffix, "idem-night-" + suffix, "ln-good-" + suffix,
                goodCust, colId, null, new BigDecimal("50000"), "EFECTIVO", "COMPLETED", "2026-11-30T23:30:00", null));
        for (int i = 0; i < 3; i++) {
            auditLogRepository.save(new AuditLogEntity(UUID.randomUUID().toString(), colId, "PAYMENT", "p-" + i,
                    "REVERSAR_PAGO", null, "Anulado", "Test", "2026-11-30T14:0" + i + ":00"));
        }

        List<FraudDetectionService.FraudAlert> alerts = fraudDetectionService.detectAnomalies(today);
        assertTrue(alerts.stream().anyMatch(a -> "OFF_HOURS_PAYMENT".equals(a.ruleCode())));
        assertTrue(alerts.stream().anyMatch(a -> "REPEATED_REVERSALS".equals(a.ruleCode())));
    }

    @Test
    void telemetryScrubsAllPiiBeforePersistence() {
        var ev = telemetryService.record(
                "off-tel",
                "SYNC",
                "SYNC_LATENCY",
                "INFO",
                145,
                Map.of(
                        "password", "Secret123!",
                        "document_number", "1020456789",
                        "phone", "3005390069",
                        "note", "Error sincronizando titular 1020456789",
                        "records", 42
                )
        );
        assertFalse(ev.metadataJson().contains("Secret123!"));
        assertFalse(ev.metadataJson().contains("1020456789"));
        assertFalse(ev.metadataJson().contains("3005390069"));
        assertTrue(ev.metadataJson().contains("[REDACTED]"));
        assertTrue(ev.metadataJson().contains("42"));

        var health = telemetryService.getHealthSnapshot();
        assertTrue(health.totalEvents() >= 1);
    }
}
