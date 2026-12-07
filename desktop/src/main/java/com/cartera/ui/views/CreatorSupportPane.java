package com.cartera.ui.views;

import com.cartera.infrastructure.licensing.OfficeLicensingService;
import com.cartera.infrastructure.persistence.entity.AppUserEntity;
import com.cartera.infrastructure.persistence.entity.SystemSettingEntity;
import com.cartera.infrastructure.security.ForensicEvidenceService;
import com.cartera.infrastructure.security.InactivityPolicy;
import com.cartera.infrastructure.security.IncidentContainmentService;
import com.cartera.infrastructure.security.UserSessionContext;
import com.cartera.infrastructure.version.AppVersion;
import com.cartera.ui.util.UiLabels;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import java.awt.Desktop;
import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Pestaña exclusiva del Creador / Soporte Técnico dentro de Panel Maestro (VendorLicensingDialog).
 * Concentra 100% de los controles avanzados que no deben exponerse a clientes finales:
 * 1. Respaldos automáticos/instantáneos, Destino 3-2-1, Cifrado/Simulacro/Recuperación, Exportar, Abrir Carpeta y Actualizaciones OTA.
 * 2. Seguridad Avanzada (2FA TOTP), Tiempo de inactividad y Tope Legal EA (SFC).
 * 3. Contención rápida de incidentes sobre usuarios de la oficina actual.
 * 4. Postura de Ciberseguridad (KRI), Integridad Hash-Chain, Telemetría y Evidencia Forense (.zip SHA-256).
 */
public class CreatorSupportPane extends ScrollPane {

    private final Stage ownerStage;
    private final CreatorSupportServices services;

    // 1. Backups & OTA
    private final Label lblBackupCounter = new Label();
    private final Label lblBackup321Status = new Label();
    private final Label lblBackupFeedback = new Label();

    // 2. Security Policies & 2FA
    private final TextField txtUsuryEaCap = new TextField();
    private final TextField txtInactivityMinutes = new TextField();
    private final Label lblMfaFeedback = new Label();

    // 3. Incident Containment
    private final ComboBox<UserTargetOption> cmbTargetUser = new ComboBox<>();
    private final Label lblContainmentFeedback = new Label();

    // 4. KRI, Hash-Chain, Telemetry & Forensic
    private final Label lblKriBadge = new Label("RIESGO: PENDIENTE");
    private final Label lblKriMetrics = new Label("Evaluando postura de ciberseguridad (KRI)...");
    private final Label lblKriRecommendations = new Label();
    private final Label lblLedgerIntegrity = new Label("Sin verificar");
    private final Label lblTelemetrySummary = new Label("Telemetría operativa no disponible.");

    private record UserTargetOption(AppUserEntity entity) {
        @Override
        public String toString() {
            if (entity == null) return "";
            String name = entity.getFullName() != null && !entity.getFullName().isBlank()
                    ? entity.getFullName() : entity.getUsername();
            String state = (entity.getActive() != null && entity.getActive() == 1) ? "ACTIVO" : "INACTIVO";
            return name + " (" + entity.getUsername() + ") — " + state;
        }
    }

    public CreatorSupportPane(Stage ownerStage, CreatorSupportServices services) {
        this.ownerStage = ownerStage;
        this.services = services;

        setFitToWidth(true);
        setStyle("-fx-background: #f8fafc; -fx-background-color: #f8fafc;");

        VBox content = new VBox(14);
        content.setPadding(new Insets(16));
        content.setStyle("-fx-background-color: #f8fafc;");

        Label banner = new Label("Consola Técnica Exclusiva del Creador — Estas herramientas están ocultas para dueños, administradores y supervisores de oficina.");
        banner.setWrapText(true);
        banner.setStyle("-fx-background-color: #0f172a; -fx-text-fill: #e2e8f0; -fx-font-size: 11.5px; -fx-font-weight: bold; -fx-padding: 10 14; -fx-background-radius: 8;");

        content.getChildren().addAll(
                banner,
                buildBackupsAndOtaCard(),
                buildSecurityAndLegalCard(),
                buildIncidentContainmentCard(),
                buildKriAndForensicCard()
        );

        UiLabels.ensureReadableButtons(content);
        setContent(content);
        refreshAll();
    }

    public void refreshAll() {
        updateBackupCounterLabel();
        loadSecurityPolicies();
        refreshTargetUsers();
        refreshDiagnostics();
    }

    private VBox createCard(String titleText, String subtitleText) {
        VBox card = new VBox(10);
        card.setPadding(new Insets(16));
        card.setStyle("-fx-background-color: #ffffff; -fx-border-color: #e2e8f0; -fx-border-radius: 10; -fx-background-radius: 10;");

        Label title = new Label(titleText);
        title.setStyle("-fx-text-fill: #0f172a; -fx-font-size: 14px; -fx-font-weight: bold;");
        card.getChildren().add(title);

        if (subtitleText != null && !subtitleText.isBlank()) {
            Label desc = new Label(subtitleText);
            desc.setStyle("-fx-text-fill: #64748b; -fx-font-size: 11.5px;");
            desc.setWrapText(true);
            card.getChildren().add(desc);
        }
        return card;
    }

