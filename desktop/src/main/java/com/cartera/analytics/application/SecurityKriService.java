package com.cartera.analytics.application;

import com.cartera.infrastructure.backup.DatabaseBackupService;
import com.cartera.infrastructure.persistence.entity.AppUserEntity;
import com.cartera.infrastructure.persistence.repository.AppUserRepository;
import com.cartera.infrastructure.persistence.repository.SystemSettingRepository;
import com.cartera.infrastructure.security.AuthService;
import com.cartera.infrastructure.security.InactivityPolicy;
import com.cartera.infrastructure.security.LoginLockoutService;
import com.cartera.infrastructure.security.TotpMfaService;
import com.cartera.ledger.application.ImmutableLedgerService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Evaluador de Indicadores Clave de Riesgo (KRI) de Ciberseguridad para Kredia Desktop.
 * Opera 100% offline sobre métricas técnicas y de postura de seguridad sin exponer PII.
 */
@Service
public class SecurityKriService {

    public enum RiskLevel {
        BAJO, MEDIO, ALTO, CRITICO
    }

    public record SecurityKriReport(
            RiskLevel riskLevel,
            String evaluatedAt,
            int localBackupCount,
            Long hoursSinceLocalBackup,
            boolean externalBackupConfigured,
            boolean externalBackupAvailable,
            Long daysSinceExternalBackup,
            Long daysSinceLastDrill,
            boolean ledgerVerified,
            int activeAdminsCount,
            int adminsWith2faCount,
            int activeLockoutsCount,
            int highSeverityFraudAlertsCount,
            int totalFraudAlertsCount,
            int inactivityTimeoutMinutes,
            List<String> recommendations
    ) {
        public int admin2faCoveragePercent() {
            if (activeAdminsCount <= 0) return 100;
            return (int) Math.round((adminsWith2faCount * 100.0) / activeAdminsCount);
        }
    }

    private final DatabaseBackupService backupService;
    private final ImmutableLedgerService ledgerService;
    private final AppUserRepository userRepository;
    private final AuthService authService;
    private final TotpMfaService totpMfaService;
    private final LoginLockoutService loginLockoutService;
    private final FraudDetectionService fraudDetectionService;
    private final SystemSettingRepository settingRepository;

    public SecurityKriService(
            @Autowired(required = false) DatabaseBackupService backupService,
            @Autowired(required = false) ImmutableLedgerService ledgerService,
            @Autowired(required = false) AppUserRepository userRepository,
            @Autowired(required = false) AuthService authService,
            @Autowired(required = false) TotpMfaService totpMfaService,
            @Autowired(required = false) LoginLockoutService loginLockoutService,
            @Autowired(required = false) FraudDetectionService fraudDetectionService,
            @Autowired(required = false) SystemSettingRepository settingRepository
    ) {
        this.backupService = backupService;
        this.ledgerService = ledgerService;
        this.userRepository = userRepository;
        this.authService = authService;
        this.totpMfaService = totpMfaService;
        this.loginLockoutService = loginLockoutService;
        this.fraudDetectionService = fraudDetectionService;
        this.settingRepository = settingRepository;
    }

    public SecurityKriReport evaluate() {
        return evaluate(LocalDate.now(), Instant.now());
    }

    public SecurityKriReport evaluate(LocalDate asOfDate) {
        return evaluate(asOfDate, Instant.now());
    }

