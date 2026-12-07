package com.cartera.ui.views;

import com.cartera.infrastructure.licensing.OfficeLicensingService;
import com.cartera.infrastructure.security.AuthService;
import com.cartera.infrastructure.security.RememberedLoginStore;
import com.cartera.infrastructure.security.UserSession;
import com.cartera.infrastructure.security.UserSessionContext;
import com.cartera.ui.util.MotionUtil;
import com.cartera.ui.util.UiLabels;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Desktop;
import java.net.URI;
import java.util.function.Consumer;

/**
 * Pantalla de inicio de sesión con Identidad Propia de la Aplicación (Kredia).
 * Solicita Usuario y Contraseña, con ver/ocultar clave, recordar sesión cifrada local,
 * recuperación/solicitud por WhatsApp y acceso oculto de distribuidor (Ctrl+Shift+K o 5 clics en el logo).
 */
public class LoginView extends StackPane {

    private static final Logger LOG = LoggerFactory.getLogger(LoginView.class);
    private static final int SECRET_LOGO_CLICKS = 5;
    private static final long SECRET_CLICK_WINDOW_MS = 2_500L;

    private final AuthService authService;
    private final Consumer<UserSession> onLoginSuccess;
    private final RememberedLoginStore rememberedLoginStore = RememberedLoginStore.defaultStore();
    private OfficeLicensingService licensingService;
    private com.cartera.sync.application.DesktopCloudSyncService cloudSyncService;
    private CreatorSupportServices creatorSupportServices;

    private int logoTapCount = 0;
    private long lastLogoTapMs = 0L;
    private boolean passwordVisible = false;

    public void setOfficeLicensingService(OfficeLicensingService licensingService) {
        this.licensingService = licensingService;
        refreshDynamicData();
    }

    public void setCloudSyncService(com.cartera.sync.application.DesktopCloudSyncService cloudSyncService) {
        this.cloudSyncService = cloudSyncService;
    }

    public void setCreatorSupportServices(CreatorSupportServices creatorSupportServices) {
        this.creatorSupportServices = creatorSupportServices;
    }

    private final Label lblActiveOfficeBadge = new Label();
    private final Label lblMultiOfficeHint = new Label("Puedes ingresar con las credenciales de cualquier oficina registrada");
    private final Button btnMasterPanel = new Button("Panel Maestro — Todas las Oficinas");
    private final TextField txtUsername = new TextField();
    private final PasswordField txtPassword = new PasswordField();
    private final TextField txtPasswordVisible = new TextField();
    private final Button btnTogglePassword = new Button("Ver");
    private final CheckBox chkRemember = new CheckBox("Recordar contraseña en este equipo");
    private final Label lblError = new Label();
    private final Label lblSuccess = new Label();
    private final Button btnLogin = new Button("Ingresar");
    private VBox loginCard;

    public LoginView(AuthService authService, Consumer<UserSession> onLoginSuccess) {
        this.authService = authService;
        this.onLoginSuccess = onLoginSuccess;

        setStyle("-fx-background-color: #f3f7fa;");
        setAlignment(Pos.CENTER);
        setPadding(new Insets(24));

        buildUI();
        installSecretVendorShortcut();
        refreshDynamicData();
        loadRememberedCredentials();
    }

