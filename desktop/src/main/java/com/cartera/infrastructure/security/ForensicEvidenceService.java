package com.cartera.infrastructure.security;

import com.cartera.analytics.application.FraudDetectionService;
import com.cartera.analytics.application.SecurityKriService;
import com.cartera.infrastructure.backup.BackupEncryptionUtil;
import com.cartera.infrastructure.persistence.entity.AuditLogEntity;
import com.cartera.infrastructure.persistence.repository.AuditLogRepository;
import com.cartera.infrastructure.telemetry.DesktopTelemetryService;
import com.cartera.infrastructure.version.AppVersion;
import com.cartera.ledger.application.ImmutableLedgerService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Servicio de Evidencia Forense Digital con cadena de custodia criptográfica (SHA-256).
 * Consolida bitácora de auditoría, integridad del libro mayor, alertas antifraude y KRI de seguridad
 * dentro de un paquete .zip verificable de forma independiente (soporte para Ley 1273 / Ley 1581).
 */
@Service
public class ForensicEvidenceService {

    public static final String MANIFEST_ENTRY = "manifest-sha256.json";

    public record EvidenceExportResult(
            Path targetFile,
            String exportId,
            int auditEventsCount,
            int fraudAlertsCount,
            boolean ledgerVerified,
            String bundleRootHash,
            String generatedAt
    ) {}

    public record EvidenceVerificationResult(
            boolean valid,
            int filesVerified,
            List<String> discrepancies,
            String bundleRootHash,
            String summary
    ) {}

    private final FinancialAccess access;
    private final AuditLogRepository auditLogRepository;
    private final ImmutableLedgerService ledgerService;
    private final FraudDetectionService fraudDetectionService;
    private final SecurityKriService securityKriService;
    private final AuthService authService;
    private final DesktopTelemetryService telemetryService;
    private final ObjectMapper mapper;

    public ForensicEvidenceService(
            FinancialAccess access,
            AuditLogRepository auditLogRepository,
            @Autowired(required = false) ImmutableLedgerService ledgerService,
            @Autowired(required = false) FraudDetectionService fraudDetectionService,
            @Autowired(required = false) SecurityKriService securityKriService,
            @Autowired(required = false) AuthService authService,
            @Autowired(required = false) DesktopTelemetryService telemetryService
    ) {
        this.access = access;
        this.auditLogRepository = auditLogRepository;
        this.ledgerService = ledgerService;
        this.fraudDetectionService = fraudDetectionService;
        this.securityKriService = securityKriService;
        this.authService = authService;
        this.telemetryService = telemetryService;
        this.mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    }

    public EvidenceExportResult exportEvidenceBundle(
            Path targetZip,
            LocalDate fromDate,
            LocalDate toDate,
            String reason
    ) {
        UserSession actor = access.manager();
        if (targetZip == null || Files.isDirectory(targetZip)) {
            throw new IllegalArgumentException("El destino del paquete forense debe ser un archivo .zip.");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("El motivo del expediente forense es obligatorio.");
        }
        LocalDate effectiveTo = toDate != null ? toDate : LocalDate.now();
        LocalDate effectiveFrom = fromDate != null ? fromDate : effectiveTo.minusDays(30);
        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new IllegalArgumentException("La fecha inicial no puede ser posterior a la fecha final.");
        }

        String exportId = "evd-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String generatedAt = Instant.now().toString();
        String officeName = authService != null ? authService.getCompanyName() : "KREDIA";

        List<AuditLogEntity> filteredAudit = loadFilteredAudit(effectiveFrom, effectiveTo);
        ImmutableLedgerService.LedgerIntegrityReport ledgerReport = ledgerService != null
                ? ledgerService.verifyIntegrity("ALL")
                : new ImmutableLedgerService.LedgerIntegrityReport("ALL", true, 0, null, true, true,
                        java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO, "Servicio de libro mayor no configurado.");
        List<FraudDetectionService.FraudAlert> fraudAlerts = fraudDetectionService != null
                ? fraudDetectionService.detectAnomalies(effectiveTo)
                : List.of();
        SecurityKriService.SecurityKriReport kriReport = securityKriService != null
                ? securityKriService.evaluate(effectiveTo)
                : null;

        Path partial = targetZip.resolveSibling(targetZip.getFileName() + ".partial-" + UUID.randomUUID());
        try {
            Path parent = targetZip.toAbsolutePath().normalize().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }

            Map<String, byte[]> files = new LinkedHashMap<>();

            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("exportId", exportId);
            metadata.put("officeName", officeName);
            metadata.put("appVersion", AppVersion.CURRENT);
            metadata.put("generatedAt", generatedAt);
            metadata.put("actorUserId", actor.userId());
            metadata.put("actorUsername", actor.username());
            metadata.put("actorRole", actor.roleCode());
            metadata.put("fromDate", effectiveFrom.toString());
            metadata.put("toDate", effectiveTo.toString());
            metadata.put("reason", reason.trim());
            metadata.put("auditEventsCount", filteredAudit.size());
            metadata.put("fraudAlertsCount", fraudAlerts.size());
            metadata.put("ledgerVerified", ledgerReport.verified());
            files.put("metadata.json", mapper.writeValueAsBytes(metadata));

