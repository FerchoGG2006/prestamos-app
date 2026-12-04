package com.cartera.infrastructure.backup;

import com.cartera.customers.application.AttachmentService;
import com.cartera.infrastructure.licensing.OfficeLicensingService;
import com.cartera.infrastructure.persistence.entity.AuditLogEntity;
import com.cartera.infrastructure.persistence.repository.AuditLogRepository;
import com.cartera.infrastructure.security.FinancialAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Recovery publishes a NEW office directory; it never replaces a running database.
 * Supports legacy unencrypted (.zip / .db) and authenticated AES-256-GCM encrypted (.kredia-backup) packages,
 * plus non-destructive restoration drills.
 */
@Service
public class OfficeRecoveryService {

    private static final Logger log = LoggerFactory.getLogger(OfficeRecoveryService.class);
    private static final int MAX_SUPPORTED_SCHEMA_VERSION = 20;
    private static final long MAX_UNCOMPRESSED_BYTES = 512L * 1024 * 1024;
    private static final int MAX_ZIP_ENTRIES = 10_000;

    private final DatabaseBackupService backups;
    private final FinancialAccess access;
    private final AuditLogRepository audit;
    private volatile String lastRecoveryWarning;

    public String getLastRecoveryWarning() {
        return lastRecoveryWarning;
    }

    public OfficeRecoveryService(
            DatabaseBackupService backups,
            FinancialAccess access,
            AuditLogRepository audit
    ) {
        this.backups = backups;
        this.access = access;
        this.audit = audit;
    }

    public record Validation(long customers, long loans, long payments, long settlements, int schema) { }

    public record DrillResult(
            boolean passed,
            boolean encrypted,
            Validation validation,
            int attachmentsVerified,
            int missingAttachments,
            String sha256,
            String executedAt,
            String summary
    ) { }

    private static Connection readOnly(Path db) throws Exception {
        if (!Files.isRegularFile(db)) {
            throw new IllegalArgumentException("El respaldo no existe.");
        }
        return DriverManager.getConnection("jdbc:sqlite:" + db.toAbsolutePath().toUri() + "?mode=ro");
    }

    public static Validation inspect(Path db) {
        try (var connection = readOnly(db); var statement = connection.createStatement()) {
            try (var row = statement.executeQuery("PRAGMA integrity_check")) {
                if (!row.next() || !"ok".equals(row.getString(1))) {
                    throw new IllegalArgumentException("SQLite no supera integridad.");
                }
            }
            try (var row = statement.executeQuery("PRAGMA foreign_key_check")) {
                if (row.next()) {
                    throw new IllegalArgumentException("El respaldo contiene referencias inconsistentes.");
                }
            }
            for (String table : List.of(
                    "customer", "loan", "payment", "payment_allocation",
                    "daily_settlement", "app_user", "route", "audit_log", "system_setting"
            )) {
                try (var row = statement.executeQuery("SELECT count(*) FROM " + table)) {
                    if (!row.next()) {
                        throw new IllegalArgumentException("Esquema incompleto.");
                    }
                }
            }
            int version;
            try (var row = statement.executeQuery(
                    "SELECT max(CAST(version AS INTEGER)) FROM flyway_schema_history WHERE success=1"
            )) {
                row.next();
                version = row.getInt(1);
            }
            if (version < 1 || version > MAX_SUPPORTED_SCHEMA_VERSION) {
                throw new IllegalArgumentException("Versión de esquema no compatible: " + version);
            }
            return new Validation(
                    count(statement, "customer"),
                    count(statement, "loan"),
                    count(statement, "payment"),
                    count(statement, "daily_settlement"),
                    version
            );
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("Respaldo no válido: " + ex.getMessage(), ex);
        }
    }

