package com.cartera.ui.views;

import com.cartera.analytics.application.SecurityKriService;
import com.cartera.infrastructure.backup.DatabaseBackupService;
import com.cartera.infrastructure.backup.OfficeRecoveryService;
import com.cartera.infrastructure.persistence.repository.AppUserRepository;
import com.cartera.infrastructure.persistence.repository.SystemSettingRepository;
import com.cartera.infrastructure.security.AuthService;
import com.cartera.infrastructure.security.ForensicEvidenceService;
import com.cartera.infrastructure.security.IncidentContainmentService;
import com.cartera.infrastructure.telemetry.DesktopTelemetryService;
import com.cartera.infrastructure.version.DesktopOtaService;
import com.cartera.infrastructure.version.DesktopUpdateChecker;
import com.cartera.ledger.application.ImmutableLedgerService;

/**
 * Paquete inmutable de servicios técnicos y de ciberseguridad reservados exclusivamente
 * para la pestaña de Soporte Técnico del Creador dentro de Panel Maestro (VendorLicensingDialog).
 */
public record CreatorSupportServices(
        DatabaseBackupService databaseBackupService,
        OfficeRecoveryService recoveryService,
        DesktopUpdateChecker updateChecker,
        DesktopOtaService otaService,
        Runnable onOtaRestartRequested,
        AuthService authService,
        SystemSettingRepository settingRepository,
        AppUserRepository userRepository,
        IncidentContainmentService incidentContainmentService,
        SecurityKriService securityKriService,
        ForensicEvidenceService forensicEvidenceService,
        ImmutableLedgerService ledgerService,
        DesktopTelemetryService telemetryService,
        Runnable onInactivityPolicyChanged,
        Runnable onUsersOrSettingsChanged
) {
}
