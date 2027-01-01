package com.cartera.customers.application;

import com.cartera.history.application.CreditHistoryService;
import com.cartera.infrastructure.persistence.entity.AppUserEntity;
import com.cartera.infrastructure.persistence.entity.CustomerEntity;
import com.cartera.infrastructure.persistence.entity.RouteEntity;
import com.cartera.infrastructure.persistence.repository.AppUserRepository;
import com.cartera.infrastructure.persistence.repository.CustomerRepository;
import com.cartera.infrastructure.persistence.repository.RouteRepository;
import com.cartera.infrastructure.security.UserSession;
import com.cartera.infrastructure.security.UserSessionContext;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "cartera.sync.port=0")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CustomerPerRouteUniquenessTest {

    @TempDir
    static Path tempDbDir;

    @DynamicPropertySource
    static void registerTempDb(DynamicPropertyRegistry registry) {
        String dbPath = tempDbDir.resolve("test-per-route.db").toAbsolutePath().toString();
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + dbPath);
    }

    @Autowired private CreateCustomerUseCase createCustomerUseCase;
    @Autowired private CreditHistoryService creditHistoryService;
    @Autowired private AppUserRepository userRepository;
    @Autowired private RouteRepository routeRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private String adminId;
    private String col1Id;
    private String col2Id;
    private String route1Id;
    private String route2Id;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        adminId = "usr-adm-" + suffix;
        col1Id = "usr-c1-" + suffix;
        col2Id = "usr-c2-" + suffix;
        route1Id = "rt-1-" + suffix;
        route2Id = "rt-2-" + suffix;
        String now = LocalDateTime.now().toString();

        userRepository.saveAndFlush(new AppUserEntity(adminId, adminId, "unused", "Admin", 1, now));
        userRepository.saveAndFlush(new AppUserEntity(col1Id, col1Id, "unused", "Col 1", 1, now));
        userRepository.saveAndFlush(new AppUserEntity(col2Id, col2Id, "unused", "Col 2", 1, now));
        routeRepository.saveAndFlush(new RouteEntity(route1Id, "Ruta Norte", col1Id, 1, now));
        routeRepository.saveAndFlush(new RouteEntity(route2Id, "Ruta Sur", col2Id, 1, now));

        UserSessionContext.setSession(new UserSession(adminId, adminId, "Admin", "ADMIN"));
        UserSessionContext.setSelectedRouteId("ALL");
    }

    @AfterEach
    void tearDown() {
        UserSessionContext.clear();
    }

    @Test
    void allowsSameDocumentAcrossDifferentRoutesAndRejectsWithinSameRoute() {
        CustomerEntity c1 = createCustomerUseCase.execute(new CreateCustomerUseCase.CreateCustomerCommand(
                "Kevin Fuentes", "324 4659777", "3001234567", null,
                "Calle 10", "Centro", "Valledupar", "Comercio", "", "",
                route1Id, col1Id, adminId
        ));

        CustomerEntity c2 = createCustomerUseCase.execute(new CreateCustomerUseCase.CreateCustomerCommand(
                "Kevin Fuentes", "324 4659777", "3001234567", null,
                "Calle 20", "Sur", "Valledupar", "Comercio", "", "",
                route2Id, col2Id, adminId
        ));

        assertNotEquals(c1.getId(), c2.getId());
        assertEquals(route1Id, c1.getRouteId());
        assertEquals(route2Id, c2.getRouteId());

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> createCustomerUseCase.execute(new CreateCustomerUseCase.CreateCustomerCommand(
                        "Kevin Fuentes Clon", "3244659777", "3009998888", null,
                        "Calle 11", "Centro", "Valledupar", "Comercio", "", "",
                        route1Id, col1Id, adminId
                ))
        );
        assertTrue(ex.getMessage().contains("en esta ruta"), "Debe indicar duplicidad en la misma ruta");

        List<CustomerEntity> both = customerRepository.findAllByDocumentNumber("324 4659777");
        assertEquals(2, both.size(), "Deben persistirse ambos clientes en rutas distintas");

        assertTrue(creditHistoryService.getReportByDocument("324 4659777").isPresent());

        // Para cobrador de ruta 2, la consulta por cédula debe resolver únicamente su cliente en ruta 2
        UserSessionContext.setSession(new UserSession(col2Id, col2Id, "Col 2", "COBRADOR"));
        UserSessionContext.setSelectedRouteId(route2Id);
        var col2Report = creditHistoryService.getReportByDocument("324 4659777");
        assertTrue(col2Report.isPresent());
        assertEquals(c2.getId(), col2Report.get().customer().getId());

        // Integridad referencial intacta tras migración V8
        List<String> fkViolations = jdbcTemplate.query(
                "PRAGMA foreign_key_check",
                (rs, rowNum) -> rs.getString(1) + ":" + rs.getString(2)
        );
        assertTrue(fkViolations.isEmpty(), "No deben existir violaciones FK tras V8: " + fkViolations);
    }

    @Test
    void upgradesPreExistingV7DatabaseWithLinkedLoansCleanly() throws Exception {
        Path legacyDb = tempDbDir.resolve("legacy-v7.db").toAbsolutePath();
        String jdbcUrl = "jdbc:sqlite:" + legacyDb;

        // 1. Migrar solo hasta V7
        Flyway.configure()
                .dataSource(jdbcUrl, null, null)
                .locations("classpath:db/migration")
                .target("7")
                .load()
                .migrate();

        // 2. Sembrar datos con FK activas hacia customer
        try (Connection conn = DriverManager.getConnection(jdbcUrl);
             Statement st = conn.createStatement()) {
            st.execute("PRAGMA foreign_keys = ON;");
            st.execute("INSERT INTO app_user (id, username, password_hash, full_name, active, created_at) VALUES ('u1', 'u1', 'h', 'Col 1', 1, '2026-12-01')");
            st.execute("INSERT INTO app_user (id, username, password_hash, full_name, active, created_at) VALUES ('u2', 'u2', 'h', 'Col 2', 1, '2026-12-01')");
            st.execute("INSERT INTO route (id, name, collector_id, active, created_at) VALUES ('r1', 'R1', 'u1', 1, '2026-12-01')");
            st.execute("INSERT INTO route (id, name, collector_id, active, created_at) VALUES ('r2', 'R2', 'u2', 1, '2026-12-01')");
            st.execute("INSERT INTO customer (id, full_name, document_number, phone, status, route_id, collector_id, created_at, order_index, is_anonymized) VALUES ('c1', 'Kevin', '324 4659777', '3001112222', 'ACTIVO', 'r1', 'u1', '2026-12-01', 1, 0)");
            st.execute("INSERT INTO loan (id, customer_id, route_id, collector_id, operation_type, principal, interest_rate, interest_amount, total_agreed, installment_count, frequency, start_date, status, created_at) VALUES ('l1', 'c1', 'r1', 'u1', 'NUEVO', 100000, 0.2, 20000, 120000, 10, 'DIARIO', '2026-12-01', 'ACTIVO', '2026-12-01')");
        }

        // 3. Ejecutar V8 con PRAGMA foreign_keys = ON al abrir conexión (igual que Hikari)
        try (Connection conn = DriverManager.getConnection(jdbcUrl);
             Statement st = conn.createStatement()) {
            st.execute("PRAGMA foreign_keys = ON;");
        }
        Flyway.configure()
                .dataSource(jdbcUrl, null, null)
                .locations("classpath:db/migration")
                .initSql("PRAGMA foreign_keys = ON;")
                .load()
                .migrate();

        // 4. Verificar que c1/l1 siguen intactos, FK sin errores y ahora permite misma cédula en r2
        try (Connection conn = DriverManager.getConnection(jdbcUrl);
             Statement st = conn.createStatement()) {
            st.execute("PRAGMA foreign_keys = ON;");
            st.execute("INSERT INTO customer (id, full_name, document_number, phone, status, route_id, collector_id, created_at, order_index, is_anonymized) VALUES ('c2', 'Kevin', '324 4659777', '3001112222', 'ACTIVO', 'r2', 'u2', '2026-12-02', 1, 0)");
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM customer WHERE document_number = '324 4659777'")) {
                assertTrue(rs.next());
                assertEquals(2, rs.getInt(1));
            }
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM loan WHERE customer_id = 'c1'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }
            try (ResultSet rs = st.executeQuery("PRAGMA foreign_key_check")) {
                assertFalse(rs.next(), "No debe haber violaciones FK después de migrar V7 -> V8");
            }
        }
    }
}