    private VBox buildBackupsAndOtaCard() {
        VBox card = createCard(
                "1. Respaldos, Continuidad 3-2-1 y Actualizaciones OTA",
                "Control técnico completo sobre copias locales, réplica secundaria 3-2-1, cifrado AES-256-GCM, simulacros de recuperación y verificación manual de actualizaciones."
        );

        lblBackupCounter.setStyle("-fx-text-fill: #0369a1; -fx-font-size: 12px; -fx-font-weight: bold;");
        lblBackup321Status.setStyle("-fx-text-fill: #475569; -fx-font-size: 11.5px;");
        lblBackup321Status.setWrapText(true);

        lblBackupFeedback.setWrapText(true);
        lblBackupFeedback.setVisible(false);
        lblBackupFeedback.setManaged(false);

        Button btnInstant = UiLabels.keepFullText(new Button("Respaldo Instantáneo"));
        btnInstant.setStyle("-fx-background-color: #0f172a; -fx-text-fill: white; -fx-font-weight: bold; -fx-background-radius: 8; -fx-padding: 7 12; -fx-cursor: hand;");
        btnInstant.setOnAction(e -> createInstantBackup(btnInstant));

        Button btnSecondary321 = UiLabels.keepFullText(new Button("Destino 3-2-1 (USB/Externo)"));
        btnSecondary321.setStyle("-fx-background-color: #f1f5f9; -fx-text-fill: #0f172a; -fx-border-color: #cbd5e1; -fx-border-radius: 8; -fx-background-radius: 8; -fx-font-weight: bold; -fx-padding: 7 12; -fx-cursor: hand;");
        btnSecondary321.setOnAction(e -> configureSecondary321Dir());

        Button btnRecovery = UiLabels.keepFullText(new Button("Respaldo Cifrado / Simulacro / Recuperar"));
        btnRecovery.setStyle("-fx-background-color: #f1f5f9; -fx-text-fill: #0f172a; -fx-border-color: #cbd5e1; -fx-border-radius: 8; -fx-background-radius: 8; -fx-font-weight: bold; -fx-padding: 7 12; -fx-cursor: hand;");
        btnRecovery.setOnAction(e -> {
            if (services != null && services.recoveryService() != null) {
                new RecoveryDialog(ownerStage, services.recoveryService()).showAndWait();
                updateBackupCounterLabel();
                refreshDiagnostics();
            } else {
                showFeedback(lblBackupFeedback, "Servicio de recuperación cifrada no disponible.", true);
            }
        });

        Button btnExport = UiLabels.keepFullText(new Button("Exportar Copia..."));
        btnExport.setStyle("-fx-background-color: #059669; -fx-text-fill: white; -fx-font-weight: bold; -fx-background-radius: 8; -fx-padding: 7 12; -fx-cursor: hand;");
        btnExport.setOnAction(e -> exportBackup());

        Button btnOpenFolder = UiLabels.keepFullText(new Button("Abrir Carpeta"));
        btnOpenFolder.setStyle("-fx-background-color: #f1f5f9; -fx-text-fill: #0f172a; -fx-border-color: #cbd5e1; -fx-border-radius: 8; -fx-background-radius: 8; -fx-font-weight: bold; -fx-padding: 7 12; -fx-cursor: hand;");
        btnOpenFolder.setOnAction(e -> openDbFolder());

        Button btnCheckUpdates = UiLabels.keepFullText(new Button("Buscar actualizaciones (" + AppVersion.shortTag() + ")"));
        btnCheckUpdates.setStyle("-fx-background-color: #eff6ff; -fx-text-fill: #1d4ed8; -fx-border-color: #bfdbfe; -fx-border-radius: 8; -fx-background-radius: 8; -fx-font-weight: bold; -fx-padding: 7 12; -fx-cursor: hand;");
        btnCheckUpdates.setOnAction(e -> checkForUpdatesManually(btnCheckUpdates));

        FlowPane btns = UiLabels.actionFlow(8, 8, btnInstant, btnSecondary321, btnRecovery, btnExport, btnOpenFolder, btnCheckUpdates);

        card.getChildren().addAll(lblBackupCounter, lblBackup321Status, btns, lblBackupFeedback);
        return card;
    }

    private VBox buildSecurityAndLegalCard() {
        VBox card = createCard(
                "2. Seguridad Avanzada (2FA TOTP), Inactividad y Tope Legal EA (SFC)",
                "Parametrización de verificación en dos pasos, tiempo de bloqueo automático por inactividad y techo preventivo de Tasa Efectiva Anual (EA%)."
        );

        txtUsuryEaCap.setPromptText("Ej. 28.50 (0 = desactivado)");
        txtInactivityMinutes.setPromptText("Ej. 15 (0 = desactivado, máx. 480)");

        lblMfaFeedback.setWrapText(true);
        lblMfaFeedback.setStyle("-fx-text-fill: #334155; -fx-font-size: 11.5px;");

        Button btnSavePolicies = UiLabels.keepFullText(new Button("Guardar Políticas Seguridad / EA%"));
        btnSavePolicies.setStyle("-fx-background-color: #f1f5f9; -fx-text-fill: #0f172a; -fx-border-color: #cbd5e1; -fx-border-radius: 8; -fx-background-radius: 8; -fx-font-weight: bold; -fx-padding: 7 12; -fx-cursor: hand;");
        btnSavePolicies.setOnAction(e -> saveSecurityPolicies());

        Button btnToggle2fa = UiLabels.keepFullText(new Button("Configurar / Gestionar 2FA (TOTP)"));
        btnToggle2fa.setStyle("-fx-background-color: #0d9488; -fx-text-fill: white; -fx-font-weight: bold; -fx-background-radius: 8; -fx-padding: 7 12; -fx-cursor: hand;");
        btnToggle2fa.setOnAction(e -> openTotpMfaDialog());

        GridPane fields = new GridPane();
        fields.setHgap(12);
        fields.setVgap(8);
        fields.add(createFieldBox("Tope de Usura de Referencia SFC (% EA)", txtUsuryEaCap), 0, 0);
        fields.add(createFieldBox("Bloqueo automático por inactividad (minutos, 0 = desactivado)", txtInactivityMinutes), 1, 0);
        ColumnConstraints c1 = new ColumnConstraints();
        c1.setPercentWidth(50);
        ColumnConstraints c2 = new ColumnConstraints();
        c2.setPercentWidth(50);
        fields.getColumnConstraints().addAll(c1, c2);

        FlowPane actions = UiLabels.actionFlow(10, 8, btnSavePolicies, btnToggle2fa);
        card.getChildren().addAll(fields, actions, lblMfaFeedback);
        return card;
    }