    private void buildUI() {
        VBox wrapper = new VBox(14);
        wrapper.setAlignment(Pos.CENTER);
        wrapper.setMaxWidth(360);

        // Identidad Propia de la Aplicación: Kredia
        VBox header = new VBox(4);
        header.setAlignment(Pos.CENTER);

        var wordmark = new javafx.scene.image.ImageView(getClass().getResource("/ui/kredia.png").toExternalForm());
        wordmark.setFitWidth(152);
        wordmark.setPreserveRatio(true);
        wordmark.setAccessibleText("Kredia");
        wordmark.setOnMouseClicked(e -> {
            long now = System.currentTimeMillis();
            if (now - lastLogoTapMs > SECRET_CLICK_WINDOW_MS) {
                logoTapCount = 0;
            }
            lastLogoTapMs = now;
            logoTapCount++;
            if (logoTapCount >= SECRET_LOGO_CLICKS) {
                logoTapCount = 0;
                openVendorPanel();
            }
        });

        Label subtitle = new Label("Sistema de Gestión de Cartera y Rutas");
        subtitle.setStyle("-fx-text-fill: #64748b; -fx-font-size: 12px; -fx-font-weight: bold;");

        lblActiveOfficeBadge.setVisible(false);
        lblActiveOfficeBadge.setManaged(false);
        lblActiveOfficeBadge.setStyle("-fx-background-color: #e6f7f5; -fx-text-fill: #0f766e; -fx-border-color: #99f6e4; -fx-border-radius: 12; -fx-background-radius: 12; -fx-padding: 3 10; -fx-font-size: 11px; -fx-font-weight: bold;");

        lblMultiOfficeHint.setVisible(false);
        lblMultiOfficeHint.setManaged(false);
        lblMultiOfficeHint.setStyle("-fx-text-fill: #64748b; -fx-font-size: 10.5px;");

        header.getChildren().addAll(wordmark, subtitle, lblActiveOfficeBadge, lblMultiOfficeHint);

        // Tarjeta Blanca: Usuario y Contraseña
        loginCard = new VBox(12);
        loginCard.setAlignment(Pos.CENTER_LEFT);
        loginCard.setPadding(new Insets(22));
        loginCard.setStyle("-fx-background-color: #ffffff; -fx-background-radius: 20; -fx-border-color: #e2e8f0; -fx-border-radius: 20; -fx-border-width: 1;");

        lblSuccess.setVisible(false);
        lblSuccess.setManaged(false);
        lblSuccess.setWrapText(true);
        lblSuccess.setMaxWidth(Double.MAX_VALUE);
        lblSuccess.setStyle("-fx-text-fill: #065f46; -fx-background-color: #ecfdf5; -fx-border-color: #a7f3d0; -fx-border-radius: 10; -fx-padding: 8 10; -fx-background-radius: 10; -fx-font-size: 11.5px; -fx-font-weight: bold;");

        lblError.setVisible(false);
        lblError.setManaged(false);
        lblError.setWrapText(true);
        lblError.setMaxWidth(Double.MAX_VALUE);
        lblError.setStyle("-fx-text-fill: #dc2626; -fx-background-color: #fef2f2; -fx-border-color: #fecaca; -fx-border-radius: 10; -fx-padding: 8 10; -fx-background-radius: 10; -fx-font-size: 12px; -fx-font-weight: bold;");

        Label lblUser = new Label("Usuario");
        lblUser.setStyle("-fx-text-fill: #334155; -fx-font-size: 12px; -fx-font-weight: bold;");
        txtUsername.setPromptText("Ingresa tu usuario");
        txtUsername.setMaxWidth(Double.MAX_VALUE);
        txtUsername.setStyle("-fx-background-color: #f8fafc; -fx-text-fill: #0f172a; -fx-prompt-text-fill: #94a3b8; -fx-border-color: #cbd5e1; -fx-border-radius: 12; -fx-background-radius: 12; -fx-padding: 10 12; -fx-font-size: 13.5px;");

        Label lblPass = new Label("Contraseña");
        lblPass.setStyle("-fx-text-fill: #334155; -fx-font-size: 12px; -fx-font-weight: bold;");

        String innerPassStyle = "-fx-background-color: transparent; -fx-text-fill: #0f172a; -fx-prompt-text-fill: #94a3b8; -fx-border-color: transparent; -fx-padding: 10 8 10 12; -fx-font-size: 13.5px;";
        txtPassword.setPromptText("Ingresa tu contraseña");
        txtPassword.setMaxWidth(Double.MAX_VALUE);
        txtPassword.setStyle(innerPassStyle);

        txtPasswordVisible.setPromptText("Ingresa tu contraseña");
        txtPasswordVisible.setMaxWidth(Double.MAX_VALUE);
        txtPasswordVisible.setStyle(innerPassStyle);
        txtPasswordVisible.setVisible(false);
        txtPasswordVisible.setManaged(false);
        txtPasswordVisible.textProperty().bindBidirectional(txtPassword.textProperty());

        StackPane passwordInputStack = new StackPane(txtPassword, txtPasswordVisible);
        HBox.setHgrow(passwordInputStack, Priority.ALWAYS);

        UiLabels.keepFullText(btnTogglePassword);
        btnTogglePassword.setFocusTraversable(false);
        btnTogglePassword.setStyle("-fx-background-color: transparent; -fx-text-fill: #64748b; -fx-font-size: 11.5px; -fx-font-weight: bold; -fx-padding: 6 10; -fx-cursor: hand;");
        btnTogglePassword.setOnAction(e -> togglePasswordVisibility());

        HBox passwordBox = new HBox(4, passwordInputStack, btnTogglePassword);
        passwordBox.setAlignment(Pos.CENTER_LEFT);
        passwordBox.setMaxWidth(Double.MAX_VALUE);
        passwordBox.setStyle("-fx-background-color: #f8fafc; -fx-border-color: #cbd5e1; -fx-border-radius: 12; -fx-background-radius: 12;");

        txtUsername.setOnAction(e -> focusPasswordField());
        txtPassword.setOnAction(e -> doLogin());
        txtPasswordVisible.setOnAction(e -> doLogin());

        chkRemember.setSelected(true);
        chkRemember.setStyle("-fx-text-fill: #475569; -fx-font-size: 12px; -fx-font-weight: 600; -fx-cursor: hand;");

        btnLogin.setMaxWidth(Double.MAX_VALUE);
        btnLogin.setMinHeight(42);
        btnLogin.setStyle("-fx-background-color: #0d9488; -fx-text-fill: white; -fx-font-size: 14px; -fx-font-weight: bold; -fx-padding: 10 20; -fx-background-radius: 12; -fx-cursor: hand;");
        btnLogin.setOnAction(e -> doLogin());
        MotionUtil.installTactileButton(btnLogin);

        loginCard.getChildren().addAll(lblSuccess, lblError, lblUser, txtUsername, lblPass, passwordBox, chkRemember, btnLogin);

        // Enlaces secundarios discretos (sin botón visible de distribuidor)
        Hyperlink lnkForgot = UiLabels.keepFullText(new Hyperlink("¿Olvidaste tu contraseña?"));
        lnkForgot.setStyle("-fx-text-fill: #475569; -fx-font-size: 12px; -fx-font-weight: bold; -fx-border-color: transparent; -fx-padding: 2 4;");
        lnkForgot.setOnAction(e -> showForgotPasswordHelp());

        Hyperlink lnkRequestAccess = UiLabels.keepFullText(new Hyperlink("¿Quieres Kredia para tu oficina? Solicitar acceso por WhatsApp"));
        lnkRequestAccess.setStyle("-fx-text-fill: #0f766e; -fx-font-size: 12px; -fx-font-weight: bold; -fx-border-color: transparent; -fx-padding: 2 4;");
        lnkRequestAccess.setWrapText(true);
        lnkRequestAccess.setOnAction(e -> openExternalWhatsApp(
                OfficeLicensingService.buildVendorAccessRequestUrl(),
                "Se abrió WhatsApp (" + OfficeLicensingService.VENDOR_WHATSAPP_DISPLAY + ") para solicitar acceso de oficina."
        ));

        VBox linksBox = new VBox(4, lnkForgot, lnkRequestAccess);
        linksBox.setAlignment(Pos.CENTER);

        UiLabels.keepFullText(btnMasterPanel);
        btnMasterPanel.setMaxWidth(Double.MAX_VALUE);
        btnMasterPanel.setVisible(false);
        btnMasterPanel.setManaged(false);
        btnMasterPanel.setStyle("-fx-background-color: #0f172a; -fx-text-fill: #f8fafc; -fx-font-size: 12.5px; -fx-font-weight: bold; -fx-padding: 9 16; -fx-background-radius: 12; -fx-cursor: hand;");
        btnMasterPanel.setOnAction(e -> openVendorPanel());
        MotionUtil.installTactileButton(btnMasterPanel);

        Label lblVersion = new Label("Kredia Desktop " + com.cartera.infrastructure.version.AppVersion.shortTag()
                + " (" + com.cartera.infrastructure.version.AppVersion.BUILD_DATE + ")");
        lblVersion.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 10.5px;");

        wrapper.getChildren().addAll(header, loginCard, btnMasterPanel, linksBox, lblVersion);
        getChildren().add(wrapper);
        UiLabels.ensureReadableButtons(this);
        MotionUtil.transitionView(wrapper);
    }

