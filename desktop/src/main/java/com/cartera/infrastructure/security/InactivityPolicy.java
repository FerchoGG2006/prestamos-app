package com.cartera.infrastructure.security;

import java.time.Duration;
import java.time.Instant;

/**
 * Política de cierre automático de sesión por inactividad en escritorio.
 * Valor por defecto: 15 minutos. Rango permitido: 0 (desactivado) a 480 minutos (8 horas).
 */
public final class InactivityPolicy {

    public static final String KEY_INACTIVITY_TIMEOUT_MINUTES = "security.inactivity_timeout_minutes";
    public static final int DEFAULT_TIMEOUT_MINUTES = 15;
    public static final int MIN_TIMEOUT_MINUTES = 0;
    public static final int MAX_TIMEOUT_MINUTES = 480;

    private InactivityPolicy() {}

    public static int validateMinutes(int minutes) {
        if (minutes < MIN_TIMEOUT_MINUTES || minutes > MAX_TIMEOUT_MINUTES) {
            throw new IllegalArgumentException(
                    "El tiempo de inactividad debe estar entre "
                            + MIN_TIMEOUT_MINUTES + " (desactivado) y "
                            + MAX_TIMEOUT_MINUTES + " minutos."
            );
        }
        return minutes;
    }

    public static int parseOrDefault(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_TIMEOUT_MINUTES;
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            if (parsed < MIN_TIMEOUT_MINUTES || parsed > MAX_TIMEOUT_MINUTES) {
                return DEFAULT_TIMEOUT_MINUTES;
            }
            return parsed;
        } catch (NumberFormatException ignored) {
            return DEFAULT_TIMEOUT_MINUTES;
        }
    }

    public static int parseStrict(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Ingrese un número de minutos (0 para desactivar).");
        }
        try {
            return validateMinutes(Integer.parseInt(raw.trim()));
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Valor de inactividad inválido. Use un número entero de minutos.", ex);
        }
    }

    public static boolean isTimedOut(Instant lastActivity, Instant now, int timeoutMinutes) {
        if (timeoutMinutes <= 0 || lastActivity == null || now == null) {
            return false;
        }
        if (now.isBefore(lastActivity)) {
            return false;
        }
        return Duration.between(lastActivity, now).compareTo(Duration.ofMinutes(timeoutMinutes)) >= 0;
    }
}
