package com.cartera.infrastructure.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Servicio RFC 6238 TOTP (2FA opcional para Administradores) con códigos de recuperación
 * de un solo uso hasheados en SHA-256 y protección anti-replay de ventana de 30 segundos.
 * Opera 100% offline usando JDK 21 estándar sin dependencias externas.
 */
@Service
public class TotpMfaService {

    public record Enrollment(String userId, String base32Secret, String otpAuthUri, List<String> recoveryCodes) {}

    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final int SECRET_BYTES = 20;
    private static final int CODE_DIGITS = 6;
    private static final long STEP_SECONDS = 30L;
    private static final int ALLOWED_DRIFT_STEPS = 1;
    private static final int RECOVERY_CODES_COUNT = 8;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbcTemplate;
    private final Map<String, InMemoryMfaState> memoryFallback = new ConcurrentHashMap<>();

    private static final class InMemoryMfaState {
        String secret;
        boolean enabled;
        List<String> hashedRecoveryCodes = new ArrayList<>();
        Long lastUsedStep;
    }

    public TotpMfaService() {
        this(null);
    }

    @Autowired
    public TotpMfaService(@Autowired(required = false) JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Genera un secreto Base32 criptográfico y 8 códigos de recuperación (aún desactivado hasta confirmar el primer código). */
    public Enrollment beginEnrollment(String userId, String username, String issuer) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId es obligatorio para configurar 2FA.");
        }
        String secret = generateBase32Secret();
        List<String> plainRecovery = generateRecoveryCodes();
        List<String> hashedRecovery = plainRecovery.stream().map(TotpMfaService::sha256Hex).toList();
        String safeIssuer = (issuer == null || issuer.isBlank()) ? "Kredia" : issuer.trim();
        String safeUser = (username == null || username.isBlank()) ? userId.trim() : username.trim();

        persistState(userId.trim(), secret, false, hashedRecovery, null);

        String uri = "otpauth://totp/"
                + urlEncode(safeIssuer + ":" + safeUser)
                + "?secret=" + secret
                + "&issuer=" + urlEncode(safeIssuer)
                + "&algorithm=SHA1&digits=" + CODE_DIGITS + "&period=" + STEP_SECONDS;

