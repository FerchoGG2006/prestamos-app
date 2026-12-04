package com.cartera.infrastructure.security;

import com.cartera.infrastructure.licensing.OfficeLicensingService;
import com.cartera.infrastructure.licensing.SupabaseRegistryClient;
import com.cartera.infrastructure.persistence.entity.AppUserEntity;
import com.cartera.infrastructure.persistence.entity.AuditLogEntity;
import com.cartera.infrastructure.persistence.repository.AppUserRepository;
import com.cartera.infrastructure.persistence.repository.AuditLogRepository;
import com.cartera.infrastructure.telemetry.DesktopTelemetryService;
import com.cartera.sync.infrastructure.LanSyncServerService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Servicio de Contención Rápida de Incidentes de Seguridad por cuenta/dispositivo.
 * Permite en un solo flujo auditable: desactivar cuenta comprometida (protegiendo el último ADMIN),
 * rotar credencial opcionalmente, revocar emparejamientos LAN locales y solicitar revocación de
 * sesiones activas en la nube (operando sin error también en modo offline).
 */
@Service
public class IncidentContainmentService {

    public static final int MIN_ROTATED_PASSWORD_LENGTH = 6;

    public record ContainmentReport(
            String targetUserId,
            String targetUsername,
            boolean localUserDisabled,
            boolean passwordRotated,
            boolean lanPairingsRevoked,
            boolean cloudSessionsRevoked,
            String cloudNote,
            String auditId,
            String executedAt
    ) {}

    private final FinancialAccess access;
    private final AppUserRepository userRepository;
    private final AuditLogRepository auditLogRepository;
    private final AuthService authService;
    private final LoginLockoutService loginLockoutService;
    private final LanSyncServerService lanSyncServerService;
    private final OfficeLicensingService officeLicensingService;
    private final SupabaseRegistryClient supabaseRegistryClient;
    private final DesktopTelemetryService telemetryService;

    public IncidentContainmentService(
            FinancialAccess access,
            AppUserRepository userRepository,
            AuditLogRepository auditLogRepository,
            @Autowired(required = false) AuthService authService,
            @Autowired(required = false) LoginLockoutService loginLockoutService,
            @Autowired(required = false) LanSyncServerService lanSyncServerService,
            @Autowired(required = false) OfficeLicensingService officeLicensingService,
            @Autowired(required = false) SupabaseRegistryClient supabaseRegistryClient,
            @Autowired(required = false) DesktopTelemetryService telemetryService
    ) {
        this.access = access;
        this.userRepository = userRepository;
        this.auditLogRepository = auditLogRepository;
        this.authService = authService;
        this.loginLockoutService = loginLockoutService;
        this.lanSyncServerService = lanSyncServerService;
        this.officeLicensingService = officeLicensingService;
        this.supabaseRegistryClient = supabaseRegistryClient;
        this.telemetryService = telemetryService;
    }