    private void installSecretVendorShortcut() {
        javafx.event.EventHandler<KeyEvent> shortcutHandler = event -> {
            if (event.isControlDown() && event.isShiftDown() && event.getCode() == KeyCode.K) {
                event.consume();
                openVendorPanel();
            }
        };
        addEventFilter(KeyEvent.KEY_PRESSED, shortcutHandler);
        sceneProperty().addListener((obs, oldScene, newScene) -> {
            if (oldScene != null) {
                oldScene.removeEventFilter(KeyEvent.KEY_PRESSED, shortcutHandler);
            }
            if (newScene != null) {
                newScene.addEventFilter(KeyEvent.KEY_PRESSED, shortcutHandler);
            }
        });
    }

    private void togglePasswordVisibility() {
        passwordVisible = !passwordVisible;
        txtPassword.setVisible(!passwordVisible);
        txtPassword.setManaged(!passwordVisible);
        txtPasswordVisible.setVisible(passwordVisible);
        txtPasswordVisible.setManaged(passwordVisible);
        btnTogglePassword.setText(passwordVisible ? "Ocultar" : "Ver");
        focusPasswordField();
    }

    private void focusPasswordField() {
        if (passwordVisible) {
            txtPasswordVisible.requestFocus();
            txtPasswordVisible.positionCaret(txtPasswordVisible.getText().length());
        } else {
            txtPassword.requestFocus();
            txtPassword.positionCaret(txtPassword.getText().length());
        }
    }