    private static long count(Statement statement, String table) throws Exception {
        try (var rows = statement.executeQuery("SELECT count(*) FROM " + table)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    public Path exportOffice(Path target) {
        var actor = access.manager();
        if (Files.isDirectory(target)) {
            throw new IllegalArgumentException("El destino debe ser un archivo .zip, no una carpeta.");
        }
        Path partial = target.resolveSibling(target.getFileName() + ".partial-" + UUID.randomUUID());
        try {
            buildVerifiedOfficeZip(partial, "Paquete recuperable de oficina");
            Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING);
            audit.save(new AuditLogEntity(
                    UUID.randomUUID().toString(),
                    actor.userId(),
                    "OFFICE_BACKUP",
                    target.getFileName().toString(),
                    "EXPORTAR_OFICINA",
                    null,
                    AttachmentService.hash(target),
                    "Paquete SQLite y adjuntos",
                    LocalDateTime.now().toString()
            ));
            return target;
        } catch (Exception ex) {
            BackupEncryptionUtil.deleteQuietly(partial);
            throw new IllegalStateException("No se pudo exportar la oficina: " + ex.getMessage(), ex);
        }
    }

    /**
     * Exporta la oficina completa (base SQLite verificada + adjuntos SHA-256) dentro de un contenedor
     * cifrado autenticado AES-256-GCM (.kredia-backup) protegido con contraseña.
     */
    public Path exportEncryptedOffice(Path target, char[] passphrase) {
        var actor = access.manager();
        if (target == null || Files.isDirectory(target)) {
            throw new IllegalArgumentException("El destino debe ser un archivo .kredia-backup, no una carpeta.");
        }
        if (passphrase == null || passphrase.length < BackupEncryptionUtil.MIN_PASSPHRASE_LENGTH) {
            throw new IllegalArgumentException(
                    "La contraseña del respaldo cifrado debe tener al menos "
                            + BackupEncryptionUtil.MIN_PASSPHRASE_LENGTH + " caracteres."
            );
        }
        Path tempZip = null;
        try {
            tempZip = Files.createTempFile("kredia-office-plain-", ".zip");
            buildVerifiedOfficeZip(tempZip, "Paquete cifrado de oficina (.kredia-backup)");
            BackupEncryptionUtil.encryptFile(tempZip, target, passphrase);
            audit.save(new AuditLogEntity(
                    UUID.randomUUID().toString(),
                    actor.userId(),
                    "OFFICE_BACKUP",
                    target.getFileName().toString(),
                    "EXPORTAR_OFICINA_CIFRADA",
                    null,
                    AttachmentService.hash(target),
                    "Paquete cifrado AES-256-GCM (KRDB1) con SQLite y adjuntos",
                    LocalDateTime.now().toString()
            ));
            return target;
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("No se pudo exportar el respaldo cifrado: " + ex.getMessage(), ex);
        } finally {
            BackupEncryptionUtil.deleteQuietly(tempZip);
        }
    }

    private void buildVerifiedOfficeZip(Path targetZip, String backupReason) throws Exception {
        Path db = backups.createBackup(backupReason);
        inspect(db);
        try (var output = new ZipOutputStream(Files.newOutputStream(targetZip));
             var connection = readOnly(db);
             var statement = connection.createStatement()) {
            add(output, "cartera.db", db);
            if (tableExists(statement, "customer_attachment")) {
                Path attachmentsDir = backups.getDatabasePath().getParent().resolve("attachments");
                try (var rows = statement.executeQuery("SELECT stored_name, sha256 FROM customer_attachment")) {
                    while (rows.next()) {
                        String name = rows.getString(1);
                        Path file = attachmentsDir.resolve(name).normalize();
                        if (!file.getParent().equals(attachmentsDir)
                                || !Files.isRegularFile(file)
                                || !rows.getString(2).equals(AttachmentService.hash(file))) {
                            throw new IllegalStateException("Falta un adjunto o su integridad cambió: " + name);
                        }
                        add(output, "attachments/" + name, file);
                    }
                }
            }
        }
    }

    private static boolean tableExists(Statement statement, String name) throws Exception {
        try (var rows = statement.executeQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='" + name + "'"
        )) {
            return rows.next();
        }
    }

    private static void add(ZipOutputStream out, String name, Path file) throws Exception {
        out.putNextEntry(new ZipEntry(name));
        Files.copy(file, out);
        out.closeEntry();
    }

    /** Sobrecarga retrocompatible para respaldos legados sin cifrar (.zip o .db). */
    public Path recover(Path source, Path destinationParent, String reason) {
        return recover(source, destinationParent, reason, null);
    }

    /**
     * Recupera un respaldo (.kredia-backup cifrado, .zip legado o .db) en una carpeta nueva aislada
     * con modo solo-lectura de sincronización nube activado.
     */
    public Path recover(Path source, Path destinationParent, String reason, char[] passphrase) {
        var actor = access.manager();
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Motivo obligatorio.");
        }
        if (destinationParent == null || !Files.isDirectory(destinationParent)) {
            throw new IllegalArgumentException("Seleccione una carpeta destino existente.");
        }
        Path normalizedParent = destinationParent.toAbsolutePath().normalize();
        Path stage = normalizedParent.resolve("Oficina-recuperada-" + UUID.randomUUID());
        Path decryptedTempZip = null;
        lastRecoveryWarning = null;
        try {
            Files.createDirectory(stage);
            boolean encrypted = BackupEncryptionUtil.isEncryptedBackup(source);
            Path effectiveSource = source;
            if (encrypted) {
                decryptedTempZip = BackupEncryptionUtil.decryptToTempFile(source, passphrase);
                effectiveSource = decryptedTempZip;
            }
            boolean isStandaloneDb = !encrypted
                    && effectiveSource.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".db");
            extractIntoStage(effectiveSource, stage, isStandaloneDb);

