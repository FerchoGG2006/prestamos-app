package com.cartera.sync.application;

import com.cartera.CarteraInfrastructureApplication;
import com.cartera.infrastructure.backup.DatabaseBackupService;
import com.cartera.infrastructure.licensing.OfficeLicensingService;
import com.cartera.infrastructure.licensing.SupabaseRegistryClient;
import com.cartera.infrastructure.persistence.repository.*;
import com.cartera.infrastructure.security.AuthService;
import com.cartera.infrastructure.security.PasswordHasher;
import com.cartera.ledger.application.ImmutableLedgerService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = CarteraInfrastructureApplication.class)
class DesktopCloudSyncServiceTest {

    private static Path tempDb;

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) throws Exception {
        tempDb = Files.createTempFile("kredia-sync-test-", ".db");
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

    @Test
    void passwordHasherVerifiesBothPbkdf2AndMobileSha256Hashes() throws Exception {
        String raw = "FBV2026*";

        // 1. PBKDF2-HMAC-SHA256 (Desktop)
        String pbkdf2Hash = PasswordHasher.hash(raw);
        assertTrue(PasswordHasher.verify(raw, pbkdf2Hash));
        assertFalse(PasswordHasher.verify("wrong", pbkdf2Hash));

        // 2. sha256$salt$hash (Mobile/Web)
        String salt = "abcdef0123456789";
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest((salt + ":" + raw).getBytes(StandardCharsets.UTF_8));
        String mobileHash = "sha256$" + salt + "$" + HexFormat.of().formatHex(digest);

        assertTrue(PasswordHasher.verify(raw, mobileHash));
        assertFalse(PasswordHasher.verify("wrong", mobileHash));

        // 3. Exact FBV production hash verification
        String fbvHash = "sha256$def8b2fd33bb0444$acc2b8b827100c071a25cab939d609a4e0e5faa007b02cee34d4d878f418ba8c";
        assertTrue(PasswordHasher.verify("FBV2026*", fbvHash));
        assertFalse(PasswordHasher.verify("otra-clave", fbvHash));
    }

    @Test
    void authenticateAndSyncSucceedsEvenIfPostAuthHydrationFailsTransiently() {
        ObjectMapper mapper = new ObjectMapper();
        SupabaseRegistryClient stubClient = new SupabaseRegistryClient() {
            @Override
            public CloudAuthResponse authenticateUser(String supabaseUrl, String apiKey, String username, String rawPassword) {
                ObjectNode userNode = mapper.createObjectNode();
                userNode.put("id", "usr-adm-1");
                userNode.put("username", "admin-fbv");
                userNode.put("name", "Administrador FBV");
                userNode.put("role", "ADMIN");
                RemoteOffice office = new RemoteOffice(
                        "off-fbv-001", "Inversiones FBV", "KRD-FBV1-2026",
                        "ACTIVE", "LIFETIME", null, "Fernando Baquero", "3005390069", "Valledupar"
                );
                return new CloudAuthResponse(true, "", "tok-fbv-123", office, userNode);
            }

            @Override
            public List<com.fasterxml.jackson.databind.JsonNode> fetchOfficeRows(String supabaseUrl, String apiKey, String table, String officeId) {
                throw new IllegalStateException("Transient network timeout while downloading " + table);
            }
        };

        DesktopCloudSyncService service = new DesktopCloudSyncService(
                authService, licensingService, stubClient, backupService, ledgerService,
                txManager, jdbcTemplate, userRepository, routeRepository, customerRepository,
                loanRepository, installmentRepository, paymentRepository, allocationRepository,
                renewalRepository, cashMovementRepository, settingRepository, auditLogRepository
        );

        DesktopCloudSyncService.AuthResult result = service.authenticateAndSync("admin-FBV", "FBV2026*");
        assertTrue(result.ok(), "Valid cloud login must succeed even when post-auth hydration fails transiently");
        assertNotNull(result.session());
        assertEquals("admin-fbv", result.session().username());
        assertEquals("ADMIN", result.session().roleCode());
        assertTrue(result.session().isAdmin());
        assertEquals("off-fbv-001", licensingService.getLinkedOfficeId().orElse(""));
        assertTrue(authService.authenticate("admin-fbv", "FBV2026*").isPresent(),
                "Local PBKDF2 fallback must be persisted after authenticated login");
    }

    @Test
    void vendorCommercialOfficeRegistrationPersistsAuditLogWithSqliteForeignKeysEnabled() throws Exception {
        com.cartera.infrastructure.security.UserSessionContext.clear();
        SupabaseRegistryClient stubClient = new SupabaseRegistryClient() {
            @Override
            public boolean usernameExists(String supabaseUrl, String apiKey, String username) {
                return false;
            }

            @Override
            public void upsertOffice(String supabaseUrl, String apiKey, RemoteOffice office, String recoveryPin) {}

            @Override
            public void upsertAdminUser(
                    String supabaseUrl, String apiKey, String userId, String officeId,
                    String fullName, String username, String passwordHash, String phone
            ) {}

            @Override
            public void upsertRoute(
                    String supabaseUrl, String apiKey, String routeId, String officeId,
                    String routeName, String routeCode, String collectorId
            ) {}
        };
        OfficeLicensingService realDbLicensing = new OfficeLicensingService(
                settingRepository, auditLogRepository, stubClient, backupService,
                "https://example.supabase.co", "test-anon-key"
        );

        long beforeAudits = auditLogRepository.count();
        SupabaseRegistryClient.RemoteOffice created = realDbLicensing.registerCommercialOffice(
                "Inversiones La Plancha QA",
                "Keiner Romero",
                "Valledupar",
                "3127880287",
                "Jefe Plancha",
                "jefeplancha-qa",
                "Clave1234",
                "LIFETIME",
                null,
                ""
        );

        assertNotNull(created.id());
        assertEquals(beforeAudits + 1, auditLogRepository.count(),
                "Audit log must persist cleanly in SQLite with PRAGMA foreign_keys = ON");
    }

    @Test
    void mapsCloudAndDesktopStatusesAndCashCategoriesSafely() {
        assertEquals("ACTIVO", DesktopCloudSyncService.mapLoanStatusToDesktop("ACTIVE"));
        assertEquals("RENOVADO", DesktopCloudSyncService.mapLoanStatusToDesktop("RENEWED"));
        assertEquals("APLICADO", DesktopCloudSyncService.mapPaymentStatusToDesktop("COMPLETED"));
        assertEquals("EFECTIVO", DesktopCloudSyncService.mapMethodToDesktop("CASH"));
        assertEquals("ENTRADA", DesktopCloudSyncService.mapMovementTypeToDesktop("INCOME"));
        assertEquals("SALIDA", DesktopCloudSyncService.mapMovementTypeToDesktop("EXPENSE"));

        // CashLedger protection: COLLECTION maps to PAGO_CUOTA only if payment exists, else COBRO_HISTORICO
        assertEquals("PAGO_CUOTA", DesktopCloudSyncService.mapCashCategoryToDesktop("COLLECTION", "pay-1", Set.of("pay-1")));
        assertEquals("COBRO_HISTORICO", DesktopCloudSyncService.mapCashCategoryToDesktop("COLLECTION", "pay-missing", Set.of("pay-1")));
        assertEquals("EXPENSE", DesktopCloudSyncService.mapCashCategoryToCloud("GASTO_RUTA"));
        assertEquals("CAPITAL_INJECTION", DesktopCloudSyncService.mapCashCategoryToCloud("INYECCION_CAPITAL"));
        assertEquals("RECAUDO_OFICINA", DesktopCloudSyncService.mapCashCategoryToCloud("RETIRO_OFICINA"));
        assertEquals("EXPENSE", DesktopCloudSyncService.mapMovementTypeToCloud("SALIDA"));
        assertEquals("INCOME", DesktopCloudSyncService.mapMovementTypeToCloud("ENTRADA"));
        assertEquals("ADMIN", DesktopCloudSyncService.normalizeRole("ADMIN"));
        assertEquals("COBRADOR", DesktopCloudSyncService.normalizeRole("COBRADOR"));
    }

    @Test
    void prunesEmptyLocalGhostRouteWhenAbsentFromServerWithoutLosingData() {
        ObjectMapper mapper = new ObjectMapper();
        String now = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        userRepository.saveAndFlush(new com.cartera.infrastructure.persistence.entity.AppUserEntity(
                "usr-col-plancha", "plancha.r1", PasswordHasher.hash("Clave2026!"), "La plancha 1", 1, now
        ));
        routeRepository.saveAndFlush(new com.cartera.infrastructure.persistence.entity.RouteEntity(
                "rt-c995615d-01", "La plancha 1", "usr-col-plancha", 1, now
        ));
        routeRepository.saveAndFlush(new com.cartera.infrastructure.persistence.entity.RouteEntity(
                "rt-plancha-001", "Ruta 1", null, 1, now
        ));
        customerRepository.saveAndFlush(new com.cartera.infrastructure.persistence.entity.CustomerEntity(
                "cust-plancha-1", "Cliente Seguro Plancha", "1099001122", "3001112233", "3001112233",
                "Calle 1", "Centro", "Valledupar", "Comerciante", "Tienda", "", "ACTIVO",
                "rt-c995615d-01", "usr-col-plancha", now
        ));
        settingRepository.saveAndFlush(new com.cartera.infrastructure.persistence.entity.SystemSettingEntity(
                OfficeLicensingService.KEY_OFFICE_ID, "off-c995615df9", now
        ));
        licensingService.saveCloudSessionToken("tok-plancha-365d");

        java.util.concurrent.atomic.AtomicBoolean refreshCalled = new java.util.concurrent.atomic.AtomicBoolean(false);
        SupabaseRegistryClient stubClient = new SupabaseRegistryClient() {
            @Override
            public boolean refreshCloudSession(String supabaseUrl, String apiKey) {
                refreshCalled.set(true);
                return true;
            }

            @Override
            public java.util.Optional<RemoteOffice> findOfficeById(String supabaseUrl, String apiKey, String officeId) {
                return java.util.Optional.of(new RemoteOffice(
                        "off-c995615df9", "Inversiones La Plancha", "KRD-FXSG-TX4Z",
                        "ACTIVE", "LIFETIME", null, "Keiner", "3127880287", "Valledupar"
                ));
            }

            @Override
            public List<com.fasterxml.jackson.databind.JsonNode> fetchOfficeRows(String supabaseUrl, String apiKey, String table, String officeId) {
                if ("users".equals(table)) {
                    ObjectNode u = mapper.createObjectNode();
                    u.put("id", "usr-col-plancha");
                    u.put("username", "plancha.r1");
                    u.put("name", "La plancha 1");
                    u.put("role", "COBRADOR");
                    u.put("is_active", true);
                    return List.of(u);
                }
                if ("routes".equals(table)) {
                    ObjectNode r = mapper.createObjectNode();
                    r.put("id", "rt-c995615d-01");
                    r.put("name", "La plancha 1");
                    r.put("code", "R-01");
                    r.put("collector_id", "usr-col-plancha");
                    r.put("is_active", true);
                    return List.of(r);
                }
                if ("customers".equals(table)) {
                    ObjectNode c = mapper.createObjectNode();
                    c.put("id", "cust-plancha-1");
                    c.put("route_id", "rt-c995615d-01");
                    c.put("assigned_collector_id", "usr-col-plancha");
                    c.put("full_name", "Cliente Seguro Plancha");
                    c.put("document_number", "1099001122");
                    c.put("status", "ACTIVE");
                    return List.of(c);
                }
                return List.of();
            }

            @Override
            public java.util.OptionalLong fetchOfficeSyncVersion(String supabaseUrl, String apiKey) {
                return java.util.OptionalLong.of(10L);
            }

            @Override
            public void upsertRowsBatch(String supabaseUrl, String apiKey, String table, List<ObjectNode> rows, boolean ignoreDuplicates, String onConflict) {}
        };
        stubClient.setActiveSessionToken("tok-plancha-365d");

        DesktopCloudSyncService service = new DesktopCloudSyncService(
                authService, licensingService, stubClient, backupService, ledgerService,
                txManager, jdbcTemplate, userRepository, routeRepository, customerRepository,
                loanRepository, installmentRepository, paymentRepository, allocationRepository,
                renewalRepository, cashMovementRepository, settingRepository, auditLogRepository
        );

        try {
            service.syncSilentlyInBackground();

            assertTrue(refreshCalled.get(), "Silent sync must extend sliding 365-day session");
            assertTrue(routeRepository.findById("rt-plancha-001").isEmpty(), "Empty ghost route absent from server must be pruned locally");
            assertTrue(routeRepository.findById("rt-c995615d-01").isPresent(), "Active server route must be preserved");
            assertTrue(customerRepository.findById("cust-plancha-1").isPresent(), "Customer data must remain 100% intact");
        } finally {
            service.shutdownImmediateSync();
            settingRepository.findById(OfficeLicensingService.KEY_OFFICE_ID).ifPresent(settingRepository::delete);
            settingRepository.findById(OfficeLicensingService.KEY_CLOUD_SESSION_TOKEN).ifPresent(settingRepository::delete);
            settingRepository.flush();
            customerRepository.findById("cust-plancha-1").ifPresent(customerRepository::delete);
            customerRepository.flush();
            routeRepository.findById("rt-plancha-001").ifPresent(routeRepository::delete);
            routeRepository.findById("rt-c995615d-01").ifPresent(routeRepository::delete);
            routeRepository.flush();
            jdbcTemplate.update("DELETE FROM user_role WHERE user_id = ?", "usr-col-plancha");
            userRepository.findById("usr-col-plancha").ifPresent(userRepository::delete);
            userRepository.flush();
        }
    }

    @Test
    void cursorSkipsUnchangedSyncAndBidirectionallySyncsAllOfficePolicies() {
        ObjectMapper mapper = new ObjectMapper();
        String now = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        settingRepository.saveAndFlush(new com.cartera.infrastructure.persistence.entity.SystemSettingEntity(
                OfficeLicensingService.KEY_OFFICE_ID, "off-spec18-test", now
        ));
        licensingService.saveCloudSessionToken("tok-spec18");

        java.util.concurrent.atomic.AtomicLong remoteCursor = new java.util.concurrent.atomic.AtomicLong(5L);
        java.util.concurrent.atomic.AtomicInteger fullPullCalls = new java.util.concurrent.atomic.AtomicInteger(0);
        java.util.concurrent.atomic.AtomicReference<String> pushedCompanyName = new java.util.concurrent.atomic.AtomicReference<>(null);
        java.util.concurrent.atomic.AtomicReference<ObjectNode> pushedSettings = new java.util.concurrent.atomic.AtomicReference<>(null);

        ObjectNode remoteSettings = mapper.createObjectNode();
        remoteSettings.put("allowRouteNewLoans", true);
        remoteSettings.put("allowCollectorExpenses", true);
        remoteSettings.put("allowRouteReorder", false);
        remoteSettings.put("allowPartialPayments", true);
        remoteSettings.put("maxNewLoanLimit", 500000);
        remoteSettings.put("graceDays", 3);
        remoteSettings.put("receiptFooterMessage", "Gracias por preferirnos");
        remoteSettings.put("settingsUpdatedAt", "2026-11-28T20:00:00Z");

        java.util.concurrent.atomic.AtomicReference<ObjectNode> currentRemoteSettings = new java.util.concurrent.atomic.AtomicReference<>(remoteSettings);

        SupabaseRegistryClient stubClient = new SupabaseRegistryClient() {
            @Override
            public boolean refreshCloudSession(String supabaseUrl, String apiKey) {
                return true;
            }

            @Override
            public java.util.OptionalLong fetchOfficeSyncVersion(String supabaseUrl, String apiKey) {
                return java.util.OptionalLong.of(remoteCursor.get());
            }

            @Override
            public java.util.Optional<RemoteOffice> findOfficeById(String supabaseUrl, String apiKey, String officeId) {
                fullPullCalls.incrementAndGet();
                return java.util.Optional.of(new RemoteOffice(
                        "off-spec18-test",
                        pushedCompanyName.get() != null ? pushedCompanyName.get() : "Oficina Remota Spec18",
                        "KRD-SPEC-0018",
                        "ACTIVE", "LIFETIME", null, "Admin", "3005554433", "Bogotá"
                ));
            }

            @Override
            public java.util.Optional<com.fasterxml.jackson.databind.JsonNode> fetchOfficeSettings(String supabaseUrl, String apiKey, String officeId) {
                return java.util.Optional.of(currentRemoteSettings.get());
            }

            @Override
            public List<com.fasterxml.jackson.databind.JsonNode> fetchOfficeRows(String supabaseUrl, String apiKey, String table, String officeId) {
                return List.of();
            }

            @Override
            public void patchOfficeProfileAndSettings(
                    String supabaseUrl, String apiKey, String officeId,
                    String companyName, String supportPhone, String city, ObjectNode settings
            ) {
                pushedCompanyName.set(companyName);
                pushedSettings.set(settings);
                currentRemoteSettings.set(settings);
                remoteCursor.incrementAndGet();
            }

            @Override
            public void upsertRowsBatch(String supabaseUrl, String apiKey, String table, List<ObjectNode> rows, boolean ignoreDuplicates, String onConflict) {}
        };
        stubClient.setActiveSessionToken("tok-spec18");

        DesktopCloudSyncService service = new DesktopCloudSyncService(
                authService, licensingService, stubClient, backupService, ledgerService,
                txManager, jdbcTemplate, userRepository, routeRepository, customerRepository,
                loanRepository, installmentRepository, paymentRepository, allocationRepository,
                renewalRepository, cashMovementRepository, settingRepository, auditLogRepository
        );

        try {
            // 1. Primera sincronización descarga políticas remotas y fija cursor en 5
            service.checkRemoteCursorAndSyncIfChanged();
            assertEquals(1, fullPullCalls.get(), "Primer chequeo debe sincronizar estado inicial");
            assertEquals(5L, service.getLastKnownSyncVersion());
            assertEquals("3", settingRepository.findById("grace_days").map(s -> s.getSettingValue()).orElse(""));
            assertEquals("Gracias por preferirnos", settingRepository.findById("receipt_footer_message").map(s -> s.getSettingValue()).orElse(""));

            // 2. Segundo chequeo sin cambios locales ni remotos NO dispara pull completo (~40 bytes)
            boolean changedIdle = service.checkRemoteCursorAndSyncIfChanged();
            assertFalse(changedIdle, "Sin cambios no debe reportar novedades");
            assertEquals(1, fullPullCalls.get(), "Cursor sin cambios debe omitir la descarga completa de tablas");

            // 3. Cambio remoto desde Mobile Admin (sync_version 5 -> 6) dispara pull inmediato
            ObjectNode mobileUpdated = currentRemoteSettings.get().deepCopy();
            mobileUpdated.put("allowRouteNewLoans", false);
            mobileUpdated.put("allowRouteReorder", true);
            mobileUpdated.put("settingsUpdatedAt", "2026-11-28T21:00:00Z");
            currentRemoteSettings.set(mobileUpdated);
            remoteCursor.set(6L);

            boolean changedRemote = service.checkRemoteCursorAndSyncIfChanged();
            assertTrue(changedRemote, "Avance de sync_version debe descargar cambios remotos");
            assertEquals(2, fullPullCalls.get());
            assertEquals("false", settingRepository.findById("route_allow_new_loans").map(s -> s.getSettingValue()).orElse(""));
            assertEquals("true", settingRepository.findById("route_allow_reorder").map(s -> s.getSettingValue()).orElse(""));

            // 4. Edición en Desktop (políticas + nombre empresa) sube por patchOfficeProfileAndSettings sin pisarse
            String desktopTs = "2026-11-28T22:00:00Z";
            settingRepository.saveAndFlush(new com.cartera.infrastructure.persistence.entity.SystemSettingEntity("company_name", "Inversiones Spec18 Central", now));
            settingRepository.saveAndFlush(new com.cartera.infrastructure.persistence.entity.SystemSettingEntity("route_allow_expenses", "false", now));
            settingRepository.saveAndFlush(new com.cartera.infrastructure.persistence.entity.SystemSettingEntity("route_allow_partial_payments", "false", now));
            settingRepository.saveAndFlush(new com.cartera.infrastructure.persistence.entity.SystemSettingEntity("max_new_loan_amount", "300000", now));
            settingRepository.saveAndFlush(new com.cartera.infrastructure.persistence.entity.SystemSettingEntity(DesktopCloudSyncService.KEY_SETTINGS_LOCAL_DIRTY, "true", desktopTs));
            settingRepository.saveAndFlush(new com.cartera.infrastructure.persistence.entity.SystemSettingEntity(DesktopCloudSyncService.KEY_SETTINGS_UPDATED_AT, desktopTs, desktopTs));

            service.checkRemoteCursorAndSyncIfChanged();

            assertEquals("Inversiones Spec18 Central", pushedCompanyName.get());
            assertNotNull(pushedSettings.get());
            assertFalse(pushedSettings.get().path("allowCollectorExpenses").asBoolean(true));
            assertFalse(pushedSettings.get().path("allowPartialPayments").asBoolean(true));
            assertEquals(300000L, pushedSettings.get().path("maxNewLoanLimit").asLong());
            assertEquals(desktopTs, pushedSettings.get().path("settingsUpdatedAt").asText());
            assertTrue(settingRepository.findById(DesktopCloudSyncService.KEY_SETTINGS_LOCAL_DIRTY).isEmpty(),
                    "Tras subir políticas locales, KEY_SETTINGS_LOCAL_DIRTY debe limpiarse");
        } finally {
            service.shutdownImmediateSync();
            for (String k : List.of(
                    OfficeLicensingService.KEY_OFFICE_ID, OfficeLicensingService.KEY_CLOUD_SESSION_TOKEN,
                    OfficeLicensingService.KEY_ACTIVATION_CODE, OfficeLicensingService.KEY_LICENSE_STATUS,
                    OfficeLicensingService.KEY_LICENSE_PLAN, OfficeLicensingService.KEY_LICENSE_EXPIRES_AT,
                    "company_name", "office.company_name", "company_phone", "company_city",
                    "route_allow_new_loans", "route_allow_expenses", "route_allow_reorder",
                    "route_allow_partial_payments", "max_new_loan_amount", "grace_days",
                    "receipt_footer_message", "office_setup_completed",
                    DesktopCloudSyncService.KEY_SETTINGS_LOCAL_DIRTY, DesktopCloudSyncService.KEY_SETTINGS_UPDATED_AT
            )) {
                settingRepository.findById(k).ifPresent(settingRepository::delete);
            }
            settingRepository.flush();
        }
    }

    @Test
    void syncReconcilesRolledBackInstallmentsAgainstCompletedPaymentsDespiteHistoricalReversal() throws Exception {
        String now = "2026-12-01T00:00:00";
        settingRepository.saveAndFlush(new com.cartera.infrastructure.persistence.entity.SystemSettingEntity(
                OfficeLicensingService.KEY_OFFICE_ID, "off-parity-test", now));
        settingRepository.saveAndFlush(new com.cartera.infrastructure.persistence.entity.SystemSettingEntity(
                OfficeLicensingService.KEY_CLOUD_SESSION_TOKEN, "tok-parity", now));

        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        List<com.fasterxml.jackson.databind.JsonNode> pushedInstallments = new java.util.ArrayList<>();

        SupabaseRegistryClient stubClient = new SupabaseRegistryClient() {
            @Override
            public boolean refreshCloudSession(String supabaseUrl, String apiKey) { return true; }

            @Override
            public java.util.OptionalLong fetchOfficeSyncVersion(String supabaseUrl, String apiKey) {
                return java.util.OptionalLong.of(10L);
            }

            @Override
            public java.util.Optional<RemoteOffice> findOfficeById(String supabaseUrl, String apiKey, String officeId) {
                return java.util.Optional.of(new RemoteOffice(
                        "off-parity-test", "Parity Office", "KRD-PAR", "ACTIVE", "LIFETIME", null, "Admin", "", ""));
            }

            @Override
            public java.util.Optional<com.fasterxml.jackson.databind.JsonNode> fetchOfficeSettings(String supabaseUrl, String apiKey, String officeId) {
                return java.util.Optional.empty();
            }

            @Override
            public List<com.fasterxml.jackson.databind.JsonNode> fetchOfficeRows(String supabaseUrl, String apiKey, String table, String officeId) {
                if ("users".equals(table)) {
                    return List.of(mapper.createObjectNode()
                            .put("id", "usr-col-par").put("username", "col-par").put("name", "Cobrador").put("role", "COBRADOR").put("is_active", true));
                }
                if ("routes".equals(table)) {
                    return List.of(mapper.createObjectNode()
                            .put("id", "rt-par").put("name", "Ruta 1").put("code", "R1").put("collector_id", "usr-col-par").put("is_active", true));
                }
                if ("customers".equals(table)) {
                    return List.of(mapper.createObjectNode()
                            .put("id", "cust-par").put("full_name", "Roiner Diaz").put("document_number", "DOC-PAR-1")
                            .put("route_id", "rt-par").put("collector_id", "usr-col-par").put("status", "ACTIVE"));
                }
                if ("loans".equals(table)) {
                    return List.of(mapper.createObjectNode()
                            .put("id", "loan-par").put("loan_number", "#00116").put("customer_id", "cust-par")
                            .put("route_id", "rt-par").put("collector_id", "usr-col-par")
                            .put("principal", 300000).put("interest_rate", 20).put("interest_amount", 60000)
                            .put("total_agreed", 360000).put("installment_count", 30).put("frequency", "DAILY")
                            .put("start_date", "2026-11-14").put("status", "ACTIVE").put("created_at", "2026-11-14T17:00:00Z"));
                }
                if ("installments".equals(table)) {
                    // Simular cuotas retrocedidas a $42.000 (3 pagadas + $6.000 en cuota 4) pese a 6 pagos por $64.000
                    List<com.fasterxml.jackson.databind.JsonNode> list = new java.util.ArrayList<>();
                    for (int n = 1; n <= 30; n++) {
                        int paid = n <= 3 ? 12000 : (n == 4 ? 6000 : 0);
                        String st = paid == 12000 ? "PAGADA" : (paid > 0 ? "PARCIAL" : "PENDIENTE");
                        list.add(mapper.createObjectNode()
                                .put("id", "loan-par-c-" + n).put("loan_id", "loan-par").put("installment_number", n)
                                .put("due_date", "2026-11-20").put("amount", 12000).put("paid_amount", paid)
                                .put("pending_amount", 12000 - paid).put("status", st));
                    }
                    return list;
                }
                if ("payments".equals(table)) {
                    return List.of(
                            mapper.createObjectNode().put("id", "p-par-rev").put("loan_id", "loan-par").put("customer_id", "cust-par").put("collector_id", "usr-col-par").put("amount_received", 10000).put("payment_method", "CASH").put("status", "REVERSED").put("local_created_at", "2026-11-14"),
                            mapper.createObjectNode().put("id", "p-par-1").put("loan_id", "loan-par").put("customer_id", "cust-par").put("collector_id", "usr-col-par").put("amount_received", 10000).put("payment_method", "CASH").put("status", "COMPLETED").put("local_created_at", "2026-11-14"),
                            mapper.createObjectNode().put("id", "p-par-2").put("loan_id", "loan-par").put("customer_id", "cust-par").put("collector_id", "usr-col-par").put("amount_received", 12000).put("payment_method", "CASH").put("status", "COMPLETED").put("local_created_at", "2026-11-18"),
                            mapper.createObjectNode().put("id", "p-par-3").put("loan_id", "loan-par").put("customer_id", "cust-par").put("collector_id", "usr-col-par").put("amount_received", 10000).put("payment_method", "CASH").put("status", "COMPLETED").put("local_created_at", "2026-11-21"),
                            mapper.createObjectNode().put("id", "p-par-4").put("loan_id", "loan-par").put("customer_id", "cust-par").put("collector_id", "usr-col-par").put("amount_received", 10000).put("payment_method", "CASH").put("status", "COMPLETED").put("local_created_at", "2026-11-25"),
                            mapper.createObjectNode().put("id", "p-par-5").put("loan_id", "loan-par").put("customer_id", "cust-par").put("collector_id", "usr-col-par").put("amount_received", 12000).put("payment_method", "CASH").put("status", "COMPLETED").put("local_created_at", "2026-11-28"),
                            mapper.createObjectNode().put("id", "p-par-6").put("loan_id", "loan-par").put("customer_id", "cust-par").put("collector_id", "usr-col-par").put("amount_received", 10000).put("payment_method", "CASH").put("status", "COMPLETED").put("local_created_at", "2026-11-29")
                    );
                }
                return List.of();
            }

            @Override
            public void upsertRowsBatch(String supabaseUrl, String apiKey, String table, List<ObjectNode> rows, boolean ignoreDuplicates, String onConflict) {
                if ("installments".equals(table) && rows != null) {
                    pushedInstallments.addAll(rows);
                }
            }
        };
        stubClient.setActiveSessionToken("tok-parity");

        DesktopCloudSyncService service = new DesktopCloudSyncService(
                authService, licensingService, stubClient, backupService, ledgerService,
                txManager, jdbcTemplate, userRepository, routeRepository, customerRepository,
                loanRepository, installmentRepository, paymentRepository, allocationRepository,
                renewalRepository, cashMovementRepository, settingRepository, auditLogRepository
        );

        try {
            service.syncSilentlyInBackground();

            var insts = installmentRepository.findByLoanIdOrderByInstallmentNumberAsc("loan-par");
            java.math.BigDecimal paidSum = insts.stream()
                    .map(com.cartera.infrastructure.persistence.entity.InstallmentEntity::getPaidAmount)
                    .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
            java.math.BigDecimal pendSum = insts.stream()
                    .map(com.cartera.infrastructure.persistence.entity.InstallmentEntity::getPendingAmount)
                    .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);

            assertEquals(0, new java.math.BigDecimal("64000").compareTo(paidSum),
                    "Desktop debe reconciliar cuotas FIFO a $64.000 tras detectar pagos COMPLETED por $64.000");
            assertEquals(0, new java.math.BigDecimal("296000").compareTo(pendSum),
                    "Saldo pendiente reconciliado debe quedar en $296.000");
            assertEquals("PAGADA", insts.get(3).getStatus(), "Cuota #4 debe quedar PAGADA ($12.000)");
            assertEquals("PAGADA", insts.get(4).getStatus(), "Cuota #5 debe quedar PAGADA ($12.000)");
            assertEquals("PARCIAL", insts.get(5).getStatus(), "Cuota #6 debe quedar PARCIAL ($4.000 pagados / $8.000 pendientes)");
            assertFalse(pushedInstallments.isEmpty(),
                    "Desktop debe detectar la divergencia tras reconciliar y empujar las cuotas reparadas a Supabase");
        } finally {
            service.shutdownImmediateSync();
            jdbcTemplate.update("DELETE FROM payment_allocation WHERE payment_id LIKE 'p-par-%'");
            jdbcTemplate.update("DELETE FROM payment WHERE id LIKE 'p-par-%'");
            jdbcTemplate.update("DELETE FROM installment WHERE loan_id = 'loan-par'");
            jdbcTemplate.update("DELETE FROM loan WHERE id = 'loan-par'");
            jdbcTemplate.update("DELETE FROM customer WHERE id = 'cust-par'");
            jdbcTemplate.update("DELETE FROM route WHERE id = 'rt-par'");
            jdbcTemplate.update("DELETE FROM user_role WHERE user_id = 'usr-col-par'");
            jdbcTemplate.update("DELETE FROM app_user WHERE id = 'usr-col-par'");
            for (String k : List.of(
                    OfficeLicensingService.KEY_OFFICE_ID, OfficeLicensingService.KEY_CLOUD_SESSION_TOKEN,
                    OfficeLicensingService.KEY_ACTIVATION_CODE, OfficeLicensingService.KEY_LICENSE_STATUS,
                    OfficeLicensingService.KEY_LICENSE_PLAN, OfficeLicensingService.KEY_LICENSE_EXPIRES_AT,
                    "company_name", "office.company_name", "office_setup_completed"
            )) {
                settingRepository.findById(k).ifPresent(settingRepository::delete);
            }
            settingRepository.flush();
        }
    }

    @Test
    void mapsLoanCancellationCategoryDeterministicallyBetweenCloudAndDesktop() {
        assertEquals(
                "ANULACION_CREDITO",
                DesktopCloudSyncService.mapCashCategoryToDesktop("LOAN_CANCELLATION", "loan-1", java.util.Set.of()),
                "LOAN_CANCELLATION remoto debe mapear explícitamente a ANULACION_CREDITO en Escritorio"
        );
        assertEquals(
                "LOAN_CANCELLATION",
                DesktopCloudSyncService.mapCashCategoryToCloud("ANULACION_CREDITO"),
                "ANULACION_CREDITO local debe mapear a LOAN_CANCELLATION en la nube"
        );
    }
}
