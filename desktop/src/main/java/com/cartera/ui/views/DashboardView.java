package com.cartera.ui.views;

import com.cartera.collections.application.TodayCollectionsService;
import com.cartera.collections.application.TodayCollectionsService.CollectionItem;
import com.cartera.collections.application.TodayCollectionsService.CollectionPeriod;
import com.cartera.infrastructure.persistence.entity.AppUserEntity;
import com.cartera.infrastructure.persistence.entity.RouteEntity;
import com.cartera.infrastructure.persistence.entity.SystemSettingEntity;
import com.cartera.infrastructure.persistence.repository.AppUserRepository;
import com.cartera.infrastructure.persistence.repository.CustomerRepository;
import com.cartera.infrastructure.persistence.repository.RouteRepository;
import com.cartera.infrastructure.persistence.repository.SystemSettingRepository;
import com.cartera.infrastructure.security.UserSession;
import com.cartera.infrastructure.security.UserSessionContext;
import com.cartera.ui.util.UiLabels;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Vista de Dashboard y Resumen Ejecutivo de Rutas para la Administración Central.
 * Diseño Clean Fintech Minimalista:
 * - Tarjeta Hero con métrica consolidada y barra de progreso de recaudo.
 * - Pilares financieros (Base en Caja, Cartera en Calle, Patrimonio Administrativo, Mora).
 * - Panel Comparativo Multi-Ruta con progreso individual y salto directo de supervisión.
 * - Acciones rápidas operativas de un solo clic.
 */
public class DashboardView extends VBox {
    private static final NumberFormat CURRENCY = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-CO"));
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM 'de' yyyy", Locale.forLanguageTag("es-CO"));

    static {
        CURRENCY.setMaximumFractionDigits(0);
    }

    public record RouteRowItem(
            String routeId,
            String routeName,
            String collectorName,
            BigDecimal collectedToday,
            BigDecimal targetToday,
            double progressRatio,
            int paidCount,
            int totalCount,
            BigDecimal activeDebt,
            BigDecimal overdueAmount
    ) {}

    private final TodayCollectionsService collectionsService;
    private final RouteRepository routeRepository;
    private final AppUserRepository userRepository;
    private final Consumer<String> onNavigate;
    private final Consumer<String> onSelectRoute;
    private SystemSettingRepository settingRepository;
    private CustomerRepository customerRepository;

    private static final String KEY_PRIVACY_MODE = "ui.privacy_mode";
    private static final String KEY_WELCOME_DISMISSED = "onboarding.welcome_banner.dismissed";
    private boolean privacyMode = false;
    private boolean welcomeDismissedLocal = false;
    private final VBox welcomeBannerContainer = new VBox(8);
    private final ComboBox<CollectionPeriod> cmbPeriod = new ComboBox<>();
    private final Button btnPrivacyToggle = new Button("Ocultar montos");

    public void setCustomerRepository(CustomerRepository customerRepository) {
        this.customerRepository = customerRepository;
    }

    public void setSettingRepository(SystemSettingRepository settingRepository) {
        this.settingRepository = settingRepository;
        if (settingRepository != null) {
            this.privacyMode = settingRepository.findById(KEY_PRIVACY_MODE)
                    .map(s -> "true".equalsIgnoreCase(s.getSettingValue()))
                    .orElse(false);
            this.welcomeDismissedLocal = settingRepository.findById(KEY_WELCOME_DISMISSED)
                    .map(s -> "true".equalsIgnoreCase(s.getSettingValue()))
                    .orElse(false);
            updatePrivacyButtonAppearance();
        }
    }

    private String formatMoney(BigDecimal value) {
        if (privacyMode) {
            return "$ •••••••";
        }
        return CURRENCY.format(value != null ? value : BigDecimal.ZERO);
    }

    private void updatePrivacyButtonAppearance() {
        if (privacyMode) {
            btnPrivacyToggle.setText("Mostrar montos");
            btnPrivacyToggle.setStyle("-fx-background-color: #0f172a; -fx-text-fill: #f8fafc; -fx-border-color: #0f172a; -fx-border-radius: 8; -fx-background-radius: 8; -fx-font-size: 11.5px; -fx-font-weight: bold; -fx-padding: 6 12; -fx-cursor: hand;");
        } else {
            btnPrivacyToggle.setText("Ocultar montos");
            btnPrivacyToggle.setStyle("-fx-background-color: #ffffff; -fx-text-fill: #334155; -fx-border-color: #cbd5e1; -fx-border-radius: 8; -fx-background-radius: 8; -fx-font-size: 11.5px; -fx-font-weight: bold; -fx-padding: 6 12; -fx-cursor: hand;");
        }
    }

    // Métricas Hero
    private final Label lblCollectedHero = new Label("$ 0");
    private final Label lblTargetHero = new Label("Meta: $ 0");
    private final Label lblPendingCountHero = new Label("0 / 0 Cobrados");
    private final Label lblProgressPct = new Label("0% completado");
    private final ProgressBar progressBar = new ProgressBar(0.0);