    private VBox buildIncidentContainmentCard() {
        VBox card = createCard(
                "3. Contención Rápida de Incidentes",
                "Ante robo de dispositivo o sospecha de acceso no autorizado, desactiva un usuario, revoca emparejamientos LAN/nube y rota su contraseña en un solo paso auditable."
        );

        cmbTargetUser.setMaxWidth(Double.MAX_VALUE);
        cmbTargetUser.setPromptText("Seleccionar usuario de la oficina actual...");
        HBox.setHgrow(cmbTargetUser, Priority.ALWAYS);

        Button btnContain = UiLabels.keepFullText(new Button("Contener Usuario Seleccionado"));
        btnContain.setStyle("-fx-background-color: #c2410c; -fx-text-fill: white; -fx-font-weight: bold; -fx-background-radius: 8; -fx-padding: 7 14; -fx-cursor: hand;");
        btnContain.setOnAction(e -> {
            UserTargetOption sel = cmbTargetUser.getValue();
            if (sel == null || sel.entity() == null) {
                showFeedback(lblContainmentFeedback, "Selecciona primero un usuario de la lista.", true);
                return;
            }
            openIncidentContainmentDialog(sel.entity());
        });

        Button btnReloadUsers = UiLabels.keepFullText(new Button("Refrescar Lista"));
        btnReloadUsers.setStyle("-fx-background-color: #f1f5f9; -fx-text-fill: #0f172a; -fx-border-color: #cbd5e1; -fx-border-radius: 8; -fx-background-radius: 8; -fx-font-weight: bold; -fx-padding: 7 12; -fx-cursor: hand;");
        btnReloadUsers.setOnAction(e -> refreshTargetUsers());

        HBox row = new HBox(10, cmbTargetUser, btnContain, btnReloadUsers);
        row.setAlignment(Pos.CENTER_LEFT);

        lblContainmentFeedback.setWrapText(true);
        lblContainmentFeedback.setVisible(false);
        lblContainmentFeedback.setManaged(false);

        card.getChildren().addAll(row, lblContainmentFeedback);
        return card;
    }

    private VBox buildKriAndForensicCard() {
        VBox card = createCard(
                "4. Postura de Ciberseguridad (KRI), Integridad Hash-Chain, Telemetría y Evidencia Forense",
                "Diagnóstico técnico de resiliencia, verificación criptográfica del libro mayor inmutable y exportación/verificación de expedientes forenses sellados con SHA-256."
        );

        HBox kriHeader = new HBox(10);
        kriHeader.setAlignment(Pos.CENTER_LEFT);
        Label lblState = new Label("Nivel de Riesgo Actual:");
        lblState.setStyle("-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: #334155;");
        lblKriBadge.setStyle("-fx-background-color: #e2e8f0; -fx-text-fill: #334155; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 3 10; -fx-background-radius: 12;");
        kriHeader.getChildren().addAll(lblState, lblKriBadge);

        lblKriMetrics.setStyle("-fx-font-size: 12px; -fx-text-fill: #1e293b;");
        lblKriMetrics.setWrapText(true);
        lblKriRecommendations.setStyle("-fx-font-size: 11.5px; -fx-text-fill: #475569;");
        lblKriRecommendations.setWrapText(true);
        lblLedgerIntegrity.setStyle("-fx-font-size: 12px; -fx-text-fill: #1e293b;");
        lblLedgerIntegrity.setWrapText(true);
        lblTelemetrySummary.setStyle("-fx-font-size: 11.5px; -fx-text-fill: #64748b;");
        lblTelemetrySummary.setWrapText(true);

        Button btnRefreshDiag = UiLabels.keepFullText(new Button("Actualizar Diagnóstico KRI"));
        btnRefreshDiag.setStyle("-fx-background-color: #f1f5f9; -fx-text-fill: #0f172a; -fx-border-color: #cbd5e1; -fx-border-radius: 8; -fx-background-radius: 8; -fx-font-weight: bold; -fx-padding: 7 12; -fx-cursor: hand;");
        btnRefreshDiag.setOnAction(e -> refreshDiagnostics());

        Button btnVerifyLedger = UiLabels.keepFullText(new Button("Verificar Integridad Hash-Chain"));
        btnVerifyLedger.setStyle("-fx-background-color: #f1f5f9; -fx-text-fill: #0f172a; -fx-border-color: #cbd5e1; -fx-border-radius: 8; -fx-background-radius: 8; -fx-font-weight: bold; -fx-padding: 7 12; -fx-cursor: hand;");
        btnVerifyLedger.setOnAction(e -> verifyLedgerIntegrityNow());

        Button btnExportForensic = UiLabels.keepFullText(new Button("Exportar Evidencia Forense (.zip)"));
        btnExportForensic.setStyle("-fx-background-color: #0f172a; -fx-text-fill: white; -fx-font-weight: bold; -fx-background-radius: 8; -fx-padding: 7 12; -fx-cursor: hand;");
        btnExportForensic.setOnAction(e -> openForensicExportDialog());

        Button btnVerifyForensic = UiLabels.keepFullText(new Button("Verificar Paquete Forense"));
        btnVerifyForensic.setStyle("-fx-background-color: #f1f5f9; -fx-text-fill: #0f172a; -fx-border-color: #cbd5e1; -fx-border-radius: 8; -fx-background-radius: 8; -fx-font-weight: bold; -fx-padding: 7 12; -fx-cursor: hand;");
        btnVerifyForensic.setOnAction(e -> verifyForensicBundleDialog());

        FlowPane actions = UiLabels.actionFlow(8, 8, btnRefreshDiag, btnVerifyLedger, btnExportForensic, btnVerifyForensic);

        card.getChildren().addAll(
                kriHeader,
                lblKriMetrics,
                lblKriRecommendations,
                new Separator(),
                lblLedgerIntegrity,
                lblTelemetrySummary,
                actions
        );
        return card;
    }

    private VBox createFieldBox(String label, Control input) {
        VBox box = new VBox(4);
        Label lbl = new Label(label);
        lbl.setStyle("-fx-text-fill: #475569; -fx-font-size: 11px; -fx-font-weight: bold;");
        box.getChildren().addAll(lbl, input);
        return box;
    }

