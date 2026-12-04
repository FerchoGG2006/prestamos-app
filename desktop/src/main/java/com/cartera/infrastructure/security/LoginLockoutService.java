package com.cartera.infrastructure.security;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Protección persistente contra fuerza bruta en inicios de sesión.
 * Política estándar Fintech: 5 intentos fallidos dentro de una ventana de 15 minutos
 * activan un bloqueo temporal de 15 minutos por nombre de usuario.
 */
@Service
public class LoginLockoutService {

    public static final int MAX_FAILED_ATTEMPTS = 5;
    public static final Duration FAILURE_WINDOW = Duration.ofMinutes(15);
    public static final Duration LOCKOUT_DURATION = Duration.ofMinutes(15);

    public record LockoutStatus(boolean locked, int failedAttempts, Instant lockedUntil) {
        public long remainingSeconds(Instant now) {
            if (!locked || lockedUntil == null || !lockedUntil.isAfter(now)) return 0L;
            return Duration.between(now, lockedUntil).getSeconds();
        }
    }

    private final JdbcTemplate jdbcTemplate;
    private final Map<String, AttemptRecord> memoryFallback = new ConcurrentHashMap<>();

    private record AttemptRecord(int failedCount, Instant firstFailedAt, Instant lockedUntil) {}

    public LoginLockoutService() {
        this(null);
    }

    @Autowired
    public LoginLockoutService(@Autowired(required = false) JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public LockoutStatus checkStatus(String username) {
        return checkStatus(username, Instant.now());
    }

    public LockoutStatus checkStatus(String username, Instant now) {
        String key = normalize(username);
        if (key.isEmpty()) return new LockoutStatus(false, 0, null);
        Optional<AttemptRecord> opt = load(key);
        if (opt.isEmpty()) return new LockoutStatus(false, 0, null);
        AttemptRecord rec = opt.get();
        if (rec.lockedUntil() != null && rec.lockedUntil().isAfter(now)) {
            return new LockoutStatus(true, rec.failedCount(), rec.lockedUntil());
        }
        return new LockoutStatus(false, rec.failedCount(), null);
    }

    public LockoutStatus recordFailure(String username) {
        return recordFailure(username, Instant.now());
    }

    public LockoutStatus recordFailure(String username, Instant now) {
        String key = normalize(username);
        if (key.isEmpty()) return new LockoutStatus(false, 0, null);

        Optional<AttemptRecord> prevOpt = load(key);
        int nextCount;
        Instant firstFailed;
        if (prevOpt.isPresent()
                && prevOpt.get().firstFailedAt() != null
                && prevOpt.get().firstFailedAt().plus(FAILURE_WINDOW).isAfter(now)) {
            nextCount = prevOpt.get().failedCount() + 1;
            firstFailed = prevOpt.get().firstFailedAt();
        } else {
            nextCount = 1;
            firstFailed = now;
        }

        Instant lockedUntil = nextCount >= MAX_FAILED_ATTEMPTS ? now.plus(LOCKOUT_DURATION) : null;
        save(key, new AttemptRecord(nextCount, firstFailed, lockedUntil), now);
        return new LockoutStatus(lockedUntil != null, nextCount, lockedUntil);
    }

    public void recordSuccess(String username) {
        String key = normalize(username);
        if (key.isEmpty()) return;
        memoryFallback.remove(key);
        if (jdbcTemplate != null) {
            try {
                jdbcTemplate.update("DELETE FROM login_attempt WHERE username_key = ?", key);
            } catch (Exception ignored) {}
        }
    }

    public void resetAll() {
        memoryFallback.clear();
        if (jdbcTemplate != null) {
            try {
                jdbcTemplate.update("DELETE FROM login_attempt");
            } catch (Exception ignored) {}
        }
    }

    /** Cuenta cuántas cuentas tienen un bloqueo temporal activo contra fuerza bruta. */
    public int countActiveLockouts() {
        return countActiveLockouts(Instant.now());
    }

    public int countActiveLockouts(Instant now) {
        Instant ref = now != null ? now : Instant.now();
        if (jdbcTemplate != null) {
            try {
                List<String> lockedUntilValues = jdbcTemplate.queryForList(
                        "SELECT locked_until FROM login_attempt WHERE locked_until IS NOT NULL",
                        String.class
                );
                int count = 0;
                for (String raw : lockedUntilValues) {
                    Instant until = parseInstant(raw);
                    if (until != null && until.isAfter(ref)) {
                        count++;
                    }
                }
                return count;
            } catch (Exception ignored) {}
        }
        int memCount = 0;
        for (AttemptRecord rec : memoryFallback.values()) {
            if (rec.lockedUntil() != null && rec.lockedUntil().isAfter(ref)) {
                memCount++;
            }
        }
        return memCount;
    }

    private Optional<AttemptRecord> load(String key) {
        if (jdbcTemplate != null) {
            try {
                List<AttemptRecord> rows = jdbcTemplate.query(
                        "SELECT failed_count, first_failed_at, locked_until FROM login_attempt WHERE username_key = ? LIMIT 1",
                        (rs, i) -> new AttemptRecord(
                                rs.getInt("failed_count"),
                                parseInstant(rs.getString("first_failed_at")),
                                parseInstant(rs.getString("locked_until"))
                        ),
                        key
                );
                if (!rows.isEmpty()) return Optional.of(rows.get(0));
            } catch (Exception ignored) {}
        }
        return Optional.ofNullable(memoryFallback.get(key));
    }

    private void save(String key, AttemptRecord rec, Instant now) {
        memoryFallback.put(key, rec);
        if (jdbcTemplate != null) {
            try {
                jdbcTemplate.update(
                        "INSERT INTO login_attempt (username_key, failed_count, first_failed_at, locked_until, updated_at) "
                                + "VALUES (?, ?, ?, ?, ?) "
                                + "ON CONFLICT(username_key) DO UPDATE SET "
                                + "failed_count = excluded.failed_count, first_failed_at = excluded.first_failed_at, "
                                + "locked_until = excluded.locked_until, updated_at = excluded.updated_at",
                        key,
                        rec.failedCount(),
                        rec.firstFailedAt() != null ? rec.firstFailedAt().toString() : null,
                        rec.lockedUntil() != null ? rec.lockedUntil().toString() : null,
                        now.toString()
                );
            } catch (Exception ignored) {}
        }
    }

    private static Instant parseInstant(String iso) {
        if (iso == null || iso.isBlank()) return null;
        try {
            return Instant.parse(iso.trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String normalize(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }
}