    // Pilares Financieros
    private final Label lblDigital = new Label("$ 0");
    private final Label lblCash = new Label("$ 0");
    private final Label lblCashPaperworkSub = new Label("");
    private final Label lblActiveDebt = new Label("$ 0");
    private final Label lblAdministrative = new Label("$ 0");
    private final Label lblOverdue = new Label("$ 0");
    private final Label lblOverdueSub = new Label("Sin clientes en mora");

    // Tabla Comparativa Multi-Ruta
    private final ObservableList<RouteRowItem> routeRows = FXCollections.observableArrayList();
    private final TableView<RouteRowItem> multiRouteTable = new TableView<>();

    // Contenedor de Alertas Operativas Accionables
    private final VBox alertsContainer = new VBox(10);

    public DashboardView(TodayCollectionsService collectionsService, Runnable onGoToCollections) {
        this(collectionsService, null, null, dest -> {
            if (onGoToCollections != null) onGoToCollections.run();
        }, null);
    }

    public DashboardView(TodayCollectionsService collectionsService, Consumer<String> onNavigate) {
        this(collectionsService, null, null, onNavigate, null);
    }

    public DashboardView(
            TodayCollectionsService collectionsService,
            RouteRepository routeRepository,
            AppUserRepository userRepository,
            Consumer<String> onNavigate,
            Consumer<String> onSelectRoute
    ) {
        this.collectionsService = collectionsService;
        this.routeRepository = routeRepository;
        this.userRepository = userRepository;
        this.onNavigate = onNavigate;
        this.onSelectRoute = onSelectRoute;

        setSpacing(0);
        setStyle("-fx-background-color: #f8fafc;");

        buildView();
    }

    private Label lblDate;
    private Label heroTitle;
    private HBox pastSessionBanner;
    private Label lblPastSessionMsg;