    private void loadSecurityPolicies() {
        if (services == null || services.settingRepository() == null) return;
        services.settingRepository().findById("sfc_usury_ea_cap")
                .ifPresent(s -> txtUsuryEaCap.setText(s.getSettingValue()));
        int currentTimeout = services.settingRepository().findById(InactivityPolicy.KEY_INACTIVITY_TIMEOUT_MINUTES)
                .map(s -> InactivityPolicy.parseOrDefault(s.getSettingValue()))
                .orElse(InactivityPolicy.DEFAULT_TIMEOUT_MINUTES);
        txtInactivityMinutes.setText(String.valueOf(currentTimeout));
    }

    private void saveSecurityPolicies() {
        if (services == null || services.settingRepository() == null) return;
        String val = txtUsuryEaCap.getText() == null ? "" : txtUsuryEaCap.getText().trim().replace(",", ".");
        try {
            BigDecimal parsed = val.isEmpty() ? BigDecimal.ZERO : new BigDecimal(val);
            if (parsed.signum() < 0) throw new IllegalArgumentException("El tope no puede ser negativo.");
            int timeoutMin = InactivityPolicy.parseStrict(txtInactivityMinutes.getText());
            String now = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            services.settingRepository().save(new SystemSettingEntity("sfc_usury_ea_cap", parsed.toPlainString(), now));
            services.settingRepository().save(new SystemSettingEntity(
                    InactivityPolicy.KEY_INACTIVITY_TIMEOUT_MINUTES, String.valueOf(timeoutMin), now));
            if (services.onInactivityPolicyChanged() != null) {
                services.onInactivityPolicyChanged().run();
            }
            lblMfaFeedback.setText("Políticas guardadas: Tope EA " + parsed.toPlainString()
                    + "% | Bloqueo por inactividad: " + (timeoutMin == 0 ? "desactivado" : timeoutMin + " min") + ".");
            lblMfaFeedback.setStyle("-fx-text-fill: #047857; -fx-font-weight: bold; -fx-font-size: 11.5px;");
            refreshDiagnostics();
        } catch (Exception ex) {
            lblMfaFeedback.setText("Error en parámetros: " + ex.getMessage());
            lblMfaFeedback.setStyle("-fx-text-fill: #dc2626; -fx-font-weight: bold; -fx-font-size: 11.5px;");
        }
    }

    private void openTotpMfaDialog() {
        if (services == null || services.authService() == null || services.authService().getTotpMfaService() == null) {
            lblMfaFeedback.setText("Servicio 2FA no inicializado.");
            return;
        }
        var sessionOpt = UserSessionContext.getSession();
        if (sessionOpt.isEmpty()) {
            lblMfaFeedback.setText("Inicia sesión en una oficina para configurar o gestionar 2FA del usuario activo.");
            lblMfaFeedback.setStyle("-fx-text-fill: #b45309; -fx-font-weight: bold; -fx-font-size: 11.5px;");
            return;
        }
        var session = sessionOpt.get();
        var mfa = services.authService().getTotpMfaService();
        if (mfa.isMfaEnabled(session.userId())) {
            Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
            if (ownerStage != null) confirm.initOwner(ownerStage);
            confirm.setTitle("Desactivar 2FA");
            confirm.setHeaderText("La verificación en dos pasos (2FA) está ACTIVA");
            confirm.setContentText("¿Deseas desactivar el segundo factor TOTP para el usuario " + session.username() + "?");
            if (confirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
                mfa.disableMfa(session.userId());
                lblMfaFeedback.setText("2FA TOTP desactivado para " + session.username() + ".");
                lblMfaFeedback.setStyle("-fx-text-fill: #b45309; -fx-font-weight: bold; -fx-font-size: 11.5px;");
                refreshDiagnostics();
            }
            return;
        }

        var enrollment = mfa.beginEnrollment(session.userId(), session.username(), "Kredia");
        TextInputDialog prompt = new TextInputDialog();
        if (ownerStage != null) prompt.initOwner(ownerStage);
        prompt.setTitle("Activar 2FA (TOTP RFC 6238)");
        prompt.setHeaderText("Registra este secreto en Google Authenticator / Authy");
        prompt.setContentText("Secreto Base32: " + enrollment.base32Secret()
                + "\nCódigos de respaldo (guárdalos en lugar seguro):\n"
                + String.join("  ", enrollment.recoveryCodes())
                + "\n\nIngresa el código actual de 6 dígitos para confirmar:");
        prompt.showAndWait().ifPresent(code -> {
            if (mfa.confirmEnrollment(session.userId(), code)) {
                lblMfaFeedback.setText("2FA TOTP activado correctamente para " + session.username() + ".");
                lblMfaFeedback.setStyle("-fx-text-fill: #047857; -fx-font-weight: bold; -fx-font-size: 11.5px;");
                refreshDiagnostics();
            } else {
                lblMfaFeedback.setText("Código 2FA inválido. La activación no se completó.");
                lblMfaFeedback.setStyle("-fx-text-fill: #dc2626; -fx-font-weight: bold; -fx-font-size: 11.5px;");
            }
        });
    }

    private void refreshTargetUsers() {
        if (services == null || services.userRepository() == null) return;
        try {
            List<UserTargetOption> opts = services.userRepository().findAll().stream()
                    .filter(u -> u.getId() == null || !u.getId().startsWith(OfficeLicensingService.MASTER_SUPPORT_USER_PREFIX))
                    .map(UserTargetOption::new)
                    .toList();
            cmbTargetUser.setItems(FXCollections.observableArrayList(opts));
            if (!opts.isEmpty() && cmbTargetUser.getValue() == null) {
                cmbTargetUser.getSelectionModel().selectFirst();
            }
        } catch (Exception ignored) {
        }
    }

