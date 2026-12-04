package com.cartera.infrastructure.telemetry;

import com.cartera.infrastructure.version.AppVersion;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Servicio de Observabilidad y Telemetría Operativa Estructurada (sin PII):
 * - Sanitiza automáticamente claves sensibles (cédulas, teléfonos, direcciones, contraseñas, tokens).
 * - Persiste métricas de errores, latencias de sincronización, seguridad e integridad del ledger en SQLite.
 * - Prepara lotes seguros para envío opcional a Supabase `public.operational_telemetry`.
 */
@Service
public class DesktopTelemetryService {

    private static final Set<String> FORBIDDEN_PII_KEYS = Set.of(
            "password", "pass", "pwd", "token", "secret", "session", "pin",
            "document", "document_number", "cedula", "dni",
            "phone", "whatsapp", "telefono", "address", "direccion",
            "full_name", "fullname", "customer_name", "email"
    );

    public record TelemetryEvent(
            String id,
            String officeId,
            String platform,
            String appVersion,
            String category,
            String eventCode,
            String severity,
            Integer durationMs,
            String metadataJson,
            String occurredAt
    ) {}

    public record HealthSnapshot(
            int totalEvents,
            int errorCount,
            int securityEventsCount,
            int avgSyncDurationMs,
            String appVersion,
            List<TelemetryEvent> recentEvents
    ) {}

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper mapper = new ObjectMapper();
    private final List<TelemetryEvent> memoryBuffer = new ArrayList<>();

    public DesktopTelemetryService() {
        this(null);
    }