    @Transactional
    public ContainmentReport containUserIncident(
            String targetUserId,
            String reason,
            boolean disableUser,
            String newPasswordOrBlank,
            boolean revokeLanAndCloud
    ) {
        UserSession actor = access.manager();
        if (targetUserId == null || targetUserId.isBlank()) {
            throw new IllegalArgumentException("Seleccione el usuario sobre el cual ejecutar la contención.");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("El motivo del incidente de seguridad es obligatorio.");
        }

        AppUserEntity target = userRepository.findById(targetUserId.trim())
                .orElseThrow(() -> new IllegalArgumentException("Usuario objetivo no encontrado."));

        if (disableUser) {
            if (actor.userId().equals(target.getId())) {
                throw new IllegalArgumentException("No puede desactivar su propia cuenta mediante contención rápida.");
            }
            if ("ADMIN".equalsIgnoreCase(resolveRole(target))) {
                List<AppUserEntity> allUsers = userRepository.findAll();
                long otherActiveAdmins = allUsers.stream()
                        .filter(u -> !u.getId().equals(target.getId()))
                        .filter(u -> u.getActive() != null && u.getActive() == 1)
                        .filter(u -> "ADMIN".equalsIgnoreCase(resolveRole(u)))
                        .count();
                if (otherActiveAdmins == 0) {
                    throw new IllegalArgumentException("No se puede desactivar el último Administrador activo de la oficina.");
                }
            }
        }

        boolean rotated = false;
        String cleanNewPass = newPasswordOrBlank == null ? "" : newPasswordOrBlank.trim();
        if (!cleanNewPass.isEmpty()) {
            if (cleanNewPass.length() < MIN_ROTATED_PASSWORD_LENGTH) {
                throw new IllegalArgumentException(
                        "La nueva contraseña rotada debe tener al menos " + MIN_ROTATED_PASSWORD_LENGTH + " caracteres."
                );
            }
            target.setPasswordHash(PasswordHasher.hash(cleanNewPass));
            rotated = true;
            if (loginLockoutService != null) {
                loginLockoutService.recordSuccess(target.getUsername());
            }
        }

        boolean disabled = false;
        String previousState = (target.getActive() != null && target.getActive() == 1) ? "ACTIVO" : "INACTIVO";
        if (disableUser) {
            target.setActive(0);
            disabled = true;
        }

        if (disabled || rotated) {
            userRepository.save(target);
        }

        boolean lanRevoked = false;
        boolean cloudRevoked = false;
        String cloudNote = "Revocación de sesiones no solicitada.";

        if (revokeLanAndCloud) {
            if (lanSyncServerService != null) {
                try {
                    lanSyncServerService.revokePairings();
                    lanRevoked = true;
                } catch (Exception ignored) {}
            }
            if (officeLicensingService != null && supabaseRegistryClient != null) {
                try {
                    String url = officeLicensingService.getSupabaseUrl();
                    String key = officeLicensingService.getSupabaseKey();
                    if (url != null && !url.isBlank() && key != null && !key.isBlank()) {
                        cloudRevoked = supabaseRegistryClient.revokeUserSessions(url, key, target.getId());
                        cloudNote = cloudRevoked
                                ? "Sesiones en nube revocadas inmediatamente."
                                : "Contención local aplicada; sin sesión nube activa o sin conexión (se aplicará al sincronizar).";
                    } else {
                        cloudNote = "Oficina en modo local (sin nube configurada); contención local aplicada.";
                    }
                } catch (Exception ex) {
                    cloudNote = "Contención local aplicada; fallo de red al contactar nube (" + ex.getMessage() + ").";
                }
            } else {
                cloudNote = "Contención local aplicada (modo sin cliente de nube).";
            }
        }

        String auditId = UUID.randomUUID().toString();
        String executedAt = Instant.now().toString();
        String summary = "Usuario=" + target.getUsername()
                + " | Desactivado=" + disabled
                + " | ClaveRotada=" + rotated
                + " | LANRevocada=" + lanRevoked
                + " | NubeRevocada=" + cloudRevoked;

        auditLogRepository.save(new AuditLogEntity(
                auditId,
                actor.userId(),
                "APP_USER",
                target.getId(),
                "CONTENCION_INCIDENTE",
                previousState,
                summary,
                reason.trim(),
                LocalDateTime.now().toString()
        ));

        if (telemetryService != null) {
            telemetryService.record("LOCAL", "SECURITY", "INCIDENT_CONTAINMENT", "WARN", null, Map.of(
                    "disabled", disabled,
                    "passwordRotated", rotated,
                    "lanRevoked", lanRevoked,
                    "cloudRevoked", cloudRevoked
            ));
        }

        return new ContainmentReport(
                target.getId(),
                target.getUsername(),
                disabled,
                rotated,
                lanRevoked,
                cloudRevoked,
                cloudNote,
                auditId,
                executedAt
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
}