            Path recoveredDb = stage.resolve("cartera.db");
            inspect(recoveredDb);
            int[] attStats = verifyAttachmentsInStage(recoveredDb, stage, isStandaloneDb);
            int missingAttachments = attStats[1];
            if (missingAttachments > 0) {
                lastRecoveryWarning = "Aviso: Este respaldo solo contiene la base de datos (.db) y no incluye "
                        + missingAttachments + " archivo(s) adjunto(s). Use un paquete .zip o .kredia-backup para restaurar también fotos y PDFs.";
                log.warn("Recuperación desde .db completada sin {} adjunto(s) físico(s)", missingAttachments);
            }

            // Marcar la oficina recuperada en modo solo-lectura de sincronización nube para evitar
            // sobreescribir Supabase con un respaldo histórico al abrirla con --office-dir.
            markRecoveryReadOnly(recoveredDb);
            inspect(recoveredDb);

            audit.save(new AuditLogEntity(
                    UUID.randomUUID().toString(),
                    actor.userId(),
                    "OFFICE_RECOVERY",
                    stage.getFileName().toString(),
                    "PREPARAR_RECUPERACION",
                    null,
                    stage.toString(),
                    reason + (encrypted ? " [cifrado]" : ""),
                    LocalDateTime.now().toString()
            ));
            return stage;
        } catch (Exception ex) {
            deleteTreeQuietly(stage, normalizedParent);
            throw new IllegalStateException("No se publicó ninguna oficina recuperada: " + ex.getMessage(), ex);
        } finally {
            BackupEncryptionUtil.deleteQuietly(decryptedTempZip);
        }
    }

    /**
     * Ejecuta un simulacro no destructivo de restauración sobre un respaldo (.kredia-backup, .zip o .db).
     * Valida cifrado, integridad SQLite, llaves foráneas, esquema y adjuntos en un directorio temporal
     * que se elimina inmediatamente al terminar; registra evidencia auditable y actualiza el KRI de simulacros.
     */
    public DrillResult runRecoveryDrill(Path source, char[] passphrase) {
        var actor = access.manager();
        if (source == null || !Files.isRegularFile(source)) {
            throw new IllegalArgumentException("El archivo de respaldo seleccionado no existe.");
        }
        Path tempRoot = null;
        Path decryptedTempZip = null;
        try {
            String sha256 = AttachmentService.hash(source);
            boolean encrypted = BackupEncryptionUtil.isEncryptedBackup(source);
            Path effectiveSource = source;
            if (encrypted) {
                decryptedTempZip = BackupEncryptionUtil.decryptToTempFile(source, passphrase);
                effectiveSource = decryptedTempZip;
            }
            tempRoot = Files.createTempDirectory("kredia-drill-");
            boolean isStandaloneDb = !encrypted
                    && effectiveSource.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".db");
            extractIntoStage(effectiveSource, tempRoot, isStandaloneDb);

            Path stagedDb = tempRoot.resolve("cartera.db");
            Validation validation = inspect(stagedDb);
            int[] attStats = verifyAttachmentsInStage(stagedDb, tempRoot, isStandaloneDb);
            int verifiedAttachments = attStats[0];
            int missingAttachments = attStats[1];
            String executedAt = Instant.now().toString();
            String summary = "SIMULACRO APROBADO (" + source.getFileName() + (encrypted ? ", cifrado AES-256-GCM" : "")
                    + ") — Clientes: " + validation.customers()
                    + ", Créditos: " + validation.loans()
                    + ", Pagos: " + validation.payments()
                    + ", Liquidaciones: " + validation.settlements()
                    + ", Esquema v" + validation.schema()
                    + ", Adjuntos verificados: " + verifiedAttachments
                    + (missingAttachments > 0 ? " (sin adjuntos en copia .db: " + missingAttachments + ")" : "");

            backups.recordDrillSuccess(summary);
            audit.save(new AuditLogEntity(
                    UUID.randomUUID().toString(),
                    actor.userId(),
                    "OFFICE_RECOVERY",
                    source.getFileName().toString(),
                    "SIMULACRO_RECUPERACION",
                    null,
                    summary,
                    "Simulacro no destructivo de verificación de respaldo (SHA-256: " + sha256 + ")",
                    LocalDateTime.now().toString()
            ));

            return new DrillResult(true, encrypted, validation, verifiedAttachments, missingAttachments, sha256, executedAt, summary);
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("El simulacro detectó un respaldo inválido o corrupto: " + ex.getMessage(), ex);
        } finally {
            BackupEncryptionUtil.deleteQuietly(decryptedTempZip);
            if (tempRoot != null) {
                deleteTreeQuietly(tempRoot, tempRoot.getParent());
            }
        }
    }

    private static void extractIntoStage(Path effectiveSource, Path stage, boolean isStandaloneDb) throws Exception {
        if (isStandaloneDb) {
            inspect(effectiveSource);
            Files.copy(effectiveSource, stage.resolve("cartera.db"));
            return;
        }
        long total = 0;
        int entries = 0;
        try (var input = new ZipInputStream(Files.newInputStream(effectiveSource))) {
            ZipEntry entry;
            Set<String> seen = new HashSet<>();
            while ((entry = input.getNextEntry()) != null) {
                String name = entry.getName();
                if (entry.isDirectory()) {
                    continue;
                }
                if (++entries > MAX_ZIP_ENTRIES
                        || !seen.add(name)
                        || !(name.equals("cartera.db")
                        || name.matches("attachments/[a-zA-Z0-9-]+\\.[a-zA-Z0-9]+"))) {
                    throw new IllegalArgumentException("Contenido de paquete no permitido.");
                }
                Path target = stage.resolve(name).normalize();
                if (!target.startsWith(stage)) {
                    throw new IllegalArgumentException("Ruta de archivo inválida.");
                }
                Files.createDirectories(target.getParent());
                try (var output = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
                    byte[] bytes = new byte[8192];
                    int read;
                    while ((read = input.read(bytes)) != -1) {
                        total += read;
                        if (total > MAX_UNCOMPRESSED_BYTES) {
                            throw new IllegalArgumentException("El paquete supera 512 MB descomprimido.");
                        }
                        output.write(bytes, 0, read);
                    }
                }
            }
        }
        if (!Files.isRegularFile(stage.resolve("cartera.db"))) {
            throw new IllegalArgumentException("El paquete no contiene cartera.db.");
        }
    }

    private static int[] verifyAttachmentsInStage(Path stagedDb, Path stage, boolean isStandaloneDb) throws Exception {
        int verified = 0;
        int missing = 0;
        try (var connection = readOnly(stagedDb);
             var statement = connection.createStatement()) {
            if (tableExists(statement, "customer_attachment")) {
                Path attachmentsDir = stage.resolve("attachments");
                try (var rows = statement.executeQuery("SELECT stored_name, sha256 FROM customer_attachment")) {
                    while (rows.next()) {
                        Path attachment = attachmentsDir.resolve(rows.getString(1)).normalize();
                        boolean valid = attachment.startsWith(attachmentsDir)
                                && Files.isRegularFile(attachment)
                                && rows.getString(2).equals(AttachmentService.hash(attachment));
                        if (valid) {
                            verified++;
                        } else if (isStandaloneDb) {
                            missing++;
                        } else {
                            throw new IllegalArgumentException("El paquete no recupera todos sus adjuntos o alguno fue alterado.");
                        }
                    }
                }
            }
        }
        return new int[]{verified, missing};
    }

    private static void deleteTreeQuietly(Path dir, Path expectedParent) {
        try {
            if (dir != null && expectedParent != null
                    && expectedParent.equals(dir.getParent()) && Files.exists(dir)) {
                try (var paths = Files.walk(dir)) {
                    for (var path : paths.sorted(Comparator.reverseOrder()).toList()) {
                        Files.deleteIfExists(path);
                    }
                }
            }
        } catch (IOException ignored) {}
    }

    private static void markRecoveryReadOnly(Path recoveredDb) throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + recoveredDb.toAbsolutePath());
             PreparedStatement ps = connection.prepareStatement(
                     "INSERT OR REPLACE INTO system_setting (setting_key, setting_value, updated_at) VALUES (?, ?, ?)")) {
            ps.setString(1, OfficeLicensingService.KEY_RECOVERY_READ_ONLY);
            ps.setString(2, "true");
            ps.setString(3, LocalDateTime.now().toString());
            ps.executeUpdate();
        }
    }
}
