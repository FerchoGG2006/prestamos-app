package com.cartera.infrastructure.backup;

import com.cartera.infrastructure.persistence.entity.AuditLogEntity;
import com.cartera.infrastructure.persistence.entity.SystemSettingEntity;
import com.cartera.infrastructure.persistence.repository.AuditLogRepository;
import com.cartera.infrastructure.persistence.repository.SystemSettingRepository;
import com.cartera.infrastructure.security.UserSessionContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.*;
import java.sql.*;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Consistent, verified SQLite snapshots with optional 3-2-1 secondary replication.
 * Automatic copies run only after commit; secondary replication is best-effort and never blocks financial closes.
 */
@Service
public class DatabaseBackupService {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(DatabaseBackupService.class);
    private static final int MAX_RETAINED_BACKUPS = 30;

    public static final String KEY_SECONDARY_DIR = "backup.secondary_dir";
    public static final String KEY_SECONDARY_LAST_OK_AT = "backup.secondary_last_ok_at";
    public static final String KEY_SECONDARY_LAST_FILE = "backup.secondary_last_file";
    public static final String KEY_SECONDARY_LAST_ERROR = "backup.secondary_last_error";
    public static final String KEY_LAST_DRILL_AT = "backup.last_drill_at";
    public static final String KEY_LAST_DRILL_SUMMARY = "backup.last_drill_summary";

    public record BackupContinuityStatus(
            int localBackupCount,
            String lastLocalBackupAt,
            Long hoursSinceLocalBackup,
            String secondaryDir,
            boolean secondaryDirConfigured,
            boolean secondaryDirAvailable,
            String lastSecondaryBackupAt,
            Long daysSinceExternalBackup,
            String lastSecondaryError,
            String lastDrillAt,
            Long daysSinceLastDrill,
            String lastDrillSummary
    ) {}

    private final AuditLogRepository auditLogRepository;
    private final DataSource dataSource;
    private final TransactionTemplate auditTransaction;
    private final SystemSettingRepository settingRepository;
    private final Map<String, String> memorySettings = new ConcurrentHashMap<>();
    private volatile String lastFailure;

    public DatabaseBackupService(AuditLogRepository auditLogRepository, DataSource dataSource, PlatformTransactionManager manager) {
        this(auditLogRepository, dataSource, manager, null);
    }

