package com.cartera.fintech;

import com.cartera.analytics.application.FraudDetectionService;
import com.cartera.analytics.application.SecurityKriService;
import com.cartera.infrastructure.backup.BackupEncryptionUtil;
import com.cartera.infrastructure.backup.DatabaseBackupService;
import com.cartera.infrastructure.backup.OfficeRecoveryService;
import com.cartera.infrastructure.persistence.entity.AppUserEntity;
import com.cartera.infrastructure.persistence.entity.AuditLogEntity;
import com.cartera.infrastructure.persistence.entity.SystemSettingEntity;
import com.cartera.infrastructure.persistence.repository.AppUserRepository;
import com.cartera.infrastructure.persistence.repository.AuditLogRepository;
import com.cartera.infrastructure.persistence.repository.SystemSettingRepository;
import com.cartera.infrastructure.security.AuthService;
import com.cartera.infrastructure.security.ForensicEvidenceService;
import com.cartera.infrastructure.security.InactivityPolicy;
import com.cartera.infrastructure.security.IncidentContainmentService;
import com.cartera.infrastructure.security.LoginLockoutService;
import com.cartera.infrastructure.security.PasswordHasher;
import com.cartera.infrastructure.security.TotpMfaService;
import com.cartera.infrastructure.security.UserSession;
import com.cartera.infrastructure.security.UserSessionContext;
import com.cartera.ledger.application.ImmutableLedgerService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class CyberResilienceTest {

    private static Path testDbDir;

    @DynamicPropertySource
    static void registerSqliteFile(DynamicPropertyRegistry registry) throws IOException {
        testDbDir = Files.createTempDirectory("kredia-cyber-resilience-test-");
        Path dbFile = testDbDir.resolve("cartera.db");
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + dbFile.toAbsolutePath());
        registry.add("cartera.demo-data.enabled", () -> "false");
        registry.add("cartera.sync.port", () -> "0");
    }

    @Autowired DatabaseBackupService backupService;
    @Autowired OfficeRecoveryService recoveryService;
    @Autowired ForensicEvidenceService forensicEvidenceService;
    @Autowired IncidentContainmentService containmentService;
    @Autowired SecurityKriService securityKriService;
    @Autowired AuthService authService;
    @Autowired LoginLockoutService lockoutService;
    @Autowired TotpMfaService totpMfaService;
    @Autowired AppUserRepository userRepository;
    @Autowired AuditLogRepository auditLogRepository;
    @Autowired SystemSettingRepository settingRepository;
    @Autowired ImmutableLedgerService ledgerService;
    @Autowired FraudDetectionService fraudDetectionService;

    private String adminId;

    @BeforeEach
    void setUpAdminSession() {
        lockoutService.resetAll();
        adminId = "admin-cr-" + UUID.randomUUID().toString().substring(0, 8);
        String adminUser = "admin_" + adminId.substring(adminId.length() - 6);
        userRepository.save(new AppUserEntity(
                adminId, adminUser, PasswordHasher.hash("AdminClave2026!"), "Administrador Resiliencia", 1, Instant.now().toString()
        ));
        authService.assignRole(adminId, "ADMIN");
        UserSessionContext.setSession(new UserSession(adminId, adminUser, "Administrador Resiliencia", "ADMIN"));
    }

    @AfterEach
    void clearSession() {
        UserSessionContext.clear();
    }

    @Test
    void encryptedBackupRoundTripDetectsWrongPassphraseAndSingleByteTampering(@TempDir Path workDir) throws Exception {
        Path encrypted = workDir.resolve("oficina-test" + BackupEncryptionUtil.ENCRYPTED_EXTENSION);
        char[] passphrase = "ClaveSegura321!".toCharArray();

        Path saved = recoveryService.exportEncryptedOffice(encrypted, passphrase);
        assertTrue(Files.isRegularFile(saved));
        assertTrue(BackupEncryptionUtil.isEncryptedBackup(saved));

        // Contraseña corta rechazada
        assertThrows(IllegalArgumentException.class, () ->
                recoveryService.exportEncryptedOffice(workDir.resolve("short.kredia-backup"), "1234567".toCharArray()));

        // Contraseña incorrecta rechazada de forma determinista
        assertThrows(IllegalArgumentException.class, () ->
                recoveryService.runRecoveryDrill(saved, "ClaveIncorrecta!".toCharArray()));

        // Alteración de 1 byte en el archivo cifrado rechazada de forma determinista
        Path tampered = workDir.resolve("oficina-tampered" + BackupEncryptionUtil.ENCRYPTED_EXTENSION);
        byte[] raw = Files.readAllBytes(saved);
        raw[raw.length - 10] ^= 0x01;
        Files.write(tampered, raw);
        assertThrows(IllegalArgumentException.class, () ->
                recoveryService.runRecoveryDrill(tampered, passphrase));

        // Simulacro no destructivo exitoso sobre respaldo cifrado íntegro
        var drill = recoveryService.runRecoveryDrill(saved, passphrase);
        assertTrue(drill.passed());
        assertTrue(drill.encrypted());
        assertNotNull(drill.validation());
        assertTrue(drill.sha256().length() == 64);

        // Recuperación en carpeta aislada con modo read-only activado
        Path recoverParent = workDir.resolve("recovered");
        Files.createDirectories(recoverParent);
        Path recoveredOffice = recoveryService.recover(saved, recoverParent, "Prueba recuperación cifrada", passphrase);
        assertTrue(Files.isRegularFile(recoveredOffice.resolve("cartera.db")));
    }

    @Test
    void secondaryBackup321ReplicatesAndSurvivesDisconnectedDestination(@TempDir Path externalRoot) throws Exception {
        // Rechaza configurar la carpeta de la BD activa como destino secundario
        assertThrows(IllegalArgumentException.class, () ->
                backupService.configureSecondaryBackupDirectory(backupService.getDatabasePath().getParent()));

        Path usbDir = externalRoot.resolve("usb-321");
        Files.createDirectories(usbDir);
        backupService.configureSecondaryBackupDirectory(usbDir);

        Path primary = backupService.createBackup("Prueba 3-2-1 conectada");
        assertTrue(Files.isRegularFile(primary));
        assertTrue(Files.isRegularFile(usbDir.resolve(primary.getFileName())));

        var stConnected = backupService.getContinuityStatus();
        assertTrue(stConnected.secondaryDirConfigured());
        assertTrue(stConnected.secondaryDirAvailable());
        assertEquals("", stConnected.lastSecondaryError());
        assertNotNull(stConnected.daysSinceExternalBackup());

        // Simular USB desconectada: el respaldo primario NO debe fallar, pero sí registrar advertencia
        Path missingUsb = externalRoot.resolve("usb-desconectada");
        backupService.configureSecondaryBackupDirectory(missingUsb);
        Path primaryWhileOffline = backupService.createBackup("Prueba con USB desconectada");
        assertTrue(Files.isRegularFile(primaryWhileOffline));

        var stOffline = backupService.getContinuityStatus();
        assertTrue(stOffline.secondaryDirConfigured());
        assertFalse(stOffline.secondaryDirAvailable());
        assertFalse(stOffline.lastSecondaryError().isBlank());
    }

    @Test
    void forensicEvidenceBundleVerifiesIntegrityAndDetectsSingleByteModification(@TempDir Path workDir) throws Exception {
        // Registrar evento de auditoría y evento financiero encadenado
        auditLogRepository.save(new AuditLogEntity(
                UUID.randomUUID().toString(), adminId, "PAYMENT", "pay-forensic-1",
                "REGISTRAR_PAGO", null, "Pago de prueba", "Prueba forense", LocalDateTime.now().toString()
        ));
        ledgerService.appendIdempotent(new ImmutableLedgerService.AppendEventCommand(
                "OFF-CR", "idem-cr-" + UUID.randomUUID(), "PAYMENT_RECORDED", "PAYMENT", "pay-forensic-1",
                "route-1", "cust-1", adminId, new BigDecimal("50000.00"), new BigDecimal("50000.00"),
                BigDecimal.ZERO, new BigDecimal("-50000.00"), "{}", Instant.now().toString()
        ));

        Path bundle = workDir.resolve("evidencia-forense.zip");
        var exported = forensicEvidenceService.exportEvidenceBundle(
                bundle, LocalDate.now().minusDays(7), LocalDate.now(), "Auditoría preventiva trimestral"
        );
        assertTrue(Files.isRegularFile(exported.targetFile()));
        assertTrue(exported.auditEventsCount() >= 1);
        assertTrue(exported.ledgerVerified());
        assertEquals(64, exported.bundleRootHash().length());

        // Verificación independiente pasa al 100%
        var okVerification = ForensicEvidenceService.verifyEvidenceBundle(bundle);
        assertTrue(okVerification.valid(), okVerification.summary());
        assertEquals(5, okVerification.filesVerified());

        // Alterar 1 archivo interno del ZIP y verificar que se detecta
        Path altered = workDir.resolve("evidencia-alterada.zip");
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(bundle));
             ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(altered))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                byte[] content = zis.readAllBytes();
                if ("audit-log.csv".equals(entry.getName())) {
                    content = (new String(content, StandardCharsets.UTF_8) + "\nlinea-inyectada").getBytes(StandardCharsets.UTF_8);
                }
                zos.putNextEntry(new ZipEntry(entry.getName()));
                zos.write(content);
                zos.closeEntry();
            }
        }
        var badVerification = ForensicEvidenceService.verifyEvidenceBundle(altered);
        assertFalse(badVerification.valid());
        assertFalse(badVerification.discrepancies().isEmpty());

        // Cobrador no puede exportar evidencia forense
        UserSessionContext.setSession(new UserSession("col-1", "cobrador_test", "Cobrador", "COBRADOR"));
        assertThrows(SecurityException.class, () ->
                forensicEvidenceService.exportEvidenceBundle(workDir.resolve("denied.zip"), LocalDate.now(), LocalDate.now(), "Sin permiso"));
    }

    @Test
    void quickIncidentContainmentDisablesCollectorRotatesPasswordAndProtectsLastAdmin() {
        String colId = "col-cr-" + UUID.randomUUID().toString().substring(0, 8);
        String colUser = "cob_" + colId.substring(colId.length() - 6);
        userRepository.save(new AppUserEntity(
                colId, colUser, PasswordHasher.hash("ClaveVieja123"), "Cobrador Ruta 1", 1, Instant.now().toString()
        ));
        authService.assignRole(colId, "COBRADOR");

        // Bloquea autobloqueo del administrador actual
        assertThrows(IllegalArgumentException.class, () ->
                containmentService.containUserIncident(adminId, "Intento autobloqueo", true, null, true));

        // Requiere motivo obligatorio
        assertThrows(IllegalArgumentException.class, () ->
                containmentService.containUserIncident(colId, "   ", true, null, true));

        // Contención completa de cobrador
        var report = containmentService.containUserIncident(
                colId, "Robo de teléfono en ruta Sur", true, "NuevaClaveSegura99!", true
        );
        assertTrue(report.localUserDisabled());
        assertTrue(report.passwordRotated());
        assertFalse(report.auditId().isBlank());

        AppUserEntity updated = userRepository.findById(colId).orElseThrow();
        assertEquals(0, updated.getActive());
        assertTrue(PasswordHasher.verify("NuevaClaveSegura99!", updated.getPasswordHash()));

        // Política de inactividad
        Instant t0 = Instant.parse("2026-12-04T10:00:00Z");
        assertFalse(InactivityPolicy.isTimedOut(t0, t0.plusSeconds(14 * 60), 15));
        assertTrue(InactivityPolicy.isTimedOut(t0, t0.plusSeconds(15 * 60), 15));
        assertFalse(InactivityPolicy.isTimedOut(t0, t0.plusSeconds(3600), 0));
        assertThrows(IllegalArgumentException.class, () -> InactivityPolicy.validateMinutes(-1));
        assertThrows(IllegalArgumentException.class, () -> InactivityPolicy.validateMinutes(500));
    }

    @Test
    void securityKriEvaluatesRiskLevelsAccuratelyAndNeverExposesPii(@TempDir Path usbDir) throws Exception {
        // Sin destino secundario configurado -> al menos ALTO
        backupService.configureSecondaryBackupDirectory(null);
        backupService.createBackup("Copia base KRI");
        var reportNoExt = securityKriService.evaluate(LocalDate.now());
        assertTrue(reportNoExt.riskLevel() == SecurityKriService.RiskLevel.ALTO
                || reportNoExt.riskLevel() == SecurityKriService.RiskLevel.CRITICO);

        // Configurar 3-2-1, ejecutar simulacro, activar 2FA en todos los admins activos y configurar inactividad
        backupService.configureSecondaryBackupDirectory(usbDir);
        Path snap = backupService.createBackup("Copia 3-2-1 KRI");
        recoveryService.runRecoveryDrill(snap, null);

        for (AppUserEntity u : userRepository.findAll()) {
            if (u.getActive() != null && u.getActive() == 1 && "ADMIN".equalsIgnoreCase(authService.resolveRole(u))) {
                if (!totpMfaService.isMfaEnabled(u.getId())) {
                    var enroll = totpMfaService.beginEnrollment(u.getId(), u.getUsername(), "Kredia");
                    Instant now = Instant.now();
                    String code = TotpMfaService.generateCurrentCode(enroll.base32Secret(), now);
                    assertTrue(totpMfaService.confirmEnrollment(u.getId(), code, now));
                }
            }
        }
        settingRepository.save(new SystemSettingEntity(
                InactivityPolicy.KEY_INACTIVITY_TIMEOUT_MINUTES, "15", LocalDateTime.now().toString()
        ));

        var healthy = securityKriService.evaluate(LocalDate.now());
        assertEquals(SecurityKriService.RiskLevel.BAJO, healthy.riskLevel(),
                "Recomendaciones pendientes: " + healthy.recommendations());
        assertEquals(100, healthy.admin2faCoveragePercent());

        // Simular 1 bloqueo por fuerza bruta -> sube a MEDIO
        for (int i = 0; i < 5; i++) {
            lockoutService.recordFailure("atacante_externo");
        }
        var medium = securityKriService.evaluate(LocalDate.now());
        assertEquals(SecurityKriService.RiskLevel.MEDIO, medium.riskLevel());
        assertEquals(1, medium.activeLockoutsCount());

        // Simular 0 respaldos locales via instancia KRI aislada -> CRITICO
        SecurityKriService criticalEvaluator = new SecurityKriService(
                null, ledgerService, userRepository, authService, totpMfaService, lockoutService, fraudDetectionService, settingRepository
        );
        assertEquals(SecurityKriService.RiskLevel.CRITICO, criticalEvaluator.evaluate(LocalDate.now()).riskLevel());

        // Garantizar que las recomendaciones no filtran contraseñas ni nombres de usuario sensibles
        String joined = String.join(" ", medium.recommendations());
        assertFalse(joined.contains("AdminClave2026"));
        assertFalse(joined.contains("atacante_externo"));
    }
}