    @Autowired
    public DesktopTelemetryService(@Autowired(required = false) JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public TelemetryEvent record(
            String officeId,
            String category,
            String eventCode,
            String severity,
            Integer durationMs,
            Map<String, Object> rawMetadata
    ) {
        String id = "tel-" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        String safeOffice = (officeId == null || officeId.isBlank()) ? "LOCAL" : officeId.trim();
        String safeCategory = normalizeCategory(category);
        String safeSeverity = normalizeSeverity(severity);
        String safeCode = (eventCode == null || eventCode.isBlank()) ? "UNKNOWN" : eventCode.trim();
        String metadataJson = serializeSanitizedMetadata(rawMetadata);
        String occurredAt = Instant.now().toString();

        TelemetryEvent ev = new TelemetryEvent(
                id, safeOffice, "DESKTOP", AppVersion.CURRENT,
                safeCategory, safeCode, safeSeverity, durationMs, metadataJson, occurredAt
        );

        synchronized (memoryBuffer) {
            memoryBuffer.add(0, ev);
            if (memoryBuffer.size() > 200) {
                memoryBuffer.remove(memoryBuffer.size() - 1);
            }
        }

        if (jdbcTemplate != null) {
            try {
                jdbcTemplate.update(
                        "INSERT INTO operational_telemetry (id, office_id, platform, app_version, category, event_code, severity, duration_ms, metadata_json, occurred_at, synced) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)",
                        ev.id(), ev.officeId(), ev.platform(), ev.appVersion(), ev.category(),
                        ev.eventCode(), ev.severity(), ev.durationMs(), ev.metadataJson(), ev.occurredAt()
                );
            } catch (Exception ignored) {}
        }
        return ev;
    }

    public HealthSnapshot getHealthSnapshot() {
        List<TelemetryEvent> recent = loadRecentEvents(50);
        int errors = 0;
        int security = 0;
        int syncCount = 0;
        long syncSum = 0L;

        for (TelemetryEvent ev : recent) {
            if ("ERROR".equalsIgnoreCase(ev.severity()) || "CRITICAL".equalsIgnoreCase(ev.severity())) {
                errors++;
            }
            if ("SECURITY".equalsIgnoreCase(ev.category())) {
                security++;
            }
            if ("SYNC".equalsIgnoreCase(ev.category()) && ev.durationMs() != null) {
                syncCount++;
                syncSum += ev.durationMs();
            }
        }
        int avgSync = syncCount > 0 ? (int) (syncSum / syncCount) : 0;
        return new HealthSnapshot(recent.size(), errors, security, avgSync, AppVersion.CURRENT, recent);
    }

    public ArrayNode buildPendingCloudBatch(String officeId, int limit) {
        ArrayNode arr = mapper.createArrayNode();
        List<TelemetryEvent> pending = loadRecentEvents(Math.max(1, Math.min(limit, 100)));
        for (TelemetryEvent ev : pending) {
            ObjectNode n = arr.addObject();
            n.put("id", ev.id());
            n.put("office_id", (officeId != null && !officeId.isBlank()) ? officeId : ev.officeId());
            n.put("platform", ev.platform());
            n.put("app_version", ev.appVersion());
            n.put("category", ev.category());
            n.put("event_code", ev.eventCode());
            n.put("severity", ev.severity());
            if (ev.durationMs() != null) n.put("duration_ms", ev.durationMs());
            try {
                n.set("metadata", mapper.readTree(ev.metadataJson()));
            } catch (Exception ex) {
                n.putObject("metadata");
            }
            n.put("occurred_at", ev.occurredAt());
        }
        return arr;
    }

    public static Map<String, Object> scrubPii(Map<String, Object> raw) {
        Map<String, Object> clean = new LinkedHashMap<>();
        if (raw == null) return clean;
        for (Map.Entry<String, Object> e : raw.entrySet()) {
            if (e.getKey() == null) continue;
            String lowerKey = e.getKey().trim().toLowerCase(Locale.ROOT);
            boolean sensitive = FORBIDDEN_PII_KEYS.stream().anyMatch(lowerKey::contains);
            if (sensitive) {
                clean.put(e.getKey(), "[REDACTED]");
            } else if (e.getValue() instanceof String s) {
                clean.put(e.getKey(), scrubInlineString(s));
            } else {
                clean.put(e.getKey(), e.getValue());
            }
        }
        return clean;
    }

    private static String scrubInlineString(String value) {
        if (value == null) return "";
        // Redactar secuencias largas de dígitos (>= 7 dígitos seguidos como cédulas/teléfonos)
        return value.replaceAll("\\b\\d{7,15}\\b", "[REDACTED_ID]");
    }

    private String serializeSanitizedMetadata(Map<String, Object> raw) {
        try {
            return mapper.writeValueAsString(scrubPii(raw));
        } catch (Exception ex) {
            return "{}";
        }
    }

    private List<TelemetryEvent> loadRecentEvents(int limit) {
        if (jdbcTemplate != null) {
            try {
                return jdbcTemplate.query(
                        "SELECT id, office_id, platform, app_version, category, event_code, severity, duration_ms, metadata_json, occurred_at "
                                + "FROM operational_telemetry ORDER BY occurred_at DESC LIMIT ?",
                        (rs, i) -> {
                            int durVal = rs.getInt("duration_ms");
                            Integer dur = rs.wasNull() ? null : durVal;
                            return new TelemetryEvent(
                                    rs.getString("id"),
                                    rs.getString("office_id"),
                                    rs.getString("platform"),
                                    rs.getString("app_version"),
                                    rs.getString("category"),
                                    rs.getString("event_code"),
                                    rs.getString("severity"),
                                    dur,
                                    rs.getString("metadata_json"),
                                    rs.getString("occurred_at")
                            );
                        },
                        limit
                );
            } catch (Exception ignored) {}
        }
        synchronized (memoryBuffer) {
            return new ArrayList<>(memoryBuffer.subList(0, Math.min(limit, memoryBuffer.size())));
        }
    }

    private static String normalizeCategory(String c) {
        String u = c == null ? "PERF" : c.trim().toUpperCase(Locale.ROOT);
        return Set.of("ERROR", "SYNC", "PERF", "SECURITY", "LEDGER").contains(u) ? u : "PERF";
    }

    private static String normalizeSeverity(String s) {
        String u = s == null ? "INFO" : s.trim().toUpperCase(Locale.ROOT);
        return Set.of("INFO", "WARN", "ERROR", "CRITICAL").contains(u) ? u : "INFO";
    }
}