        return new Enrollment(userId.trim(), secret, uri, plainRecovery);
    }

    /** Activa 2FA únicamente después de verificar un código TOTP válido generado por la app autenticadora del usuario. */
    public boolean confirmEnrollment(String userId, String totpCode) {
        return confirmEnrollment(userId, totpCode, Instant.now());
    }

    public boolean confirmEnrollment(String userId, String totpCode, Instant now) {
        Optional<MfaRecord> opt = loadState(userId);
        if (opt.isEmpty()) return false;
        MfaRecord rec = opt.get();
        Long matchedStep = matchTotpStep(rec.secret(), totpCode, now);
        if (matchedStep == null) return false;
        persistState(userId.trim(), rec.secret(), true, rec.hashedRecoveryCodes(), matchedStep);
        return true;
    }

    public void disableMfa(String userId) {
        if (userId == null || userId.isBlank()) return;
        String uid = userId.trim();
        memoryFallback.remove(uid);
        if (jdbcTemplate != null) {
            try {
                jdbcTemplate.update("DELETE FROM user_mfa WHERE user_id = ?", uid);
            } catch (Exception ignored) {}
        }
    }

    public boolean isMfaEnabled(String userId) {
        return loadState(userId).map(MfaRecord::enabled).orElse(false);
    }

    /** Verifica un código TOTP de 6 dígitos o un código de recuperación de un solo uso (con anti-replay). */
    public boolean verifyCode(String userId, String code) {
        return verifyCode(userId, code, Instant.now());
    }

    public boolean verifyCode(String userId, String code, Instant now) {
        if (userId == null || userId.isBlank() || code == null || code.isBlank()) return false;
        Optional<MfaRecord> opt = loadState(userId);
        if (opt.isEmpty() || !opt.get().enabled()) return false;

        MfaRecord rec = opt.get();
        String clean = code.trim().replace(" ", "");

        Long matchedStep = matchTotpStep(rec.secret(), clean, now);
        if (matchedStep != null) {
            if (rec.lastUsedStep() != null && matchedStep <= rec.lastUsedStep()) {
                return false; // Anti-replay dentro de la misma ventana o anterior
            }
            persistState(userId.trim(), rec.secret(), true, rec.hashedRecoveryCodes(), matchedStep);
            return true;
        }

        // Intentar código de recuperación de un solo uso (formato XXXX-XXXX)
        String normalizedRecovery = clean.toUpperCase(Locale.ROOT);
        String hashedCandidate = sha256Hex(normalizedRecovery);
        if (rec.hashedRecoveryCodes().contains(hashedCandidate)) {
            List<String> remaining = new ArrayList<>(rec.hashedRecoveryCodes());
            remaining.remove(hashedCandidate);
            persistState(userId.trim(), rec.secret(), true, remaining, rec.lastUsedStep());
            return true;
        }
        return false;
    }

    public static String generateCurrentCode(String base32Secret, Instant at) {
        long step = Math.floorDiv(at.getEpochSecond(), STEP_SECONDS);
        return computeTotpForStep(base32Secret, step);
    }

    public static String generateBase32Secret() {
        byte[] bytes = new byte[SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        return base32Encode(bytes);
    }

    private static List<String> generateRecoveryCodes() {
        String chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        List<String> codes = new ArrayList<>(RECOVERY_CODES_COUNT);
        for (int i = 0; i < RECOVERY_CODES_COUNT; i++) {
            StringBuilder sb = new StringBuilder(9);
            for (int j = 0; j < 8; j++) {
                if (j == 4) sb.append('-');
                sb.append(chars.charAt(RANDOM.nextInt(chars.length())));
            }
            codes.add(sb.toString());
        }
        return codes;
    }

    private static Long matchTotpStep(String base32Secret, String code, Instant now) {
        if (code == null) return null;
        String clean = code.trim().replaceAll("\\s+", "");
        if (!clean.matches("\\d{6}")) return null;
        long currentStep = Math.floorDiv(now.getEpochSecond(), STEP_SECONDS);
        for (long delta = -ALLOWED_DRIFT_STEPS; delta <= ALLOWED_DRIFT_STEPS; delta++) {
            long candidateStep = currentStep + delta;
            if (candidateStep < 0) continue;
            String expected = computeTotpForStep(base32Secret, candidateStep);
            if (MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), clean.getBytes(StandardCharsets.UTF_8))) {
                return candidateStep;
            }
        }
        return null;
    }

    private static String computeTotpForStep(String base32Secret, long step) {
        try {
            byte[] key = base32Decode(base32Secret);
            byte[] data = ByteBuffer.allocate(8).putLong(step).array();
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] hash = mac.doFinal(data);
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                    | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8)
                    | (hash[offset + 3] & 0xFF);
            int otp = binary % 1_000_000;
            return String.format(Locale.ROOT, "%06d", otp);
        } catch (Exception ex) {
            throw new IllegalStateException("Error calculando código TOTP", ex);
        }
    }

    private record MfaRecord(String secret, boolean enabled, List<String> hashedRecoveryCodes, Long lastUsedStep) {}

    private Optional<MfaRecord> loadState(String userId) {
        if (userId == null || userId.isBlank()) return Optional.empty();
        String uid = userId.trim();
        if (jdbcTemplate != null) {
            try {
                List<MfaRecord> rows = jdbcTemplate.query(
                        "SELECT totp_secret, enabled, recovery_codes_json, last_used_step FROM user_mfa WHERE user_id = ? LIMIT 1",
                        (rs, i) -> {
                            String secret = rs.getString("totp_secret");
                            boolean enabled = rs.getInt("enabled") == 1;
                            String json = rs.getString("recovery_codes_json");
                            long stepObj = rs.getLong("last_used_step");
                            Long step = rs.wasNull() ? null : stepObj;
                            List<String> codes = parseCodes(json);
                            return new MfaRecord(secret, enabled, codes, step);
                        },
                        uid
                );
                if (!rows.isEmpty()) return Optional.of(rows.get(0));
            } catch (Exception ignored) {}
        }
        InMemoryMfaState mem = memoryFallback.get(uid);
        if (mem == null) return Optional.empty();
        return Optional.of(new MfaRecord(mem.secret, mem.enabled, List.copyOf(mem.hashedRecoveryCodes), mem.lastUsedStep));
    }

    private void persistState(String userId, String secret, boolean enabled, List<String> hashedRecoveryCodes, Long lastUsedStep) {
        InMemoryMfaState mem = new InMemoryMfaState();
        mem.secret = secret;
        mem.enabled = enabled;
        mem.hashedRecoveryCodes = new ArrayList<>(hashedRecoveryCodes);
        mem.lastUsedStep = lastUsedStep;
        memoryFallback.put(userId, mem);

        if (jdbcTemplate != null) {
            try {
                String json = MAPPER.writeValueAsString(hashedRecoveryCodes);
                String nowIso = Instant.now().toString();
                jdbcTemplate.update(
                        "INSERT INTO user_mfa (user_id, totp_secret, enabled, recovery_codes_json, last_used_step, updated_at) "
                                + "VALUES (?, ?, ?, ?, ?, ?) "
                                + "ON CONFLICT(user_id) DO UPDATE SET "
                                + "totp_secret = excluded.totp_secret, enabled = excluded.enabled, "
                                + "recovery_codes_json = excluded.recovery_codes_json, "
                                + "last_used_step = excluded.last_used_step, updated_at = excluded.updated_at",
                        userId, secret, enabled ? 1 : 0, json, lastUsedStep, nowIso
                );
            } catch (Exception ignored) {}
        }
    }

    private static List<String> parseCodes(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return MAPPER.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return List.of();
        }
    }

    private static String base32Encode(byte[] data) {
        StringBuilder sb = new StringBuilder((data.length * 8 + 4) / 5);
        int buffer = 0, bitsLeft = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xFF);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                bitsLeft -= 5;
                sb.append(BASE32_ALPHABET.charAt((buffer >> bitsLeft) & 0x1F));
            }
        }
        if (bitsLeft > 0) {
            sb.append(BASE32_ALPHABET.charAt((buffer << (5 - bitsLeft)) & 0x1F));
        }
        return sb.toString();
    }

    private static byte[] base32Decode(String base32) {
        String clean = base32.trim().replace("=", "").replace(" ", "").toUpperCase(Locale.ROOT);
        byte[] out = new byte[(clean.length() * 5) / 8];
        int buffer = 0, bitsLeft = 0, idx = 0;
        for (int i = 0; i < clean.length(); i++) {
            int val = BASE32_ALPHABET.indexOf(clean.charAt(i));
            if (val < 0) throw new IllegalArgumentException("Secreto Base32 inválido");
            buffer = (buffer << 5) | val;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                bitsLeft -= 8;
                out[idx++] = (byte) ((buffer >> bitsLeft) & 0xFF);
            }
        }
        return out;
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String urlEncode(String val) {
        return URLEncoder.encode(val, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