    private void loadRememberedCredentials() {
        rememberedLoginStore.load().ifPresent(creds -> {
            txtUsername.setText(creds.username());
            txtPassword.setText(creds.password());
            chkRemember.setSelected(true);
        });
    }

    private void openVendorPanel() {
        if (!isVisible() || getScene() == null) {
            return;
        }
        Stage st = (getScene().getWindow() instanceof Stage s) ? s : null;
        if (licensingService == null) {
            Alert a = new Alert(Alert.AlertType.WARNING, "El servicio comercial aún no está disponible. Reinicia la aplicación.", ButtonType.OK);
            a.setTitle("Panel Comercial");
            a.setHeaderText("Panel no disponible");
            if (st != null) a.initOwner(st);
            a.showAndWait();
            return;
        }
        try {
            new VendorLicensingDialog(st, licensingService, cloudSyncService, this::handleMasterOfficeEntered, creatorSupportServices).show();
            refreshDynamicData();
        } catch (Throwable ex) {
            LOG.error("Error abriendo Panel Comercial de Distribuidor", ex);
            Alert a = new Alert(Alert.AlertType.ERROR, "No se pudo abrir el panel de distribuidor: " + ex.getMessage(), ButtonType.OK);
            a.setTitle("Error");
            a.setHeaderText("Error al abrir Panel Comercial");
            if (st != null) a.initOwner(st);
            a.showAndWait();
        }
    }