    public SecurityKriReport evaluate(LocalDate asOfDate, Instant now) {
        LocalDate refDate = asOfDate != null ? asOfDate : LocalDate.now();
        Instant refNow = now != null ? now : Instant.now();

        int localBackupCount = 0;
        Long hoursSinceLocal = null;
        boolean extConfigured = false;
        boolean extAvailable = false;
        Long daysSinceExt = null;
        Long daysSinceDrill = null;
        if (backupService != null) {
            var st = backupService.getContinuityStatus(refNow);
            localBackupCount = st.localBackupCount();
            hoursSinceLocal = st.hoursSinceLocalBackup();
            extConfigured = st.secondaryDirConfigured();
            extAvailable = st.secondaryDirAvailable();
            daysSinceExt = st.daysSinceExternalBackup();
            daysSinceDrill = st.daysSinceLastDrill();
        }

        boolean ledgerVerified = true;
        if (ledgerService != null) {
            try {
                ledgerVerified = ledgerService.verifyIntegrity("ALL").verified();
            } catch (Exception ignored) {
                ledgerVerified = false;
            }
        }

        int activeAdmins = 0;
        int adminsWith2fa = 0;
        if (userRepository != null) {
            List<AppUserEntity> users = userRepository.findAll();
            for (AppUserEntity u : users) {
                if (u.getActive() == null || u.getActive() != 1) continue;
                String role = resolveRole(u);
                if ("ADMIN".equalsIgnoreCase(role)) {
                    activeAdmins++;
                    if (totpMfaService != null && totpMfaService.isMfaEnabled(u.getId())) {
                        adminsWith2fa++;
                    }
                }
            }
        }

        int activeLockouts = loginLockoutService != null ? loginLockoutService.countActiveLockouts(refNow) : 0;

        int highFraud = 0;
        int totalFraud = 0;
        if (fraudDetectionService != null) {
            try {
                List<FraudDetectionService.FraudAlert> alerts = fraudDetectionService.detectAnomalies(refDate);
                totalFraud = alerts.size();
                for (var a : alerts) {
                    if (a.severity() == FraudDetectionService.Severity.HIGH) {
                        highFraud++;
                    }
                }
            } catch (Exception ignored) {}
        }

        int inactivityTimeout = InactivityPolicy.DEFAULT_TIMEOUT_MINUTES;
        if (settingRepository != null) {
            try {
                inactivityTimeout = settingRepository.findById(InactivityPolicy.KEY_INACTIVITY_TIMEOUT_MINUTES)
                        .map(s -> InactivityPolicy.parseOrDefault(s.getSettingValue()))
                        .orElse(InactivityPolicy.DEFAULT_TIMEOUT_MINUTES);
            } catch (Exception ignored) {}
        }

        List<String> recommendations = new ArrayList<>();
        RiskLevel level = RiskLevel.BAJO;

        // Criterios CRITICO
        if (!ledgerVerified) {
            level = elevate(level, RiskLevel.CRITICO);
            recommendations.add("[CRÍTICO] Integridad del Libro Mayor alterada o descuadrada: exporte evidencia forense de inmediato y audite movimientos recientes.");
        }
        if (localBackupCount <= 0) {
            level = elevate(level, RiskLevel.CRITICO);
            recommendations.add("[CRÍTICO] No existe ninguna copia de seguridad local verificada: genere un respaldo instantáneo ahora.");
        }

        // Criterios ALTO
        if (highFraud > 0) {
            level = elevate(level, RiskLevel.ALTO);
            recommendations.add("[ALTO] Existen " + highFraud + " alerta(s) antifraude de severidad ALTA pendientes de revisión.");
        }
        if (!extConfigured) {
            level = elevate(level, RiskLevel.ALTO);
            recommendations.add("[ALTO] Configure un destino secundario 3-2-1 (USB, disco externo o carpeta sincronizada) para mitigar ransomware.");
        } else if (!extAvailable) {
            level = elevate(level, RiskLevel.ALTO);
            recommendations.add("[ALTO] El destino secundario 3-2-1 configurado no está disponible o conectado actualmente.");
        } else if (daysSinceExt == null || daysSinceExt > 7) {
            level = elevate(level, RiskLevel.ALTO);
            recommendations.add("[ALTO] La copia externa 3-2-1 está desactualizada"
                    + (daysSinceExt != null ? " (" + daysSinceExt + " días sin réplica)." : " (aún sin réplica confirmada)."));
        }
        if (activeLockouts >= 3) {
            level = elevate(level, RiskLevel.ALTO);
            recommendations.add("[ALTO] Se detectan " + activeLockouts + " cuentas bloqueadas simultáneamente por fuerza bruta.");
        }

        // Criterios MEDIO
        if (activeAdmins > 0 && adminsWith2fa < activeAdmins) {
            level = elevate(level, RiskLevel.MEDIO);
            recommendations.add("[MEDIO] Active verificación en dos pasos (2FA TOTP) en todos los administradores ("
                    + adminsWith2fa + "/" + activeAdmins + " protegidos).");
        }
        if (daysSinceDrill == null || daysSinceDrill > 30) {
            level = elevate(level, RiskLevel.MEDIO);
            recommendations.add("[MEDIO] Ejecute un simulacro mensual de restauración para validar que sus respaldos son recuperables.");
        }
        if (inactivityTimeout <= 0) {
            level = elevate(level, RiskLevel.MEDIO);
            recommendations.add("[MEDIO] Active el bloqueo automático por inactividad (recomendado: 15 minutos) para proteger equipos de oficina.");
        }
        if (activeLockouts > 0 && activeLockouts < 3) {
            level = elevate(level, RiskLevel.MEDIO);
            recommendations.add("[MEDIO] Hay " + activeLockouts + " cuenta(s) con bloqueo temporal activo por intentos fallidos de acceso.");
        }

        if (recommendations.isEmpty()) {
            recommendations.add("Postura saludable: respaldo 3-2-1 vigente, libro mayor verificado, 2FA en administradores y cero alertas críticas.");
        }

        return new SecurityKriReport(
                level,
                refNow.toString(),
                localBackupCount,
                hoursSinceLocal,
                extConfigured,
                extAvailable,
                daysSinceExt,
                daysSinceDrill,
                ledgerVerified,
                activeAdmins,
                adminsWith2fa,
                activeLockouts,
                highFraud,
                totalFraud,
                inactivityTimeout,
                List.copyOf(recommendations)
        );
    }

    private String resolveRole(AppUserEntity user) {
        if (authService != null) {
            return authService.resolveRole(user);
        }
        String u = user.getUsername() == null ? "" : user.getUsername().trim().toLowerCase();
        if ("admin".equals(u) || u.startsWith("admin_")) return "ADMIN";
        if ("supervisor".equals(u) || u.startsWith("sup_")) return "SUPERVISOR";
        return "COBRADOR";
    }

    private static RiskLevel elevate(RiskLevel current, RiskLevel candidate) {
        return candidate.ordinal() > current.ordinal() ? candidate : current;
    }
}