    private void buildView() {
        VBox contentBox = new VBox(20);
        contentBox.setPadding(new Insets(24, 28, 28, 28));

        // 0. Aviso ámbar si hay una jornada anterior con movimientos sin liquidar (Spec 026)
        pastSessionBanner = new HBox(12);
        pastSessionBanner.setAlignment(Pos.CENTER_LEFT);
        pastSessionBanner.setStyle("-fx-background-color: #fffbeb; -fx-border-color: #fcd34d; -fx-border-radius: 10; -fx-background-radius: 10; -fx-padding: 10 14;");
        lblPastSessionMsg = new Label("");
        lblPastSessionMsg.setWrapText(true);
        lblPastSessionMsg.setStyle("-fx-text-fill: #92400e; -fx-font-size: 12px; -fx-font-weight: bold;");
        HBox.setHgrow(lblPastSessionMsg, Priority.ALWAYS);
        Button btnGoSettlePast = UiLabels.keepFullText(new Button("Ir a Liquidar"));
        btnGoSettlePast.setStyle("-fx-background-color: #d97706; -fx-text-fill: white; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 6 12; -fx-background-radius: 8; -fx-cursor: hand;");
        btnGoSettlePast.setOnAction(e -> {
            if (onNavigate != null) onNavigate.accept("Liquidación Diaria");
        });
        pastSessionBanner.getChildren().addAll(lblPastSessionMsg, btnGoSettlePast);
        pastSessionBanner.setVisible(false);
        pastSessionBanner.setManaged(false);

        // 1. Header con fecha ejecutiva + Filtro de Período + Modo Privacidad
        HBox headerRow = new HBox(12);
        headerRow.setAlignment(Pos.CENTER_LEFT);

        VBox headerBox = new VBox(2);
        Label title = new Label("Centro de Control y Supervisión");
        title.getStyleClass().add("section-title");

        String formattedDate = LocalDate.now().format(DATE_FORMATTER);
        formattedDate = formattedDate.substring(0, 1).toUpperCase() + formattedDate.substring(1);
        lblDate = new Label(formattedDate + " • Consolidado Administrativo de Operación");
        lblDate.setStyle("-fx-text-fill: #64748b; -fx-font-size: 13px;");
        lblDate.setWrapText(true);
        headerBox.getChildren().addAll(title, lblDate);
        HBox.setHgrow(headerBox, Priority.ALWAYS);

        Label lblPeriod = UiLabels.keepFullText(new Label("Período:"));
        lblPeriod.setStyle("-fx-text-fill: #475569; -fx-font-size: 11.5px; -fx-font-weight: bold;");
        cmbPeriod.getItems().setAll(CollectionPeriod.values());
        cmbPeriod.setValue(CollectionPeriod.TODAY);
        cmbPeriod.getStyleClass().add("search-field");
        cmbPeriod.setPrefWidth(145);
        cmbPeriod.setMinWidth(130);
        cmbPeriod.setOnAction(e -> refresh());

        UiLabels.keepFullText(btnPrivacyToggle);
        updatePrivacyButtonAppearance();
        btnPrivacyToggle.setTooltip(new Tooltip("Oculta o muestra los montos del panel cuando hay terceros mirando la pantalla"));
        btnPrivacyToggle.setOnAction(e -> {
            privacyMode = !privacyMode;
            updatePrivacyButtonAppearance();
            if (settingRepository != null) {
                try {
                    settingRepository.save(new SystemSettingEntity(
                            KEY_PRIVACY_MODE,
                            String.valueOf(privacyMode),
                            java.time.Instant.now().toString()
                    ));
                } catch (Exception ignored) {}
            }
            refresh();
        });

        headerRow.getChildren().addAll(headerBox, lblPeriod, cmbPeriod, btnPrivacyToggle);

        // 2. Tarjeta Bento Hero (Recaudo del Día & Avance)
        HBox heroCard = new HBox(28);
        heroCard.getStyleClass().add("hero-card");
        heroCard.setAlignment(Pos.CENTER_LEFT);

        VBox heroLeft = new VBox(6);
        HBox.setHgrow(heroLeft, Priority.ALWAYS);

        heroTitle = new Label("COBRADO HOY (CONSOLIDADO)");
        heroTitle.getStyleClass().add("hero-title");

        lblCollectedHero.getStyleClass().add("hero-value");

        progressBar.setMaxWidth(Double.MAX_VALUE);
        progressBar.setPrefHeight(9);

        HBox progressInfo = new HBox(12);
        progressInfo.setAlignment(Pos.CENTER_LEFT);
        lblProgressPct.setStyle("-fx-text-fill: #34d399; -fx-font-size: 12px; -fx-font-weight: bold;");
        Label sep = new Label("•");
        sep.setStyle("-fx-text-fill: #64748b;");
        Label lblHint = new Label("Avance global de cobranza en la jornada");
        lblHint.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 11px;");
        progressInfo.getChildren().addAll(lblProgressPct, sep, lblHint);

        heroLeft.getChildren().addAll(heroTitle, lblCollectedHero, progressBar, progressInfo);

        VBox heroRight = new VBox(10);
        heroRight.setAlignment(Pos.CENTER_RIGHT);
        heroRight.setMinWidth(220);

        lblPendingCountHero.getStyleClass().add("hero-pill");
        lblTargetHero.getStyleClass().add("hero-pill");

        heroRight.getChildren().addAll(lblPendingCountHero, lblTargetHero);

        heroCard.getChildren().addAll(heroLeft, heroRight);

        // Financial balances wrap naturally at narrower desktop window sizes.
        TilePane pillars = new TilePane(14, 14);
        pillars.setPrefColumns(3);
        pillars.setPrefTileWidth(230);
        VBox cashCard = createMetricCard("BASE EN CAJA", lblCash, "metric-value-green", "Efectivo físico operativo");
        lblCashPaperworkSub.setStyle("-fx-text-fill: #7c3aed; -fx-font-size: 11px; -fx-font-weight: bold;");
        lblCashPaperworkSub.setVisible(false);
        lblCashPaperworkSub.setManaged(false);
        cashCard.getChildren().add(lblCashPaperworkSub);

        VBox overdueCard = createMetricCard("CARTERA EN MORA", lblOverdue, "metric-value-red", "");
        overdueCard.getChildren().remove(overdueCard.getChildren().size() - 1);
        lblOverdueSub.setWrapText(true);
        lblOverdueSub.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 11px;");
        overdueCard.getChildren().add(lblOverdueSub);

        pillars.getChildren().addAll(
                cashCard,
                createMetricCard("FONDOS DIGITALES", lblDigital, "metric-value-green", "Nequi y transferencias"),
                createMetricCard("CARTERA EN CALLE", lblActiveDebt, "metric-value", "Saldo capital en deuda"),
                createMetricCard("PATRIMONIO DE RUTA", lblAdministrative, "metric-value", "Cartera + Efectivo base + Digital"),
                overdueCard
        );

        // 4. Panel Comparativo Multi-Ruta (Supervisión Gerencial de Rutas)
        VBox multiRouteCard = buildMultiRouteSection();

        // 5. Bento Actions: Acciones Operativas Inmediatas
        Label lblActionsTitle = new Label("GESTIÓN Y SUPERVISIÓN RÁPIDA");
        lblActionsTitle.setStyle("-fx-text-fill: #64748b; -fx-font-size: 11px; -fx-font-weight: bold; -fx-letter-spacing: 0.5px; -fx-padding: 4 0 0 2;");

        HBox actionCards = new HBox(14);
        actionCards.getChildren().addAll(
                createActionCard("01", "Supervisión de Cobros", "Monitorear cobros de la ruta y registrar abonos", () -> navigate("Cobros y Rutas")),
                createActionCard("02", "Clientes de la Red", "Fichas de clientes, historiales y nuevos préstamos", () -> navigate("Clientes")),
                createActionCard("03", "Liquidación y Arqueo", "Cierre contable de jornada y cuadre de efectivo", () -> navigate("Liquidación Diaria")),
                createActionCard("04", "Patrimonio & Caja", "Movimientos de capital y flujo de efectivo", () -> navigate("Administrativo"))
        );

        welcomeBannerContainer.setVisible(false);
        welcomeBannerContainer.setManaged(false);
        contentBox.getChildren().addAll(headerRow, pastSessionBanner, welcomeBannerContainer, heroCard, alertsContainer, pillars, multiRouteCard, lblActionsTitle, actionCards);

        ScrollPane scrollPane = new ScrollPane(contentBox);
        scrollPane.setFitToWidth(true);
        scrollPane.setStyle("-fx-background: transparent; -fx-background-color: transparent;");
        VBox.setVgrow(scrollPane, Priority.ALWAYS);

        getChildren().add(scrollPane);
    }