    private void showForgotPasswordHelp() {
        Stage st = (getScene() != null && getScene().getWindow() instanceof Stage s) ? s : null;
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        if (st != null) alert.initOwner(st);
        alert.setTitle("Recuperación de contraseña");
        alert.setHeaderText("¿Olvidaste tu contraseña de Kredia?");
        alert.setContentText(
                "• Si eres cobrador de ruta: solicita el cambio de clave directamente a tu Administrador de oficina (él puede actualizarla al instante desde Configuración → Cobradores).\n\n"
                        + "• Si eres Administrador de oficina: escríbenos por WhatsApp al "
                        + OfficeLicensingService.VENDOR_WHATSAPP_DISPLAY
                        + " para verificar tu titularidad y restablecer tu acceso."
        );
        ButtonType btnWhatsApp = new ButtonType("Escribir por WhatsApp", ButtonBar.ButtonData.OK_DONE);
        ButtonType btnClose = new ButtonType("Cerrar", ButtonBar.ButtonData.CANCEL_CLOSE);
        alert.getButtonTypes().setAll(btnWhatsApp, btnClose);
        alert.showAndWait().ifPresent(chosen -> {
            if (chosen == btnWhatsApp) {
                openExternalWhatsApp(
                        OfficeLicensingService.buildVendorPasswordSupportUrl(txtUsername.getText()),
                        "Se abrió WhatsApp (" + OfficeLicensingService.VENDOR_WHATSAPP_DISPLAY + ") con soporte de acceso."
                );
            }
        });
    }