    private void openIncidentContainmentDialog(AppUserEntity userEntity) {
        if (services == null || services.incidentContainmentService() == null) {
            Alert warn = new Alert(Alert.AlertType.WARNING, "Servicio de contención rápida no disponible.");
            if (ownerStage != null) warn.initOwner(ownerStage);
            warn.showAndWait();
            return;
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        if (ownerStage != null) dialog.initOwner(ownerStage);
        dialog.setTitle("Contención Rápida de Incidente");
        dialog.setHeaderText("Contener acceso de \"" + userEntity.getFullName() + "\" (" + userEntity.getUsername() + ")");

        ButtonType btnExec = new ButtonType("Ejecutar Contención", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(btnExec, ButtonType.CANCEL);

        TextField txtReason = new TextField();
        txtReason.setPromptText("Ej. Robo de celular en ruta / sospecha de acceso no autorizado");
        CheckBox chkDisable = new CheckBox("Desactivar cuenta inmediatamente (bloquea nuevos accesos)");
        chkDisable.setSelected(true);
        CheckBox chkRevoke = new CheckBox("Revocar emparejamientos LAN locales y sesiones en nube");
        chkRevoke.setSelected(true);
        PasswordField pfNewPass = new PasswordField();
        pfNewPass.setPromptText("Opcional: nueva contraseña (mín. 6 caracteres)");
        Label lblErr = new Label();
        lblErr.setStyle("-fx-text-fill: #dc2626; -fx-font-size: 11px;");

        VBox content = new VBox(8,
                new Label("Motivo del incidente (obligatorio para auditoría):"), txtReason,
                chkDisable,
                chkRevoke,
                new Label("Rotar contraseña inmediatamente (opcional):"), pfNewPass,
                lblErr
        );
        content.setPadding(new Insets(10));
        content.setPrefWidth(460);
        dialog.getDialogPane().setContent(content);

        Button okBtn = (Button) dialog.getDialogPane().lookupButton(btnExec);
        okBtn.addEventFilter(javafx.event.ActionEvent.ACTION, ev -> {
            if (txtReason.getText() == null || txtReason.getText().isBlank()) {
                lblErr.setText("El motivo del incidente es obligatorio.");
                ev.consume();
            } else if (pfNewPass.getText() != null && !pfNewPass.getText().isBlank()
                    && pfNewPass.getText().trim().length() < IncidentContainmentService.MIN_ROTATED_PASSWORD_LENGTH) {
                lblErr.setText("La contraseña rotada debe tener al menos 6 caracteres.");
                ev.consume();
            }
        });

        dialog.showAndWait().ifPresent(chosen -> {
            if (chosen != btnExec) return;
            try {
                var rep = services.incidentContainmentService().containUserIncident(
                        userEntity.getId(),
                        txtReason.getText().trim(),
                        chkDisable.isSelected(),
                        pfNewPass.getText(),
                        chkRevoke.isSelected()
                );
                refreshTargetUsers();
                if (services.onUsersOrSettingsChanged() != null) {
                    services.onUsersOrSettingsChanged().run();
                }
                showFeedback(lblContainmentFeedback, "Contención ejecutada para " + rep.targetUsername() + " (Auditoría " + rep.auditId() + ").", false);
                Alert ok = new Alert(Alert.AlertType.INFORMATION);
                if (ownerStage != null) ok.initOwner(ownerStage);
                ok.setTitle("Contención Ejecutada");
                ok.setHeaderText("Incidente contenido para " + rep.targetUsername());
                ok.setContentText("Cuenta desactivada: " + (rep.localUserDisabled() ? "SÍ" : "NO")
                        + "\nContraseña rotada: " + (rep.passwordRotated() ? "SÍ" : "NO")
                        + "\nEmparejamientos LAN revocados: " + (rep.lanPairingsRevoked() ? "SÍ" : "NO")
                        + "\nSesiones nube: " + rep.cloudNote()
                        + "\nAuditoría ID: " + rep.auditId());
                ok.showAndWait();
            } catch (Exception ex) {
                showFeedback(lblContainmentFeedback, "No se pudo ejecutar la contención: " + ex.getMessage(), true);
                Alert err = new Alert(Alert.AlertType.ERROR, "No se pudo ejecutar la contención: " + ex.getMessage());
                if (ownerStage != null) err.initOwner(ownerStage);
                err.showAndWait();
            }
        });
    }

    private void updateBackupCounterLabel() {
        if (services != null && services.databaseBackupService() != null) {
            try {
                var st = services.databaseBackupService().getContinuityStatus();
                lblBackupCounter.setText("Copias locales verificadas: " + st.localBackupCount());
                StringBuilder s321 = new StringBuilder();
                if (!st.secondaryDirConfigured()) {
                    s321.append("Regla 3-2-1: Sin destino externo configurado (recomendado: USB, disco externo o carpeta sincronizada).");
                    lblBackup321Status.setStyle("-fx-text-fill: #b45309; -fx-font-size: 11.5px; -fx-font-weight: bold;");
                } else if (!st.secondaryDirAvailable()) {
                    s321.append("Regla 3-2-1: Destino desconectado -> ").append(st.secondaryDir());
                    if (st.daysSinceExternalBackup() != null) {
                        s321.append(" (última copia hace ").append(st.daysSinceExternalBackup()).append(" día(s)).");
                    }
                    lblBackup321Status.setStyle("-fx-text-fill: #dc2626; -fx-font-size: 11.5px; -fx-font-weight: bold;");
                } else {
                    s321.append("Regla 3-2-1 ACTIVA -> ").append(st.secondaryDir());
                    if (st.daysSinceExternalBackup() != null) {
                        s321.append(" | Última réplica hace ").append(st.daysSinceExternalBackup()).append(" día(s).");
                    } else {
                        s321.append(" | Pendiente primera réplica.");
                    }
                    lblBackup321Status.setStyle("-fx-text-fill: #047857; -fx-font-size: 11.5px; -fx-font-weight: bold;");
                }
                if (st.lastDrillAt() != null && !st.lastDrillAt().isBlank()) {
                    s321.append("\nÚltimo simulacro aprobado: hace ").append(st.daysSinceLastDrill() != null ? st.daysSinceLastDrill() : 0).append(" día(s).");
                } else {
                    s321.append("\nSimulacro de restauración: pendiente (usa 'Respaldo Cifrado / Simulacro').");
                }
                lblBackup321Status.setText(s321.toString());
                return;
            } catch (Exception ignored) {
            }
        }
        lblBackupCounter.setText("Carpeta de respaldos activa en ~/.sistema-cartera/backups");
        lblBackup321Status.setText("");
    }

    private void configureSecondary321Dir() {
        if (services == null || services.databaseBackupService() == null) return;
        DirectoryChooser dc = new DirectoryChooser();
        dc.setTitle("Seleccionar Carpeta Secundaria 3-2-1 (USB, Disco Externo o Nube)");
        File chosen = dc.showDialog(ownerStage);
        if (chosen == null) return;
        try {
            services.databaseBackupService().configureSecondaryBackupDirectory(chosen.toPath());
            List<Path> existing = services.databaseBackupService().listBackups();
            if (!existing.isEmpty()) {
                services.databaseBackupService().replicateToSecondaryBestEffort(existing.get(0));
            }
            updateBackupCounterLabel();
            refreshDiagnostics();
            showFeedback(lblBackupFeedback, "Destino secundario 3-2-1 configurado en:\n" + chosen.getAbsolutePath(), false);
        } catch (Exception ex) {
            showFeedback(lblBackupFeedback, "No se pudo configurar destino 3-2-1: " + ex.getMessage(), true);
        }
    }

    private void createInstantBackup(Button triggerBtn) {
        if (services == null || services.databaseBackupService() == null) {
            exportBackup();
            return;
        }
        triggerBtn.setDisable(true);
        showInfoFeedback(lblBackupFeedback, "Generando y verificando copia de seguridad...");

        Thread t = new Thread(() -> {
            try {
                Path path = services.databaseBackupService().createBackup("manual");
                Platform.runLater(() -> {
                    triggerBtn.setDisable(false);
                    updateBackupCounterLabel();
                    refreshDiagnostics();
                    showFeedback(lblBackupFeedback, "Respaldo verificado creado en: " + (path != null ? path.getFileName() : "ok"), false);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    triggerBtn.setDisable(false);
                    showFeedback(lblBackupFeedback, "No se pudo crear el respaldo: " + ex.getMessage(), true);
                });
            }
        }, "kredia-creator-instant-backup");
        t.setDaemon(true);
        t.start();
    }

    private void exportBackup() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Guardar Copia de Seguridad Verificada");
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        fileChooser.setInitialFileName("cartera_backup_" + timestamp + ".db");
        fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Archivo de Respaldo (*.db)", "*.db"));

        File dest = fileChooser.showSaveDialog(ownerStage);
        if (dest == null) return;

        showInfoFeedback(lblBackupFeedback, "Generando respaldo íntegro (WAL consolidado)...");
        Thread t = new Thread(() -> {
            try {
                Path snapshotPath;
                if (services != null && services.databaseBackupService() != null) {
                    snapshotPath = services.databaseBackupService().createBackup("exportacion-manual");
                } else {
                    snapshotPath = Paths.get(System.getProperty("user.home"), ".sistema-cartera", "cartera.db");
                    if (!Files.exists(snapshotPath)) {
                        throw new IllegalStateException("No se encontró el archivo de base de datos.");
                    }
                }
                Files.copy(snapshotPath, dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
                Platform.runLater(() -> {
                    updateBackupCounterLabel();
                    showFeedback(lblBackupFeedback, "Copia verificada exportada con éxito:\n" + dest.getName(), false);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> showFeedback(lblBackupFeedback, "Error al respaldar: " + ex.getMessage(), true));
            }
        }, "kredia-creator-export-backup");
        t.setDaemon(true);
        t.start();
    }

    private void openDbFolder() {
        try {
            Path folderPath = (services != null && services.databaseBackupService() != null)
                    ? services.databaseBackupService().getDatabasePath().getParent()
                    : Paths.get(System.getProperty("user.home"), ".sistema-cartera");
            File folder = folderPath.toFile();
            if (folder.exists() && Desktop.isDesktopSupported()) {
                Desktop.getDesktop().open(folder);
            } else {
                showFeedback(lblBackupFeedback, "No se pudo abrir la carpeta: " + folder.getAbsolutePath(), true);
            }
        } catch (Exception ex) {
            showFeedback(lblBackupFeedback, "No se pudo abrir la carpeta: " + ex.getMessage(), true);
        }
    }

    private void checkForUpdatesManually(Button triggerBtn) {
        if (services == null || services.updateChecker() == null) {
            showInfoFeedback(lblBackupFeedback, "Versión instalada: Kredia Desktop " + AppVersion.shortTag());
            return;
        }
        triggerBtn.setDisable(true);
        showInfoFeedback(lblBackupFeedback, "Consultando servidor de actualizaciones...");

        Thread t = new Thread(() -> {
            var opt = services.updateChecker().checkForUpdate();
            if (opt.isPresent() && opt.get().updateAvailable()
                    && services.otaService() != null
                    && AppVersion.isOtaLauncherPresent()
                    && opt.get().supportsOtaForShell(AppVersion.installedShellVersion())) {
                var info = opt.get();
                Platform.runLater(() -> showInfoFeedback(lblBackupFeedback, "Descargando parche rápido OTA v" + info.latestVersion() + "..."));
                var stageRes = services.otaService().stageOtaUpdate(info);
                Platform.runLater(() -> {
                    triggerBtn.setDisable(false);
                    if (stageRes.success()) {
                        showFeedback(lblBackupFeedback, "Parche OTA v" + info.latestVersion() + " verificado (SHA-256). Listo para reiniciar.", false);
                        Alert alert = new Alert(Alert.AlertType.INFORMATION);
                        if (ownerStage != null) alert.initOwner(ownerStage);
                        alert.setTitle("Actualización Lista — v" + info.latestVersion());
                        alert.setHeaderText("Parche rápido OTA v" + info.latestVersion() + " descargado y verificado");
                        alert.setContentText((info.releaseNotes().isBlank() ? "Actualización lista para aplicar sin reinstalar." : info.releaseNotes())
                                + "\n\nVersión actual: v" + info.currentVersion());
                        ButtonType btnRestart = new ButtonType("Reiniciar y actualizar ahora", ButtonBar.ButtonData.OK_DONE);
                        ButtonType btnLater = new ButtonType("Aplicar al próximo inicio", ButtonBar.ButtonData.CANCEL_CLOSE);
                        alert.getButtonTypes().setAll(btnRestart, btnLater);
                        alert.showAndWait().ifPresent(chosen -> {
                            if (chosen == btnRestart && services.onOtaRestartRequested() != null) {
                                services.onOtaRestartRequested().run();
                            }
                        });
                    } else {
                        showFeedback(lblBackupFeedback, "Error preparando OTA: " + stageRes.message(), true);
                    }
                });
                return;
            }
            Platform.runLater(() -> {
                triggerBtn.setDisable(false);
                if (opt.isEmpty()) {
                    showInfoFeedback(lblBackupFeedback, "Versión " + AppVersion.shortTag() + " instalada. No se pudo verificar nuevas versiones en este momento.");
                } else if (!opt.get().updateAvailable()) {
                    showFeedback(lblBackupFeedback, "¡Estás al día! Kredia Desktop " + AppVersion.shortTag() + " es la versión más reciente.", false);
                } else {
                    var info = opt.get();
                    showFeedback(lblBackupFeedback, "Nueva versión v" + info.latestVersion() + " disponible. " + info.releaseNotes(), false);
                    Alert alert = new Alert(Alert.AlertType.INFORMATION);
                    if (ownerStage != null) alert.initOwner(ownerStage);
                    alert.setTitle("Actualización Disponible — v" + info.latestVersion());
                    alert.setHeaderText("Hay una nueva versión de Kredia Desktop disponible (v" + info.latestVersion() + ")");
                    alert.setContentText((info.releaseNotes().isBlank() ? "Incluye mejoras de sincronización y estabilidad." : info.releaseNotes())
                            + "\n\nTu versión actual: v" + info.currentVersion());
                    ButtonType btnDownload = new ButtonType("Descargar instalador", ButtonBar.ButtonData.OK_DONE);
                    ButtonType btnLater = new ButtonType("Más tarde", ButtonBar.ButtonData.CANCEL_CLOSE);
                    alert.getButtonTypes().setAll(btnDownload, btnLater);
                    alert.showAndWait().ifPresent(chosen -> {
                        if (chosen == btnDownload && info.downloadUrl() != null && !info.downloadUrl().isBlank()) {
                            try {
                                if (Desktop.isDesktopSupported()) {
                                    Desktop.getDesktop().browse(new java.net.URI(info.downloadUrl()));
                                }
                            } catch (Exception ignored) {
                            }
                        }
                    });
                }
            });
        }, "kredia-creator-update-check");
        t.setDaemon(true);
        t.start();
    }

    private void verifyLedgerIntegrityNow() {
        if (services == null || services.ledgerService() == null) {
            lblLedgerIntegrity.setText("Servicio de libro mayor no inyectado.");
            return;
        }
        var report = services.ledgerService().verifyIntegrity("ALL");
        lblLedgerIntegrity.setText(report.summary());
        lblLedgerIntegrity.setStyle(report.verified()
                ? "-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: #15803d;"
                : "-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: #dc2626;");
    }

    private void refreshDiagnostics() {
        verifyLedgerIntegrityNow();
        if (services != null && services.telemetryService() != null) {
            var health = services.telemetryService().getHealthSnapshot();
            lblTelemetrySummary.setText("Telemetría operativa (v" + health.appVersion() + ") — Eventos: "
                    + health.totalEvents() + " | Errores: " + health.errorCount()
                    + " | Seguridad: " + health.securityEventsCount()
                    + " | Latencia promedio sync: " + health.avgSyncDurationMs() + " ms");
        }
        if (services != null && services.securityKriService() != null) {
            try {
                var kri = services.securityKriService().evaluate(LocalDate.now());
                String badgeStyle = switch (kri.riskLevel()) {
                    case BAJO -> "-fx-background-color: #dcfce7; -fx-text-fill: #166534; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 3 10; -fx-background-radius: 12;";
                    case MEDIO -> "-fx-background-color: #fef3c7; -fx-text-fill: #92400e; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 3 10; -fx-background-radius: 12;";
                    case ALTO -> "-fx-background-color: #ffedd5; -fx-text-fill: #c2410c; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 3 10; -fx-background-radius: 12;";
                    case CRITICO -> "-fx-background-color: #fee2e2; -fx-text-fill: #b91c1c; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 3 10; -fx-background-radius: 12;";
                };
                lblKriBadge.setText("RIESGO " + kri.riskLevel().name());
                lblKriBadge.setStyle(badgeStyle);

                String extDesc = !kri.externalBackupConfigured()
                        ? "No configurado"
                        : (!kri.externalBackupAvailable()
                                ? "Desconectado"
                                : (kri.daysSinceExternalBackup() == null ? "Sin réplica" : "hace " + kri.daysSinceExternalBackup() + "d"));
                String drillDesc = kri.daysSinceLastDrill() == null ? "Pendiente" : ("hace " + kri.daysSinceLastDrill() + "d");
                lblKriMetrics.setText("Respaldos locales: " + kri.localBackupCount()
                        + " | Respaldo 3-2-1: " + extDesc
                        + " | Simulacro: " + drillDesc
                        + " | 2FA Admins: " + kri.adminsWith2faCount() + "/" + kri.activeAdminsCount() + " (" + kri.admin2faCoveragePercent() + "%)"
                        + " | Bloqueos fuerza bruta: " + kri.activeLockoutsCount()
                        + " | Inactividad: " + (kri.inactivityTimeoutMinutes() <= 0 ? "Desactivada" : kri.inactivityTimeoutMinutes() + " min"));
                lblKriRecommendations.setText("• " + String.join("\n• ", kri.recommendations()));
            } catch (Exception ex) {
                lblKriMetrics.setText("No se pudo evaluar KRI: " + ex.getMessage());
            }
        }
    }

    private void openForensicExportDialog() {
        if (services == null || services.forensicEvidenceService() == null) {
            Alert warn = new Alert(Alert.AlertType.WARNING, "El servicio de evidencia forense no está disponible.");
            if (ownerStage != null) warn.initOwner(ownerStage);
            warn.showAndWait();
            return;
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        if (ownerStage != null) dialog.initOwner(ownerStage);
        dialog.setTitle("Exportar Paquete de Evidencia Forense");
        dialog.setHeaderText("Consolida auditoría, integridad del libro mayor, alertas antifraude y KRI con manifiesto SHA-256.");

        ButtonType btnGen = new ButtonType("Elegir Destino y Exportar", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(btnGen, ButtonType.CANCEL);

        DatePicker dpFrom = new DatePicker(LocalDate.now().minusDays(30));
        DatePicker dpTo = new DatePicker(LocalDate.now());
        TextField txtReason = new TextField();
        txtReason.setPromptText("Ej. Investigación de descuadre en ruta / Soporte incidente Ley 1273");
        Label lblErr = new Label();
        lblErr.setStyle("-fx-text-fill: #dc2626; -fx-font-size: 11px;");

        VBox box = new VBox(8,
                new Label("Fecha Inicial:"), dpFrom,
                new Label("Fecha Final:"), dpTo,
                new Label("Motivo del expediente forense (obligatorio):"), txtReason,
                lblErr
        );
        box.setPadding(new Insets(10));
        box.setPrefWidth(460);
        dialog.getDialogPane().setContent(box);

        Button okBtn = (Button) dialog.getDialogPane().lookupButton(btnGen);
        okBtn.addEventFilter(javafx.event.ActionEvent.ACTION, ev -> {
            if (txtReason.getText() == null || txtReason.getText().isBlank()) {
                lblErr.setText("Debe indicar el motivo del expediente forense.");
                ev.consume();
            } else if (dpFrom.getValue() != null && dpTo.getValue() != null && dpFrom.getValue().isAfter(dpTo.getValue())) {
                lblErr.setText("La fecha inicial no puede ser posterior a la final.");
                ev.consume();
            }
        });

        Optional<ButtonType> chosenBtn = dialog.showAndWait();
        if (chosenBtn.isEmpty() || chosenBtn.get() != btnGen) return;

        FileChooser chooser = new FileChooser();
        chooser.setTitle("Guardar Paquete de Evidencia Forense (.zip)");
        chooser.setInitialFileName("evidencia-forense-" + LocalDate.now() + ".zip");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Paquete de Evidencia Forense (*.zip)", "*.zip"));
        File chosen = chooser.showSaveDialog(ownerStage);
        if (chosen == null) return;

        Path target = chosen.getName().toLowerCase(Locale.ROOT).endsWith(".zip")
                ? chosen.toPath()
                : chosen.toPath().resolveSibling(chosen.getName() + ".zip");
        LocalDate from = dpFrom.getValue();
        LocalDate to = dpTo.getValue();
        String reason = txtReason.getText().trim();

        Thread t = new Thread(() -> {
            try {
                var res = services.forensicEvidenceService().exportEvidenceBundle(target, from, to, reason);
                Platform.runLater(() -> {
                    Alert ok = new Alert(Alert.AlertType.INFORMATION);
                    if (ownerStage != null) ok.initOwner(ownerStage);
                    ok.setTitle("Evidencia Forense Generada");
                    ok.setHeaderText("Expediente " + res.exportId() + " exportado y sellado con SHA-256");
                    ok.setContentText("Archivo: " + res.targetFile()
                            + "\nEventos de auditoría: " + res.auditEventsCount()
                            + "\nAlertas antifraude incluidas: " + res.fraudAlertsCount()
                            + "\nLibro mayor verificado: " + (res.ledgerVerified() ? "SÍ" : "ALTERADO")
                            + "\nRoot SHA-256: " + res.bundleRootHash());
                    ok.showAndWait();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    Alert err = new Alert(Alert.AlertType.ERROR, "Error generando evidencia forense: " + ex.getMessage());
                    if (ownerStage != null) err.initOwner(ownerStage);
                    err.showAndWait();
                });
            }
        }, "kredia-creator-forensic-export");
        t.setDaemon(true);
        t.start();
    }

    private void verifyForensicBundleDialog() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Seleccionar Paquete de Evidencia Forense (.zip)");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Paquete de Evidencia (*.zip)", "*.zip"));
        File source = chooser.showOpenDialog(ownerStage);
        if (source == null) return;

        var res = ForensicEvidenceService.verifyEvidenceBundle(source.toPath());
        Alert alert = new Alert(res.valid() ? Alert.AlertType.INFORMATION : Alert.AlertType.ERROR);
        if (ownerStage != null) alert.initOwner(ownerStage);
        alert.setTitle("Verificación de Cadena de Custodia SHA-256");
        alert.setHeaderText(res.valid() ? "PAQUETE FORENSE ÍNTEGRO Y VERIFICADO" : "ALERTA: PAQUETE FORENSE ALTERADO O INVÁLIDO");
        alert.setContentText(res.summary() + (res.bundleRootHash().isBlank() ? "" : "\n\nRoot SHA-256:\n" + res.bundleRootHash()));
        alert.showAndWait();
    }

    private void showInfoFeedback(Label lbl, String text) {
        lbl.setText(text);
        lbl.setStyle("-fx-text-fill: #2563eb; -fx-background-color: #eff6ff; -fx-padding: 6 10; -fx-background-radius: 6;");
        lbl.setVisible(true);
        lbl.setManaged(true);
    }

    private void showFeedback(Label lbl, String text, boolean isError) {
        lbl.setText(text);
        lbl.setStyle(isError
                ? "-fx-text-fill: #dc2626; -fx-background-color: #fef2f2; -fx-padding: 6 10; -fx-background-radius: 6; -fx-font-weight: bold;"
                : "-fx-text-fill: #047857; -fx-background-color: #ecfdf5; -fx-padding: 6 10; -fx-background-radius: 6; -fx-font-weight: bold;");
        lbl.setVisible(true);
        lbl.setManaged(true);
    }
}