    @SuppressWarnings("unchecked")
    private VBox buildMultiRouteSection() {
        VBox card = new VBox(12);
        card.getStyleClass().add("table-card");
        card.setPadding(new Insets(16, 18, 16, 18));

        HBox top = new HBox(8);
        top.setAlignment(Pos.CENTER_LEFT);

        VBox titleBox = new VBox(2);
        Label title = new Label("Supervisión Comparativa Multi-Ruta");
        title.setStyle("-fx-text-fill: #0f172a; -fx-font-size: 14px; -fx-font-weight: bold;");
        Label subtitle = new Label("Monitoreo en tiempo real del avance y cobros por cada ruta de cobranza");
        subtitle.setStyle("-fx-text-fill: #64748b; -fx-font-size: 11px;");
        titleBox.getChildren().addAll(title, subtitle);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Label lblBadge = new Label("● Red Central");
        lblBadge.setStyle("-fx-background-color: #eff6ff; -fx-text-fill: #2563eb; -fx-padding: 4 10; -fx-background-radius: 6; -fx-font-size: 11px; -fx-font-weight: bold;");

        top.getChildren().addAll(titleBox, spacer, lblBadge);

        multiRouteTable.setPrefHeight(180);
        multiRouteTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);

        VBox emptyBox = new VBox(6);
        emptyBox.setAlignment(Pos.CENTER);
        emptyBox.setPadding(new Insets(24));
        Label emptyTitle = new Label("No hay rutas registradas");
        emptyTitle.setStyle("-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: #334155;");
        Label emptyHint = new Label("Configure rutas operativas desde el módulo de Configuración.");
        emptyHint.setStyle("-fx-font-size: 11px; -fx-text-fill: #94a3b8;");
        emptyBox.getChildren().addAll(emptyTitle, emptyHint);
        multiRouteTable.setPlaceholder(emptyBox);