            files.put("audit-log.csv", buildAuditCsv(filteredAudit).getBytes(StandardCharsets.UTF_8));
            files.put("ledger-integrity.json", mapper.writeValueAsBytes(ledgerReport));
            files.put("fraud-alerts.json", mapper.writeValueAsBytes(fraudAlerts));
            files.put("security-kri.json", mapper.writeValueAsBytes(
                    kriReport != null ? kriReport : Map.of("status", "UNAVAILABLE")
            ));

            Map<String, String> hashes = new TreeMap<>();
            for (var entry : files.entrySet()) {
                hashes.put(entry.getKey(), sha256Hex(entry.getValue()));
            }
            String bundleRootHash = computeRootHash(hashes);

            ObjectNode manifest = mapper.createObjectNode();
            manifest.put("algorithm", "SHA-256");
            manifest.put("exportId", exportId);
            manifest.put("generatedAt", generatedAt);
            ObjectNode filesNode = manifest.putObject("files");
            for (var h : hashes.entrySet()) {
                filesNode.put(h.getKey(), h.getValue());
            }
            manifest.put("bundleRootHash", bundleRootHash);
            byte[] manifestBytes = mapper.writeValueAsBytes(manifest);

            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(partial))) {
                for (var entry : files.entrySet()) {
                    writeZipEntry(zos, entry.getKey(), entry.getValue());
                }
                writeZipEntry(zos, MANIFEST_ENTRY, manifestBytes);
            }

            Files.move(partial, targetZip, StandardCopyOption.REPLACE_EXISTING);

            auditLogRepository.save(new AuditLogEntity(
                    UUID.randomUUID().toString(),
                    actor.userId(),
                    "FORENSIC_EVIDENCE",
                    exportId,
                    "EXPORTAR_EVIDENCIA_FORENSE",
                    null,
                    "Paquete: " + targetZip.getFileName() + " | RootHash: " + bundleRootHash
                            + " | Eventos: " + filteredAudit.size() + " | Alertas: " + fraudAlerts.size(),
                    reason.trim(),
                    LocalDateTime.now().toString()
            ));

            if (telemetryService != null) {
                telemetryService.record("LOCAL", "SECURITY", "FORENSIC_EXPORT", "INFO", null,
                        Map.of("exportId", exportId, "eventsCount", filteredAudit.size(), "ledgerVerified", ledgerReport.verified()));
            }

            return new EvidenceExportResult(
                    targetZip,
                    exportId,
                    filteredAudit.size(),
                    fraudAlerts.size(),
                    ledgerReport.verified(),
                    bundleRootHash,
                    generatedAt
            );
        } catch (IllegalArgumentException ex) {
            BackupEncryptionUtil.deleteQuietly(partial);
            throw ex;
        } catch (Exception ex) {
            BackupEncryptionUtil.deleteQuietly(partial);
            throw new IllegalStateException("No se pudo generar el paquete de evidencia forense: " + ex.getMessage(), ex);
        }
    }

    /**
     * Verifica la integridad criptográfica (cadena de custodia SHA-256) de un paquete forense .zip.
     * Detecta cualquier archivo faltante, añadido o alterado aunque sea en 1 solo byte.
     */
    public static EvidenceVerificationResult verifyEvidenceBundle(Path bundleZip) {
        if (bundleZip == null || !Files.isRegularFile(bundleZip)) {
            return new EvidenceVerificationResult(false, 0, List.of("El archivo de evidencia no existe."), "", "INVÁLIDO — Archivo no encontrado.");
        }
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(bundleZip))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                if (name.contains("..") || name.startsWith("/") || name.startsWith("\\")) {
                    return new EvidenceVerificationResult(false, 0, List.of("Ruta insegura en el paquete: " + name), "", "INVÁLIDO — Estructura insegura.");
                }
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                zis.transferTo(baos);
                entries.put(name, baos.toByteArray());
            }
        } catch (IOException ex) {
            return new EvidenceVerificationResult(false, 0, List.of("No se pudo leer el archivo .zip: " + ex.getMessage()), "", "INVÁLIDO — ZIP corrupto.");
        }

        byte[] manifestRaw = entries.get(MANIFEST_ENTRY);
        if (manifestRaw == null) {
            return new EvidenceVerificationResult(false, 0, List.of("Falta el manifiesto criptográfico " + MANIFEST_ENTRY), "", "INVÁLIDO — Sin manifiesto SHA-256.");
        }

        List<String> discrepancies = new ArrayList<>();
        try {
            ObjectMapper om = new ObjectMapper();
            JsonNode manifest = om.readTree(manifestRaw);
            JsonNode filesNode = manifest.path("files");
            if (!filesNode.isObject() || filesNode.isEmpty()) {
                return new EvidenceVerificationResult(false, 0, List.of("El manifiesto no contiene lista válida de archivos."), "", "INVÁLIDO — Manifiesto vacío.");
            }
            Map<String, String> expectedHashes = new TreeMap<>();
            filesNode.fields().forEachRemaining(f -> expectedHashes.put(f.getKey(), f.getValue().asText("")));

            int verified = 0;
            for (var exp : expectedHashes.entrySet()) {
                byte[] content = entries.get(exp.getKey());
                if (content == null) {
                    discrepancies.add("Archivo faltante en el paquete: " + exp.getKey());
                    continue;
                }
                String actualHash = sha256Hex(content);
                if (!actualHash.equalsIgnoreCase(exp.getValue())) {
                    discrepancies.add("Archivo alterado (SHA-256 no coincide): " + exp.getKey());
                } else {
                    verified++;
                }
            }
            for (String present : entries.keySet()) {
                if (!MANIFEST_ENTRY.equals(present) && !expectedHashes.containsKey(present)) {
                    discrepancies.add("Archivo no declarado en el manifiesto: " + present);
                }
            }
            String expectedRoot = manifest.path("bundleRootHash").asText("");
            String recomputedRoot = computeRootHash(expectedHashes);
            if (!expectedRoot.equalsIgnoreCase(recomputedRoot)) {
                discrepancies.add("El hash raíz del manifiesto (bundleRootHash) fue alterado.");
            }

            boolean valid = discrepancies.isEmpty();
            String summary = valid
                    ? "VERIFICADO — " + verified + " archivo(s) íntegros | Root SHA-256: " + recomputedRoot.substring(0, 16) + "..."
                    : "ALTERADO — Se detectaron " + discrepancies.size() + " discrepancia(s): " + String.join("; ", discrepancies);
            return new EvidenceVerificationResult(valid, verified, List.copyOf(discrepancies), recomputedRoot, summary);
        } catch (Exception ex) {
            return new EvidenceVerificationResult(false, 0, List.of("Error analizando manifiesto: " + ex.getMessage()), "", "INVÁLIDO — Manifiesto corrupto.");
        }
    }

    private List<AuditLogEntity> loadFilteredAudit(LocalDate fromDate, LocalDate toDate) {
        if (auditLogRepository == null) return List.of();
        List<AuditLogEntity> result = new ArrayList<>();
        for (AuditLogEntity row : auditLogRepository.findAll()) {
            LocalDate rowDate = parseDate(row.getCreatedAt());
            if (rowDate != null && (rowDate.isBefore(fromDate) || rowDate.isAfter(toDate))) {
                continue;
            }
            result.add(row);
        }
        result.sort(Comparator.comparing(a -> a.getCreatedAt() == null ? "" : a.getCreatedAt()));
        return result;
    }

    private static String buildAuditCsv(List<AuditLogEntity> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("id,created_at,user_id,action,entity_type,entity_id,previous_value,new_value,reason\n");
        for (AuditLogEntity r : rows) {
            sb.append(csv(r.getId())).append(',')
                    .append(csv(r.getCreatedAt())).append(',')
                    .append(csv(r.getUserId())).append(',')
                    .append(csv(r.getAction())).append(',')
                    .append(csv(r.getEntityType())).append(',')
                    .append(csv(r.getEntityId())).append(',')
                    .append(csv(r.getPreviousValue())).append(',')
                    .append(csv(r.getNewValue())).append(',')
                    .append(csv(r.getReason())).append('\n');
        }
        return sb.toString();
    }

    private static String csv(String value) {
        if (value == null) return "";
        String clean = value.replace("\r\n", " ").replace("\n", " ");
        if (clean.contains(",") || clean.contains("\"") || clean.contains(";")) {
            return "\"" + clean.replace("\"", "\"\"") + "\"";
        }
        return clean;
    }

    private static LocalDate parseDate(String iso) {
        if (iso == null || iso.length() < 10) return null;
        try {
            return LocalDate.parse(iso.substring(0, 10));
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void writeZipEntry(ZipOutputStream zos, String name, byte[] data) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(data);
        zos.closeEntry();
    }

    private static String computeRootHash(Map<String, String> sortedFileHashes) {
        StringBuilder canonical = new StringBuilder();
        for (var e : new TreeMap<>(sortedFileHashes).entrySet()) {
            canonical.append(e.getKey()).append('=').append(e.getValue().toLowerCase()).append('\n');
        }
        return sha256Hex(canonical.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 no disponible", ex);
        }
    }
}