    @Autowired
    public DatabaseBackupService(
            AuditLogRepository auditLogRepository,
            DataSource dataSource,
            PlatformTransactionManager manager,
            @Autowired(required = false) SystemSettingRepository settingRepository
    ) {
        this.auditLogRepository = auditLogRepository;
        this.dataSource = dataSource;
        this.settingRepository = settingRepository;
        this.auditTransaction = new TransactionTemplate(manager);
        this.auditTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public Path getDatabasePath() {
        try (var connection = dataSource.getConnection()) {
            String url = connection.getMetaData().getURL();
            if (!url.startsWith("jdbc:sqlite:") || url.contains(":memory:") || url.contains("mode=memory"))
                throw new IllegalStateException("El respaldo requiere una base SQLite persistida en disco.");
            String rawPath = url.substring("jdbc:sqlite:".length());
            int queryIdx = rawPath.indexOf('?');
            if (queryIdx >= 0) {
                rawPath = rawPath.substring(0, queryIdx);
            }
            if (rawPath.startsWith("file:")) {
                rawPath = rawPath.substring("file:".length());
            }
            return Paths.get(rawPath).toAbsolutePath().normalize();
        } catch (SQLException ex) { throw new IllegalStateException("No se pudo identificar la base activa.", ex); }
    }

    public Path getBackupsDirectory() { return getDatabasePath().getParent().resolve("backups"); }
    public String getLastFailure() { return lastFailure; }

    /**
     * Configura o desactiva el destino secundario de respaldo (regla 3-2-1: USB, disco externo o carpeta sincronizada).
     * Rechaza la carpeta de la base activa o de respaldos primarios para evitar falsa redundancia.
     */
    public void configureSecondaryBackupDirectory(Path secondaryDir) {
        if (secondaryDir == null || secondaryDir.toString().isBlank()) {
            saveSetting(KEY_SECONDARY_DIR, "");
            saveSetting(KEY_SECONDARY_LAST_ERROR, "");
            recordSettingAudit("CONFIGURAR_RESPALDO_321", "Destino secundario 3-2-1 desactivado");
            return;
        }
        Path normalized = secondaryDir.toAbsolutePath().normalize();
        Path dbParent = getDatabasePath().getParent().toAbsolutePath().normalize();
        Path primaryBackups = getBackupsDirectory().toAbsolutePath().normalize();
        if (normalized.equals(dbParent) || normalized.startsWith(dbParent)
                || normalized.equals(primaryBackups) || normalized.startsWith(primaryBackups)) {
            throw new IllegalArgumentException(
                    "El destino secundario 3-2-1 debe ser una carpeta independiente fuera del directorio activo de la oficina."
            );
        }
        if (Files.exists(normalized) && !Files.isDirectory(normalized)) {
            throw new IllegalArgumentException("El destino secundario debe ser una carpeta, no un archivo.");
        }
        saveSetting(KEY_SECONDARY_DIR, normalized.toString());
        saveSetting(KEY_SECONDARY_LAST_ERROR, "");
        recordSettingAudit("CONFIGURAR_RESPALDO_321", "Destino secundario 3-2-1 configurado: " + normalized);
    }

    public Optional<Path> getSecondaryBackupDirectory() {
        String raw = readSetting(KEY_SECONDARY_DIR);
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Paths.get(raw.trim()).toAbsolutePath().normalize());
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    public void recordDrillSuccess(String summary) {
        saveSetting(KEY_LAST_DRILL_AT, Instant.now().toString());
        saveSetting(KEY_LAST_DRILL_SUMMARY, summary == null ? "Simulacro aprobado" : summary);
    }

    public BackupContinuityStatus getContinuityStatus() {
        return getContinuityStatus(Instant.now());
    }

    public BackupContinuityStatus getContinuityStatus(Instant now) {
        Instant ref = now != null ? now : Instant.now();
        List<Path> locals = safeListLocalBackups();
        String lastLocalAt = "";
        Long hoursSinceLocal = null;
        if (!locals.isEmpty()) {
            try {
                Instant mtime = Files.getLastModifiedTime(locals.get(0)).toInstant();
                lastLocalAt = mtime.toString();
                hoursSinceLocal = Math.max(0L, Duration.between(mtime, ref).toHours());
            } catch (IOException ignored) {}
        }

        Optional<Path> secOpt = getSecondaryBackupDirectory();
        String secDirStr = secOpt.map(Path::toString).orElse("");
        boolean secConfigured = secOpt.isPresent();
        boolean secAvailable = secOpt.map(p -> Files.isDirectory(p) && Files.isWritable(p)).orElse(false);

        String lastSecAt = readSetting(KEY_SECONDARY_LAST_OK_AT);
        Long daysSinceExt = computeDaysSince(lastSecAt, ref);
        String lastSecErr = readSetting(KEY_SECONDARY_LAST_ERROR);

        String lastDrillAt = readSetting(KEY_LAST_DRILL_AT);
        Long daysSinceDrill = computeDaysSince(lastDrillAt, ref);
        String lastDrillSummary = readSetting(KEY_LAST_DRILL_SUMMARY);

        return new BackupContinuityStatus(
                locals.size(),
                lastLocalAt,
                hoursSinceLocal,
                secDirStr,
                secConfigured,
                secAvailable,
                lastSecAt,
                daysSinceExt,
                lastSecErr,
                lastDrillAt,
                daysSinceDrill,
                lastDrillSummary
        );
    }

    public void createAfterCommit(String reason) {
        String actor = UserSessionContext.getSession().map(s -> s.userId()).orElse(null);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) { snapshot(reason, actor); return; }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try { snapshot(reason, actor); }
                catch (RuntimeException ex) {
                    lastFailure = ex.getMessage();
                    LOG.error("El cierre quedó confirmado, pero falló su respaldo: {}", lastFailure, ex);
                }
            }
        });
    }

    public Path createBackup(String reason) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Solicite el respaldo después de confirmar la transacción.");
        return snapshot(reason, UserSessionContext.getSession().map(s -> s.userId()).orElse(null));
    }

    private Path snapshot(String reason, String actor) {
        Path partial = null;
        try {
            Path source = getDatabasePath();
            if (!Files.isRegularFile(source)) throw new IllegalStateException("No existe la base de datos activa.");
            Path dir = getBackupsDirectory(); Files.createDirectories(dir);
            String name = "cartera_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss_SSS")) + "_" + UUID.randomUUID();
            partial = dir.resolve(name + ".partial");
            Path target = dir.resolve(name + ".db");
            // SQLite copies the committed database, including WAL contents, into a standalone file.
            try (var connection = DriverManager.getConnection("jdbc:sqlite:" + source);
                 var statement = connection.createStatement()) {
                statement.execute("PRAGMA busy_timeout = 5000");
                statement.execute("VACUUM INTO '" + partial.toString().replace("'", "''") + "'");
            }
            verifySqliteIntegrity(partial);
            Files.move(partial, target);
            pruneOldBackupsInDir(dir);
            replicateToSecondaryBestEffort(target);
            try {
                auditTransaction.executeWithoutResult(status -> auditLogRepository.save(new AuditLogEntity(
                        UUID.randomUUID().toString(), actor, "DATABASE_BACKUP", target.getFileName().toString(),
                        "CREAR_BACKUP", null, "Archivo verificado: " + target.getFileName(),
                        reason == null ? "Copia de seguridad" : reason, LocalDateTime.now().toString())));
            } catch (Exception auditEx) {
                LOG.warn("Respaldo creado en {}, pero falló el registro en auditoría: {}", target.getFileName(), auditEx.getMessage());
            }
            lastFailure = null;
            return target;
        } catch (Exception ex) {
            if (partial != null) try { Files.deleteIfExists(partial); } catch (Exception cleanup) { ex.addSuppressed(cleanup); }
            lastFailure = "No se pudo crear la copia de seguridad: " + ex.getMessage();
            throw new IllegalStateException(lastFailure, ex);
        }
    }

    /**
     * Replica el respaldo verificado hacia el destino secundario 3-2-1 en modo best-effort.
     * Nunca lanza excepciones hacia el llamador para no interrumpir cierres diarios cuando la USB/disco está ausente.
     */
    public boolean replicateToSecondaryBestEffort(Path verifiedLocalBackup) {
        Optional<Path> secOpt = getSecondaryBackupDirectory();
        if (secOpt.isEmpty() || verifiedLocalBackup == null || !Files.isRegularFile(verifiedLocalBackup)) {
            return false;
        }
        Path secDir = secOpt.get();
        Path secPartial = null;
        try {
            if (!Files.exists(secDir) || !Files.isDirectory(secDir)) {
                String err = "Destino secundario 3-2-1 no disponible (conecte la unidad o revise la ruta): " + secDir;
                saveSetting(KEY_SECONDARY_LAST_ERROR, err);
                LOG.warn(err);
                return false;
            }
            secPartial = secDir.resolve(verifiedLocalBackup.getFileName().toString() + ".partial");
            Path secTarget = secDir.resolve(verifiedLocalBackup.getFileName());
            Files.copy(verifiedLocalBackup, secPartial, StandardCopyOption.REPLACE_EXISTING);
            verifySqliteIntegrity(secPartial);
            Files.move(secPartial, secTarget, StandardCopyOption.REPLACE_EXISTING);
            pruneOldBackupsInDir(secDir);
            saveSetting(KEY_SECONDARY_LAST_OK_AT, Instant.now().toString());
            saveSetting(KEY_SECONDARY_LAST_FILE, secTarget.getFileName().toString());
            saveSetting(KEY_SECONDARY_LAST_ERROR, "");
            return true;
        } catch (Exception ex) {
            if (secPartial != null) {
                try { Files.deleteIfExists(secPartial); } catch (IOException ignored) {}
            }
            String err = "Fallo réplica 3-2-1 en " + secDir + ": " + ex.getMessage();
            saveSetting(KEY_SECONDARY_LAST_ERROR, err);
            LOG.warn(err);
            return false;
        }
    }

    private void verifySqliteIntegrity(Path dbFile) throws SQLException {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile);
             var statement = connection.createStatement()) {
            try (var rows = statement.executeQuery("PRAGMA integrity_check")) {
                if (!rows.next() || !"ok".equalsIgnoreCase(rows.getString(1)))
                    throw new IllegalStateException("El respaldo no superó la verificación de integridad.");
            }
            try (var fkRows = statement.executeQuery("PRAGMA foreign_key_check")) {
                if (fkRows.next()) {
                    throw new IllegalStateException("El respaldo contiene referencias foráneas inconsistentes.");
                }
            }
        }
    }

    private void pruneOldBackupsInDir(Path dir) {
        try {
            List<Path> backups = listBackupsInDir(dir);
            if (backups.size() <= MAX_RETAINED_BACKUPS) return;
            for (int i = MAX_RETAINED_BACKUPS; i < backups.size(); i++) {
                try {
                    Files.deleteIfExists(backups.get(i));
                } catch (Exception delEx) {
                    LOG.warn("No se pudo rotar respaldo antiguo {}: {}", backups.get(i).getFileName(), delEx.getMessage());
                }
            }
        } catch (Exception ex) {
            LOG.warn("No se pudo aplicar retención de respaldos en {}: {}", dir, ex.getMessage());
        }
    }

    private List<Path> listBackupsInDir(Path dir) {
        if (dir == null || !Files.exists(dir)) return List.of();
        try (Stream<Path> stream = Files.list(dir)) {
            return stream.filter(p -> p.getFileName().toString().endsWith(".db"))
                    .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed()).toList();
        } catch (IOException ex) {
            throw new IllegalStateException("No se pudieron consultar los respaldos.", ex);
        }
    }

    private List<Path> safeListLocalBackups() {
        try {
            return listBackups();
        } catch (Exception ignored) {
            return List.of();
        }
    }

    public List<Path> listBackups() {
        return listBackupsInDir(getBackupsDirectory());
    }

    public int getBackupCount() { return listBackups().size(); }

    private String readSetting(String key) {
        if (settingRepository != null) {
            try {
                Optional<SystemSettingEntity> opt = settingRepository.findById(key);
                if (opt.isPresent() && opt.get().getSettingValue() != null) {
                    return opt.get().getSettingValue();
                }
            } catch (Exception ignored) {}
        }
        return memorySettings.getOrDefault(key, "");
    }

    private void saveSetting(String key, String value) {
        String safeVal = value == null ? "" : value;
        memorySettings.put(key, safeVal);
        if (settingRepository != null) {
            try {
                auditTransaction.executeWithoutResult(status -> settingRepository.save(
                        new SystemSettingEntity(key, safeVal, LocalDateTime.now().toString())
                ));
            } catch (Exception ex) {
                LOG.warn("No se pudo persistir parámetro {}: {}", key, ex.getMessage());
            }
        }
    }

    private void recordSettingAudit(String action, String detail) {
        if (auditLogRepository == null) return;
        try {
            String actor = UserSessionContext.getSession().map(s -> s.userId()).orElse("SISTEMA");
            auditTransaction.executeWithoutResult(status -> auditLogRepository.save(new AuditLogEntity(
                    UUID.randomUUID().toString(), actor, "SYSTEM_SETTING", KEY_SECONDARY_DIR,
                    action, null, detail, "Configuración de continuidad 3-2-1", LocalDateTime.now().toString()
            )));
        } catch (Exception ignored) {}
    }

    private static Long computeDaysSince(String iso, Instant ref) {
        if (iso == null || iso.isBlank()) return null;
        try {
            Instant then = Instant.parse(iso.trim());
            return Math.max(0L, Duration.between(then, ref).toDays());
        } catch (Exception ignored) {
            return null;
        }
    }
}