    private void openExternalWhatsApp(String url, String successMessage) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
                showSuccess(successMessage);
                return;
            }
        } catch (Exception ex) {
            LOG.warn("No se pudo abrir el navegador para WhatsApp: {}", ex.getMessage());
        }
        ClipboardContent cc = new ClipboardContent();
        cc.putString(OfficeLicensingService.VENDOR_WHATSAPP_DISPLAY);
        Clipboard.getSystemClipboard().setContent(cc);
        showSuccess("Número de WhatsApp copiado al portapapeles: " + OfficeLicensingService.VENDOR_WHATSAPP_DISPLAY);
    }

    private void handleMasterOfficeEntered(UserSession session) {
        if (session == null) {
            return;
        }
        UserSessionContext.setSelectedRouteId("ALL");
        lblError.setVisible(false);
        lblError.setManaged(false);
        refreshDynamicData();
        if (onLoginSuccess != null) {
            onLoginSuccess.accept(session);
        }
    }

    private void refreshDynamicData() {
        String comp = authService.getCompanyName();
        boolean isDistributor = licensingService != null && licensingService.isDistributorDeviceConfigured();
        btnMasterPanel.setVisible(isDistributor);
        btnMasterPanel.setManaged(isDistributor);

        boolean isConfigured = authService.isOfficeConfigured()
                && comp != null
                && !comp.trim().isEmpty()
                && !"SISTEMA CARTERA".equalsIgnoreCase(comp.trim())
                && !"Inversiones & Cobranzas La Excelencia".equalsIgnoreCase(comp.trim())
                && !"Mi Oficina de Crédito".equalsIgnoreCase(comp.trim());
        if (isConfigured) {
            lblActiveOfficeBadge.setText(isDistributor
                    ? ("Panel Maestro · Última oficina: " + comp.trim())
                    : ("Última oficina: " + comp.trim()));
            lblActiveOfficeBadge.setVisible(true);
            lblActiveOfficeBadge.setManaged(true);
            lblMultiOfficeHint.setVisible(true);
            lblMultiOfficeHint.setManaged(true);
        } else {
            lblActiveOfficeBadge.setVisible(false);
            lblActiveOfficeBadge.setManaged(false);
            lblMultiOfficeHint.setVisible(false);
            lblMultiOfficeHint.setManaged(false);
        }
    }

    private void doLogin() {
        if (btnLogin.isDisabled()) {
            return;
        }
        String username = txtUsername.getText();
        String password = txtPassword.getText();
        boolean remember = chkRemember.isSelected();

        if (username == null || username.trim().isEmpty() || password == null || password.isEmpty()) {
            showError("Ingresa tu usuario y contraseña.");
            return;
        }

        btnLogin.setDisable(true);
        txtUsername.setDisable(true);
        txtPassword.setDisable(true);
        txtPasswordVisible.setDisable(true);
        btnTogglePassword.setDisable(true);
        chkRemember.setDisable(true);
        btnLogin.setText("Ingresando...");
        lblError.setVisible(false);
        lblError.setManaged(false);

        Thread worker = new Thread(() -> {
            try {
                final boolean ok;
                final UserSession session;
                final String errMsg;

                if (cloudSyncService != null) {
                    var res = cloudSyncService.authenticateAndSync(username, password);
                    ok = res.ok();
                    session = res.session();
                    errMsg = res.message();
                } else {
                    var opt = authService.authenticate(username, password);
                    ok = opt.isPresent();
                    session = opt.orElse(null);
                    errMsg = "Usuario o contraseña incorrectos.";
                }

                javafx.application.Platform.runLater(() -> {
                    btnLogin.setDisable(false);
                    txtUsername.setDisable(false);
                    txtPassword.setDisable(false);
                    txtPasswordVisible.setDisable(false);
                    btnTogglePassword.setDisable(false);
                    chkRemember.setDisable(false);
                    btnLogin.setText("Ingresar");
                    if (ok && session != null) {
                        if (remember) {
                            rememberedLoginStore.save(username.trim(), password);
                        } else {
                            rememberedLoginStore.clear();
                        }
                        try {
                            if (session.isCollector()) {
                                String assignedRoute = authService.getActiveRoutes().stream()
                                        .filter(r -> r.getCollectorId() != null && session.userId().equalsIgnoreCase(r.getCollectorId()))
                                        .map(r -> r.getId())
                                        .findFirst()
                                        .orElse("NONE");
                                UserSessionContext.setSelectedRouteId(assignedRoute);
                            } else {
                                UserSessionContext.setSelectedRouteId("ALL");
                            }
                            lblError.setVisible(false);
                            lblError.setManaged(false);
                            if (onLoginSuccess != null) {
                                onLoginSuccess.accept(session);
                            }
                        } catch (Exception uiEx) {
                            LOG.error("Error inicializando panel tras login exitoso", uiEx);
                            showError("Sesión válida, pero ocurrió un error al cargar la oficina: "
                                    + (uiEx.getMessage() != null ? uiEx.getMessage() : "intenta nuevamente."));
                        }
                    } else {
                        showError(errMsg == null || errMsg.isBlank() ? "Usuario o contraseña incorrectos." : errMsg);
                        txtPassword.clear();
                        focusPasswordField();
                    }
                });
            } catch (Exception ex) {
                LOG.error("Error inesperado en autenticación de escritorio", ex);
                javafx.application.Platform.runLater(() -> {
                    btnLogin.setDisable(false);
                    txtUsername.setDisable(false);
                    txtPassword.setDisable(false);
                    txtPasswordVisible.setDisable(false);
                    btnTogglePassword.setDisable(false);
                    chkRemember.setDisable(false);
                    btnLogin.setText("Ingresar");
                    showError("No se pudo iniciar sesión. Intenta nuevamente.");
                });
            }
        }, "kredia-login-worker");
        worker.setDaemon(true);
        worker.start();
    }

    private void showError(String message) {
        lblSuccess.setVisible(false);
        lblSuccess.setManaged(false);
        lblError.setText(message);
        lblError.setVisible(true);
        lblError.setManaged(true);
        MotionUtil.shakeError(loginCard);
    }

    private void showSuccess(String message) {
        lblError.setVisible(false);
        lblError.setManaged(false);
        lblSuccess.setText(message);
        lblSuccess.setVisible(true);
        lblSuccess.setManaged(true);
    }

    public void reset() {
        refreshDynamicData();
        logoTapCount = 0;
        if (passwordVisible) {
            togglePasswordVisibility();
        }
        lblError.setVisible(false);
        lblError.setManaged(false);
        lblSuccess.setVisible(false);
        lblSuccess.setManaged(false);
        var remembered = rememberedLoginStore.load();
        if (remembered.isPresent()) {
            txtUsername.setText(remembered.get().username());
            txtPassword.setText(remembered.get().password());
            chkRemember.setSelected(true);
            btnLogin.requestFocus();
        } else {
            txtUsername.clear();
            txtPassword.clear();
            chkRemember.setSelected(false);
            txtUsername.requestFocus();
        }
    }
}