        TableColumn<RouteRowItem, RouteRowItem> colRoute = new TableColumn<>("RUTA");
        colRoute.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue()));
        colRoute.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(RouteRowItem item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                } else {
                    HBox box = new HBox(6);
                    box.setAlignment(Pos.CENTER_LEFT);
                    Label nameLbl = new Label(item.routeName());
                    nameLbl.setStyle("-fx-font-weight: bold; -fx-text-fill: #0f172a;");
                    Label idBadge = new Label(item.routeId());
                    idBadge.setStyle("-fx-background-color: #f1f5f9; -fx-text-fill: #64748b; -fx-padding: 1 5; -fx-background-radius: 4; -fx-font-size: 10px;");
                    box.getChildren().addAll(nameLbl, idBadge);
                    setGraphic(box);
                }
            }
        });
        colRoute.setPrefWidth(160);

        TableColumn<RouteRowItem, String> colCollector = new TableColumn<>("COBRADOR ASIGNADO");
        colCollector.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().collectorName()));
        colCollector.setPrefWidth(140);

        TableColumn<RouteRowItem, String> colTarget = new TableColumn<>("META HOY");
        colTarget.setCellValueFactory(d -> new SimpleStringProperty(formatMoney(d.getValue().targetToday())));
        colTarget.setPrefWidth(110);

        TableColumn<RouteRowItem, String> colCollected = new TableColumn<>("COBRADO");
        colCollected.setCellValueFactory(d -> new SimpleStringProperty(formatMoney(d.getValue().collectedToday())));
        colCollected.setStyle("-fx-font-weight: bold; -fx-text-fill: #059669;");
        colCollected.setPrefWidth(110);

        TableColumn<RouteRowItem, RouteRowItem> colProgress = new TableColumn<>("AVANCE");
        colProgress.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue()));
        colProgress.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(RouteRowItem item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                } else {
                    VBox box = new VBox(2);
                    box.setAlignment(Pos.CENTER_LEFT);
                    ProgressBar pb = new ProgressBar(item.progressRatio());
                    pb.setMaxWidth(Double.MAX_VALUE);
                    pb.setPrefHeight(6);
                    int pct = (int) Math.round(item.progressRatio() * 100);
                    Label pctLbl = new Label(pct + "% (" + item.paidCount() + "/" + item.totalCount() + ")");
                    pctLbl.setStyle("-fx-font-size: 10px; -fx-font-weight: bold; -fx-text-fill: "
                            + (pct >= 80 ? "#059669" : (pct >= 40 ? "#2563eb" : "#d97706")) + ";");
                    box.getChildren().addAll(pb, pctLbl);
                    setGraphic(box);
                }
            }
        });
        colProgress.setPrefWidth(140);

        TableColumn<RouteRowItem, String> colActiveDebt = new TableColumn<>("CARTERA EN CALLE");
        colActiveDebt.setCellValueFactory(d -> new SimpleStringProperty(formatMoney(d.getValue().activeDebt())));
        colActiveDebt.setPrefWidth(120);

        TableColumn<RouteRowItem, RouteRowItem> colAction = new TableColumn<>("SUPERVISIÓN");
        colAction.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue()));
        colAction.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(RouteRowItem item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                } else {
                    Button btn = UiLabels.keepFullText(new Button("Supervisar"));
                    btn.setStyle("-fx-background-color: #eff6ff; -fx-text-fill: #2563eb; -fx-border-color: #bfdbfe; -fx-border-radius: 6; -fx-background-radius: 6; -fx-font-size: 11px; -fx-padding: 3 8; -fx-cursor: hand; -fx-font-weight: bold;");
                    btn.setOnAction(e -> {
                        if (onSelectRoute != null) {
                            onSelectRoute.accept(item.routeId());
                        }
                        navigate("Cobros y Rutas");
                    });
                    setGraphic(btn);
                }
            }
        });
        colAction.setMinWidth(105);
        colAction.setPrefWidth(115);

        multiRouteTable.getColumns().addAll(colRoute, colCollector, colTarget, colCollected, colProgress, colActiveDebt, colAction);
        multiRouteTable.setItems(routeRows);

        card.getChildren().addAll(top, multiRouteTable);
        return card;
    }

    private void navigate(String destination) {
        if (onNavigate != null) {
            onNavigate.accept(destination);
        }
    }

    private VBox createMetricCard(String label, Label valueLabel, String valueStyleClass, String subtext) {
        VBox card = new VBox(6);
        card.getStyleClass().add("metric-card");
        card.setMinWidth(0);
        HBox.setHgrow(card, Priority.ALWAYS);

        Label lbl = new Label(label);
        lbl.setWrapText(true);
        lbl.setStyle("-fx-font-size: 11px; -fx-font-weight: bold; -fx-text-fill: #64748b; -fx-letter-spacing: 0.3px;");

        valueLabel.getStyleClass().add(valueStyleClass);
        valueLabel.setStyle("-fx-font-size: 20px; -fx-font-weight: bold;");

        Label lblSub = new Label(subtext);
        lblSub.setWrapText(true);
        lblSub.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 11px;");

        card.getChildren().addAll(lbl, valueLabel, lblSub);
        return card;
    }

    private VBox createActionCard(String icon, String title, String subtitle, Runnable action) {
        VBox card = new VBox(6);
        card.getStyleClass().add("quick-action-card");
        HBox.setHgrow(card, Priority.ALWAYS);

        HBox topRow = new HBox(8);
        topRow.setAlignment(Pos.CENTER_LEFT);

        Label iconLbl = new Label(icon);
        iconLbl.setStyle("-fx-font-size: 18px;");

        Label titleLbl = new Label(title);
        titleLbl.getStyleClass().add("quick-action-title");

        topRow.getChildren().addAll(iconLbl, titleLbl);

        Label subLbl = new Label(subtitle);
        subLbl.getStyleClass().add("quick-action-subtitle");
        subLbl.setWrapText(true);

        card.getChildren().addAll(topRow, subLbl);
        card.setOnMouseClicked(e -> {
            if (action != null) action.run();
        });
        return card;
    }

    public void refresh() {
        String selectedRoute = com.cartera.infrastructure.security.UserSessionContext.getSelectedRouteId();
        boolean isAllRoutes = selectedRoute == null || "ALL".equalsIgnoreCase(selectedRoute);
        LocalDate calendarToday = LocalDate.now();
        var m = isAllRoutes
                ? collectionsService.getConsolidatedActiveMetrics()
                : collectionsService.getDailyMetricsForRoute(
                        collectionsService.resolveActiveOperatingDate(selectedRoute), selectedRoute);
        LocalDate operatingDate = m.operatingDate() != null
                ? m.operatingDate()
                : collectionsService.resolveActiveOperatingDate(selectedRoute);
        List<CollectionItem> items = isAllRoutes
                ? collectionsService.getConsolidatedActiveCollectionItems()
                : collectionsService.getTodayCollectionItemsForRoute(operatingDate, selectedRoute);

        // 1. Cálculos de meta y porcentaje (paridad exacta con Móvil: expectedDailyGoal = cuotas hoy + mora)
        BigDecimal collected = m.collectedToday() != null ? m.collectedToday() : BigDecimal.ZERO;
        BigDecimal fallbackExpected = BigDecimal.ZERO;
        int paidCount = 0;
        int actionableCount = 0;

        for (var item : items) {
            if (item.statusText() != null
                    && (item.statusText().contains("PRÓXIMA CUOTA") || "AL DÍA".equalsIgnoreCase(item.statusText()))) {
                continue;
            }
            actionableCount++;
            fallbackExpected = fallbackExpected.add(item.installmentAmount() != null ? item.installmentAmount() : BigDecimal.ZERO);
            if (item.isPaidToday()) {
                paidCount++;
            }
        }

        if (actionableCount == 0 && !items.isEmpty()) {
            actionableCount = items.size();
        }

        BigDecimal expectedToday = m.expectedDailyGoal() != null
                ? m.expectedDailyGoal()
                : BigDecimal.ZERO;

        double progressRatio = 0.0;
        if (expectedToday.compareTo(BigDecimal.ZERO) > 0) {
            progressRatio = collected.divide(expectedToday, 4, RoundingMode.HALF_UP).doubleValue();
            progressRatio = Math.min(1.0, Math.max(0.0, progressRatio));
        } else if (actionableCount > 0) {
            progressRatio = (double) paidCount / actionableCount;
        }

        // 2. Asignar valores (respetando período seleccionado y modo privacidad)
        CollectionPeriod period = cmbPeriod.getValue() != null ? cmbPeriod.getValue() : CollectionPeriod.TODAY;
        BigDecimal heroCollected = (period == CollectionPeriod.TODAY)
                ? collected
                : collectionsService.getCollectedAmountForPeriod(period, operatingDate, selectedRoute);

        lblCollectedHero.setText(formatMoney(heroCollected));
        progressBar.setProgress(progressRatio);

        int pctInt = (int) Math.round(progressRatio * 100);
        lblProgressPct.setText(pctInt + "% de la meta alcanzada");

        lblPendingCountHero.setText("Cobrados: " + paidCount + " / " + actionableCount + " clientes");
        lblTargetHero.setText("Meta esperada: " + formatMoney(expectedToday));

        String routeScopeName = "CONSOLIDADO";
        if (!isAllRoutes && routeRepository != null) {
            routeScopeName = routeRepository.findById(selectedRoute).map(RouteEntity::getName).orElse(selectedRoute);
        }
        String liveDate = operatingDate.format(DATE_FORMATTER);
        liveDate = liveDate.substring(0, 1).toUpperCase() + liveDate.substring(1);
        if (lblDate != null) {
            String openNotice = operatingDate.isBefore(calendarToday)
                    ? " • Jornada abierta (pendiente de liquidación)"
                    : operatingDate.isAfter(calendarToday)
                            ? " • Próxima jornada hábil"
                            : "";
            lblDate.setText(liveDate + " • "
                    + (isAllRoutes ? "Consolidado Administrativo de Operación" : "Ruta Activa: " + routeScopeName)
                    + openNotice);
        }
        if (pastSessionBanner != null && lblPastSessionMsg != null) {
            boolean pastOpen = operatingDate.isBefore(calendarToday);
            if (pastOpen) {
                lblPastSessionMsg.setText("Jornada pendiente del " + operatingDate
                        + " sin liquidar. Liquida este día antes de registrar cobros de hoy ("
                        + calendarToday + ") para evitar desfases de fecha.");
            }
            pastSessionBanner.setVisible(pastOpen);
            pastSessionBanner.setManaged(pastOpen);
        }
        if (heroTitle != null) {
            String periodLabel = period.label().toUpperCase(Locale.ROOT);
            heroTitle.setText("COBRADO " + periodLabel + " (" + routeScopeName.toUpperCase() + ")");
        }

        lblAdministrative.setText(formatMoney(m.totalAdministrativeCapital()));
        lblActiveDebt.setText(formatMoney(m.totalActiveDebt()));
        // Base física total en oficina = Efectivo base operativo + Papelería disponible en caja (Spec 008)
        lblCash.setText(formatMoney(m.totalPhysicalCashInBox()));
        BigDecimal paperworkBalance = m.paperworkBalance() != null ? m.paperworkBalance() : BigDecimal.ZERO;
        if (paperworkBalance.compareTo(BigDecimal.ZERO) > 0) {
            lblCashPaperworkSub.setText("Efectivo base: " + formatMoney(m.cashBalance())
                    + " · Papelería: " + formatMoney(paperworkBalance) + " (no suma al Administrativo)");
            lblCashPaperworkSub.setVisible(true);
            lblCashPaperworkSub.setManaged(true);
        } else {
            lblCashPaperworkSub.setText("");
            lblCashPaperworkSub.setVisible(false);
            lblCashPaperworkSub.setManaged(false);
        }
        lblDigital.setText(formatMoney(m.digitalBalance()));
        lblOverdue.setText(formatMoney(m.overdueAmount()));
        int overdueCustomers = m.overdueCustomersCount();
        lblOverdueSub.setText(overdueCustomers > 0
                ? overdueCustomers + " cliente(s) en mora"
                : "Sin clientes en mora");

        // 2a. Banner opcional de bienvenida para oficinas recién creadas (solo ADMIN, 0 clientes, descartable)
        refreshWelcomeBanner();

        // 2b. Alertas Operativas Accionables
        alertsContainer.getChildren().clear();
        BigDecimal overdue = m.overdueAmount() != null ? m.overdueAmount() : BigDecimal.ZERO;
        int remainingToCollect = Math.max(0, actionableCount - paidCount);

        if (overdue.compareTo(BigDecimal.ZERO) > 0) {
            HBox alertMora = new HBox(12);
            alertMora.getStyleClass().add("alert-card-danger");
            alertMora.setAlignment(Pos.CENTER_LEFT);

            VBox textCol = new VBox(2);
            HBox.setHgrow(textCol, Priority.ALWAYS);
            Label title = new Label("Cartera en Mora Detectada (" + formatMoney(overdue) + ")");
            title.getStyleClass().add("alert-title");
            title.setStyle("-fx-text-fill: #DC2626; -fx-font-weight: bold;");
            Label desc = new Label(overdueCustomers > 0
                    ? overdueCustomers + " cliente(s) con cuotas vencidas que requieren gestión o cobro prioritario en las rutas."
                    : "Existen cuotas vencidas que requieren gestión o cobro prioritario en las rutas.");
            desc.getStyleClass().add("alert-desc");
            desc.setWrapText(true);
            textCol.getChildren().addAll(title, desc);

            Button btnAction = UiLabels.keepFullText(new Button("Ver Cobros y Rutas →"));
            btnAction.setStyle("-fx-background-color: #DC2626; -fx-text-fill: white; -fx-font-weight: bold; -fx-font-size: 11px; -fx-background-radius: 6; -fx-padding: 6 12; -fx-cursor: hand;");
            btnAction.setOnAction(e -> navigate("Cobros y Rutas"));

            alertMora.getChildren().addAll(textCol, btnAction);
            alertsContainer.getChildren().add(alertMora);
        }

        if (remainingToCollect > 0 && paidCount > 0) {
            HBox alertProgress = new HBox(12);
            alertProgress.getStyleClass().add("alert-card-warning");
            alertProgress.setAlignment(Pos.CENTER_LEFT);

            VBox textCol = new VBox(2);
            HBox.setHgrow(textCol, Priority.ALWAYS);
            Label title = new Label("Cobranza del Día en Curso");
            title.getStyleClass().add("alert-title");
            title.setStyle("-fx-text-fill: #D97706; -fx-font-weight: bold;");
            Label desc = new Label("Faltan " + remainingToCollect + " clientes por gestionar en la jornada activa.");
            desc.getStyleClass().add("alert-desc");
            desc.setWrapText(true);
            textCol.getChildren().addAll(title, desc);

            Button btnAction = UiLabels.keepFullText(new Button("Supervisar Ruta →"));
            btnAction.setStyle("-fx-background-color: #D97706; -fx-text-fill: white; -fx-font-weight: bold; -fx-font-size: 11px; -fx-background-radius: 6; -fx-padding: 6 12; -fx-cursor: hand;");
            btnAction.setOnAction(e -> navigate("Cobros y Rutas"));

            alertProgress.getChildren().addAll(textCol, btnAction);
            alertsContainer.getChildren().add(alertProgress);
        }

        // 3. Cargar comparativo Multi-Ruta (cada ruta sobre su propia jornada operativa activa)
        if (routeRepository != null) {
            List<RouteEntity> allRoutes = routeRepository.findAll().stream()
                    .filter(r -> r.getActive() == null || r.getActive() == 1)
                    .toList();
            Map<String, String> userNames = (userRepository != null)
                    ? userRepository.findAll().stream().collect(Collectors.toMap(AppUserEntity::getId, u -> u.getFullName() != null ? u.getFullName() : u.getUsername(), (a, b) -> a))
                    : Map.of();

            List<RouteRowItem> rows = new ArrayList<>();
            for (RouteEntity r : allRoutes) {
                LocalDate routeOpDate = collectionsService.resolveActiveOperatingDate(r.getId());
                var rMetrics = collectionsService.getDailyMetricsForRoute(routeOpDate, r.getId());
                var rItems = collectionsService.getTodayCollectionItemsForRoute(routeOpDate, r.getId());

                BigDecimal rCollected = rMetrics.collectedToday() != null ? rMetrics.collectedToday() : BigDecimal.ZERO;
                BigDecimal rFallbackTarget = BigDecimal.ZERO;
                int rPaid = 0;
                int rActionable = 0;
                for (var it : rItems) {
                    if (it.statusText() != null
                            && (it.statusText().contains("PRÓXIMA CUOTA") || "AL DÍA".equalsIgnoreCase(it.statusText()))) continue;
                    rActionable++;
                    rFallbackTarget = rFallbackTarget.add(it.installmentAmount() != null ? it.installmentAmount() : BigDecimal.ZERO);
                    if (it.isPaidToday()) rPaid++;
                }
                if (rActionable == 0 && !rItems.isEmpty()) rActionable = rItems.size();
                BigDecimal rTarget = rMetrics.expectedDailyGoal() != null
                        ? rMetrics.expectedDailyGoal()
                        : BigDecimal.ZERO;

                double rProgress = 0.0;
                if (rTarget.compareTo(BigDecimal.ZERO) > 0) {
                    rProgress = Math.min(1.0, Math.max(0.0, rCollected.divide(rTarget, 4, RoundingMode.HALF_UP).doubleValue()));
                } else if (rActionable > 0) {
                    rProgress = (double) rPaid / rActionable;
                }

                String colName = r.getCollectorId() != null ? userNames.getOrDefault(r.getCollectorId(), r.getCollectorId()) : "Sin Asignar";

                rows.add(new RouteRowItem(
                        r.getId(),
                        r.getName(),
                        colName,
                        rCollected,
                        rTarget,
                        rProgress,
                        rPaid,
                        rActionable,
                        rMetrics.totalActiveDebt(),
                        rMetrics.overdueAmount()
                ));
            }
            routeRows.setAll(rows);
            multiRouteTable.refresh();
        }
    }

    public static boolean shouldShowNewOfficeWelcomeBanner(boolean isAdmin, long customerCount, boolean dismissed) {
        return isAdmin && customerCount == 0L && !dismissed;
    }

    private void refreshWelcomeBanner() {
        boolean isAdmin = UserSessionContext.getSession().map(UserSession::isAdmin).orElse(false);
        long customerCount = customerRepository != null ? customerRepository.count() : -1L;
        boolean dismissed = welcomeDismissedLocal;
        if (!dismissed && settingRepository != null) {
            dismissed = settingRepository.findById(KEY_WELCOME_DISMISSED)
                    .map(s -> "true".equalsIgnoreCase(s.getSettingValue()))
                    .orElse(false);
            welcomeDismissedLocal = dismissed;
        }

        boolean show = shouldShowNewOfficeWelcomeBanner(isAdmin, customerCount, dismissed);
        welcomeBannerContainer.getChildren().clear();
        welcomeBannerContainer.setVisible(show);
        welcomeBannerContainer.setManaged(show);
        if (!show) {
            return;
        }

        VBox card = new VBox(10);
        card.setPadding(new Insets(16, 18, 16, 18));
        card.setStyle("-fx-background-color: #ecfdf5; -fx-border-color: #6ee7b7; -fx-border-width: 1; -fx-border-radius: 12; -fx-background-radius: 12;");

        Label lblTitle = new Label("¡Bienvenido a Kredia! Tu oficina está lista para operar");
        lblTitle.setStyle("-fx-text-fill: #065f46; -fx-font-size: 14px; -fx-font-weight: bold;");
        lblTitle.setWrapText(true);

        Label lblDesc = new Label("Para comenzar con seguridad, te recomendamos cambiar tu contraseña inicial de administrador y revisar tus rutas y cobradores. Puedes ocultar este aviso en cualquier momento.");
        lblDesc.setStyle("-fx-text-fill: #047857; -fx-font-size: 12px;");
        lblDesc.setWrapText(true);

        Button btnGoConfig = UiLabels.keepFullText(new Button("Cambiar clave y configurar rutas"));
        btnGoConfig.setStyle("-fx-background-color: #0d9488; -fx-text-fill: white; -fx-font-weight: bold; -fx-font-size: 12px; -fx-padding: 7 14; -fx-background-radius: 8; -fx-cursor: hand;");
        btnGoConfig.setOnAction(e -> navigate("Configuración"));

        Button btnFirstCustomer = UiLabels.keepFullText(new Button("Registrar primer cliente"));
        btnFirstCustomer.getStyleClass().add("btn-secondary");
        btnFirstCustomer.setOnAction(e -> navigate("Clientes"));

        Button btnDismiss = UiLabels.keepFullText(new Button("Ocultar aviso"));
        btnDismiss.setStyle("-fx-background-color: transparent; -fx-text-fill: #065f46; -fx-font-size: 12px; -fx-font-weight: bold; -fx-padding: 6 10; -fx-cursor: hand;");
        btnDismiss.setOnAction(e -> dismissWelcomeBanner());

        FlowPane actions = UiLabels.actionFlow(8, 8, btnGoConfig, btnFirstCustomer, btnDismiss);
        card.getChildren().addAll(lblTitle, lblDesc, actions);
        welcomeBannerContainer.getChildren().add(card);
    }

    private void dismissWelcomeBanner() {
        welcomeDismissedLocal = true;
        if (settingRepository != null) {
            try {
                settingRepository.save(new SystemSettingEntity(
                        KEY_WELCOME_DISMISSED,
                        "true",
                        java.time.Instant.now().toString()
                ));
            } catch (Exception ignored) {}
        }
        welcomeBannerContainer.getChildren().clear();
        welcomeBannerContainer.setVisible(false);
        welcomeBannerContainer.setManaged(false);
    }
}
