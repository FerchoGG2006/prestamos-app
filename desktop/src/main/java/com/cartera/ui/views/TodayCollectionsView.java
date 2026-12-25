package com.cartera.ui.views;

import com.cartera.collections.application.TodayCollectionsService;
import com.cartera.collections.application.TodayCollectionsService.CollectionItem;
import com.cartera.infrastructure.persistence.entity.AppUserEntity;
import com.cartera.infrastructure.persistence.entity.CustomerEntity;
import com.cartera.infrastructure.persistence.entity.InstallmentEntity;
import com.cartera.infrastructure.persistence.entity.LoanEntity;
import com.cartera.infrastructure.persistence.entity.PaymentEntity;
import com.cartera.infrastructure.persistence.entity.PaymentPromiseEntity;
import com.cartera.infrastructure.persistence.entity.RouteEntity;
import com.cartera.infrastructure.persistence.entity.SystemSettingEntity;
import com.cartera.infrastructure.persistence.repository.*;
import com.cartera.infrastructure.security.UserSession;
import com.cartera.infrastructure.security.UserSessionContext;
import com.cartera.loans.application.CreateLoanUseCase;
import com.cartera.payments.application.RecordPaymentUseCase;
import com.cartera.settlement.application.SettlementUseCase;
import com.cartera.sync.application.MobileSyncProcessorService;
import com.cartera.sync.infrastructure.LanSyncServerService;
import com.cartera.ui.util.RouteSheetPdfGenerator;
import com.cartera.ui.util.RouteSheetPdfGenerator.RouteSheetSection;
import com.cartera.ui.util.RouteSheetPdfGenerator.RouteSheetStop;
import com.cartera.ui.util.UiLabels;
import com.cartera.receipts.application.OfficialReceiptService;
import com.cartera.receipts.application.OfficialReceiptService.OfficialReceiptModel;
import com.cartera.ui.util.WhatsAppReceiptUtil;
import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;

import java.awt.Desktop;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Vista de Ruta y Cobros de Hoy.
 * Implementa el Clean Fintech Design System idéntico a la versión móvil:
 * - Píldoras de filtro rápido segmentadas: [TODOS] [COBRAR HOY] [EN MORA] [AL DÍA] [PAGADOS] [PROMESAS].
 * - Mini Bento Strip con KPIs operativos en tiempo real (Meta, Recaudado, Pendientes, En Mora).
 * - Búsqueda instantánea multi-criterio y ordenamiento prioritario de visita.
 * - Acciones directas de un clic por fila: Cobro Inmediato, Comprobante y WhatsApp.
 */
public class TodayCollectionsView extends VBox {
    private static final NumberFormat CURRENCY = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-CO"));

    static {
        CURRENCY.setMaximumFractionDigits(0);
    }

    public enum FilterPillType {
        TODOS, COBRAR_HOY, MORA, AL_DIA, PAGADOS, PROMESAS
    }

    private final TodayCollectionsService collectionsService;
    private final RecordPaymentUseCase paymentUseCase;
    private final SettlementUseCase settlementUseCase;
    private final CashMovementRepository cashMovementRepository;
    private final CustomerRepository customerRepository;
    private final LoanRepository loanRepository;
    private final InstallmentRepository installmentRepository;
    private final CreateLoanUseCase createLoanUseCase;
    private final RenewalRepository renewalRepository;
    private final PaymentPromiseRepository paymentPromiseRepository;
    private final AuditLogRepository auditLogRepository;
    private final SystemSettingRepository systemSettingRepository;
    private final MobileSyncProcessorService syncProcessorService;
    private final LanSyncServerService lanSyncServerService;
    private final Stage primaryStage;
    private final Runnable onDataUpdated;

    private PaymentRepository paymentRepository;
    private PaymentAllocationRepository paymentAllocationRepository;
    private RouteRepository routeRepository;
    private AppUserRepository appUserRepository;
    private com.cartera.customers.application.FollowUpService followUpService;
    private Map<String, String> routeNameCache = new HashMap<>();
    private Map<String, String> todayNonPaymentReasonByLoanId = new HashMap<>();
    private LocalDate activeOperatingDate = LocalDate.now();
    private java.util.function.Consumer<String> onOpenCustomer360;

    public void setFollowUpService(com.cartera.customers.application.FollowUpService followUpService) {
        this.followUpService = followUpService;
    }

    public void setOnOpenCustomer360(java.util.function.Consumer<String> onOpenCustomer360) {
        this.onOpenCustomer360 = onOpenCustomer360;
    }

    public void setSupplementalRepositories(
            PaymentRepository paymentRepository,
            PaymentAllocationRepository paymentAllocationRepository,
            RouteRepository routeRepository,
            AppUserRepository appUserRepository
    ) {
        this.paymentRepository = paymentRepository;
        this.paymentAllocationRepository = paymentAllocationRepository;
        this.routeRepository = routeRepository;
        this.appUserRepository = appUserRepository;
    }

    private final ObservableList<CollectionItem> masterData = FXCollections.observableArrayList();
    private FilteredList<CollectionItem> filteredData;
    private final TableView<CollectionItem> table = new TableView<>();

    private Button btnPrintRouteSheet;
    private Button btnReportExpense;
    private Button btnAutoSort;
    private Button btnMoveUp;
    private Button btnMoveDown;
    private Button btnMoveToPosition;
    private TextField searchField;
    private ComboBox<String> cmbFreqFilter;

    public void clearFilters() {
        currentFilter = FilterPillType.TODOS;
        updatePillStyles();
        if (searchField != null) searchField.clear();
        if (cmbFreqFilter != null) cmbFreqFilter.setValue("TODAS");
        if (applyFiltersTrigger != null) applyFiltersTrigger.run();
    }

    // Contadores y KPIs del Mini Bento Strip
    private HBox pastSessionBanner;
    private Label lblPastSessionBanner;
    private final Label lblCounter = new Label();
    private final Label lblKpiTarget = new Label("$ 0");
    private final Label lblKpiCollected = new Label("$ 0");
    private final Label lblKpiPending = new Label("0 clientes");
    private final Label lblKpiOverdue = new Label("$ 0 (0)");

    // Píldoras de filtro
    private FilterPillType currentFilter = FilterPillType.TODOS;
    private final Button btnPillTodos = new Button("Todos (0)");
    private final Button btnPillCobrarHoy = new Button("Cobrar Hoy (0)");
    private final Button btnPillMora = new Button("En Mora (0)");
    private final Button btnPillAlDia = new Button("Al Día (0)");
    private final Button btnPillPagados = new Button("Pagados (0)");
    private final Button btnPillPromesas = new Button("Promesas (0)");

    // Footer
    private final Label lblFooterClients = new Label();
    private final Label lblFooterPending = new Label();
    private final Label lblFooterTotalCuotas = new Label();
    private final Label lblFooterTotalBalance = new Label();

    private Runnable applyFiltersTrigger;

    public TodayCollectionsView(TodayCollectionsService collectionsService,
                                RecordPaymentUseCase paymentUseCase,
                                Stage primaryStage,
                                Runnable onDataUpdated) {
        this(collectionsService, paymentUseCase, null, null, primaryStage, onDataUpdated);
    }

    public TodayCollectionsView(TodayCollectionsService collectionsService,
                                RecordPaymentUseCase paymentUseCase,
                                SettlementUseCase settlementUseCase,
                                CashMovementRepository cashMovementRepository,
                                Stage primaryStage,
                                Runnable onDataUpdated) {
        this(collectionsService, paymentUseCase, settlementUseCase, cashMovementRepository,
                null, null, null, null, null, null, null, null, null, null, primaryStage, onDataUpdated);
    }

    public TodayCollectionsView(TodayCollectionsService collectionsService,
                                RecordPaymentUseCase paymentUseCase,
                                SettlementUseCase settlementUseCase,
                                CashMovementRepository cashMovementRepository,
                                CustomerRepository customerRepository,
                                LoanRepository loanRepository,
                                InstallmentRepository installmentRepository,
                                CreateLoanUseCase createLoanUseCase,
                                RenewalRepository renewalRepository,
                                PaymentPromiseRepository paymentPromiseRepository,
                                AuditLogRepository auditLogRepository,
                                SystemSettingRepository systemSettingRepository,
                                Stage primaryStage,
                                Runnable onDataUpdated) {
        this(collectionsService, paymentUseCase, settlementUseCase, cashMovementRepository,
                customerRepository, loanRepository, installmentRepository, createLoanUseCase,
                renewalRepository, paymentPromiseRepository, auditLogRepository, systemSettingRepository,
                null, null, primaryStage, onDataUpdated);
    }

    public TodayCollectionsView(TodayCollectionsService collectionsService,
                                RecordPaymentUseCase paymentUseCase,
                                SettlementUseCase settlementUseCase,
                                CashMovementRepository cashMovementRepository,
                                CustomerRepository customerRepository,
                                LoanRepository loanRepository,
                                InstallmentRepository installmentRepository,
                                CreateLoanUseCase createLoanUseCase,
                                RenewalRepository renewalRepository,
                                PaymentPromiseRepository paymentPromiseRepository,
                                AuditLogRepository auditLogRepository,
                                SystemSettingRepository systemSettingRepository,
                                MobileSyncProcessorService syncProcessorService,
                                LanSyncServerService lanSyncServerService,
                                Stage primaryStage,
                                Runnable onDataUpdated) {
        this.collectionsService = collectionsService;
        this.paymentUseCase = paymentUseCase;
        this.settlementUseCase = settlementUseCase;
        this.cashMovementRepository = cashMovementRepository;
        this.customerRepository = customerRepository;
        this.loanRepository = loanRepository;
        this.installmentRepository = installmentRepository;
        this.createLoanUseCase = createLoanUseCase;
        this.renewalRepository = renewalRepository;
        this.paymentPromiseRepository = paymentPromiseRepository;
        this.auditLogRepository = auditLogRepository;
        this.systemSettingRepository = systemSettingRepository;
        this.syncProcessorService = syncProcessorService;
        this.lanSyncServerService = lanSyncServerService;
        this.primaryStage = primaryStage;
        this.onDataUpdated = onDataUpdated;

        setSpacing(14);
        setPadding(new Insets(20, 24, 24, 24));
        setStyle("-fx-background-color: #f8fafc;");

        buildHeader();
        buildKpiStrip();
        buildFilterPills();
        buildContentArea();
    }

    private void buildHeader() {
        VBox top = new VBox(10);

        VBox titleBox = new VBox(2);
        Label title = new Label("Ruta y Cobros de Hoy");
        title.getStyleClass().add("section-title");
        lblCounter.getStyleClass().add("muted");
        lblCounter.setStyle("-fx-font-size: 12px;");
        lblCounter.setWrapText(true);
        titleBox.getChildren().addAll(title, lblCounter);

        // Botón Imprimir Hoja de Ruta (PDF 2 columnas)
        btnPrintRouteSheet = new Button("Imprimir Hoja de Ruta");
        btnPrintRouteSheet.getStyleClass().add("btn-primary");
        btnPrintRouteSheet.setStyle("-fx-font-size: 12px; -fx-padding: 7 14; -fx-font-weight: bold;");
        btnPrintRouteSheet.setTooltip(new Tooltip("Generar y abrir la Hoja de Ruta imprimible en PDF (2 columnas por hoja)"));
        btnPrintRouteSheet.setOnAction(e -> openPrintRouteSheetPdf());

        // Botón Registrar Gasto
        btnReportExpense = new Button("Gasto de Ruta");
        btnReportExpense.getStyleClass().add("btn-secondary");
        btnReportExpense.setStyle("-fx-font-size: 12px; -fx-padding: 7 12;");
        btnReportExpense.setOnAction(e -> openReportExpenseDialog());

        // Botón Actualizar
        Button btnRefresh = new Button("Actualizar");
        btnRefresh.getStyleClass().add("btn-secondary");
        btnRefresh.setStyle("-fx-font-size: 12px; -fx-padding: 7 12;");
        btnRefresh.setOnAction(e -> refreshData());

        FlowPane actions = UiLabels.actionFlow(8, 8, btnPrintRouteSheet, btnReportExpense, btnRefresh);
        pastSessionBanner = new HBox(10);
        pastSessionBanner.setAlignment(Pos.CENTER_LEFT);
        pastSessionBanner.setStyle("-fx-background-color: #fffbeb; -fx-border-color: #fcd34d; -fx-border-radius: 10; -fx-background-radius: 10; -fx-padding: 8 12;");
        lblPastSessionBanner = new Label("");
        lblPastSessionBanner.setWrapText(true);
        lblPastSessionBanner.setStyle("-fx-text-fill: #92400e; -fx-font-size: 11.5px; -fx-font-weight: bold;");
        HBox.setHgrow(lblPastSessionBanner, Priority.ALWAYS);
        pastSessionBanner.getChildren().add(lblPastSessionBanner);
        pastSessionBanner.setVisible(false);
        pastSessionBanner.setManaged(false);
        top.getChildren().addAll(titleBox, pastSessionBanner, actions);
        getChildren().add(top);
    }

    private void buildKpiStrip() {
        HBox kpiStrip = new HBox(12);

        lblKpiCollected.setStyle("-fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: #059669;");
        lblKpiTarget.setStyle("-fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: #0f172a;");
        lblKpiPending.setStyle("-fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: #2563eb;");
        lblKpiOverdue.setStyle("-fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: #dc2626;");

        kpiStrip.getChildren().addAll(
                createMiniKpiCard("COBRADO HOY", lblKpiCollected),
                createMiniKpiCard("META DEL DÍA", lblKpiTarget),
                createMiniKpiCard("PENDIENTES HOY", lblKpiPending),
                createMiniKpiCard("EN MORA / VENCIDAS", lblKpiOverdue)
        );

        getChildren().add(kpiStrip);
    }

    private VBox createMiniKpiCard(String label, Label valueLabel) {
        VBox card = new VBox(4);
        card.getStyleClass().add("metric-card");
        card.setMinWidth(0);
        card.setMaxWidth(Double.MAX_VALUE);
        card.setStyle("-fx-padding: 10 14; -fx-background-radius: 10; -fx-border-radius: 10;");
        HBox.setHgrow(card, Priority.ALWAYS);

        Label lbl = new Label(label);
        lbl.setWrapText(true);
        lbl.setStyle("-fx-font-size: 10px; -fx-font-weight: bold; -fx-text-fill: #64748b; -fx-letter-spacing: 0.4px;");

        card.getChildren().addAll(lbl, valueLabel);
        return card;
    }

    private void buildFilterPills() {
        configurePill(btnPillTodos, FilterPillType.TODOS, "filter-pill-active");
        configurePill(btnPillCobrarHoy, FilterPillType.COBRAR_HOY, "filter-pill-active");
        configurePill(btnPillMora, FilterPillType.MORA, "filter-pill-active-mora");
        configurePill(btnPillAlDia, FilterPillType.AL_DIA, "filter-pill-active-paid");
        configurePill(btnPillPagados, FilterPillType.PAGADOS, "filter-pill-active-paid");
        configurePill(btnPillPromesas, FilterPillType.PROMESAS, "filter-pill-active-promise");

        FlowPane pillsBox = UiLabels.actionFlow(8, 8,
                btnPillTodos, btnPillCobrarHoy, btnPillMora, btnPillAlDia, btnPillPagados, btnPillPromesas);
        pillsBox.setPadding(new Insets(2, 0, 2, 0));
        getChildren().add(pillsBox);
    }

    private void configurePill(Button btn, FilterPillType type, String activeClass) {
        btn.getStyleClass().add("filter-pill");
        if (type == FilterPillType.TODOS) {
            btn.getStyleClass().add("filter-pill-active");
        }
        btn.setOnAction(e -> {
            currentFilter = type;
            updatePillStyles();
            if (applyFiltersTrigger != null) applyFiltersTrigger.run();
        });
    }

    private void updatePillStyles() {
        Button[] buttons = {btnPillTodos, btnPillCobrarHoy, btnPillMora, btnPillAlDia, btnPillPagados, btnPillPromesas};
        FilterPillType[] types = {FilterPillType.TODOS, FilterPillType.COBRAR_HOY, FilterPillType.MORA, FilterPillType.AL_DIA, FilterPillType.PAGADOS, FilterPillType.PROMESAS};

        for (int i = 0; i < buttons.length; i++) {
            Button btn = buttons[i];
            FilterPillType type = types[i];
            btn.getStyleClass().removeAll("filter-pill-active", "filter-pill-active-mora", "filter-pill-active-paid", "filter-pill-active-promise");

            if (type == currentFilter) {
                switch (type) {
                    case MORA -> btn.getStyleClass().add("filter-pill-active-mora");
                    case PAGADOS, AL_DIA -> btn.getStyleClass().add("filter-pill-active-paid");
                    case PROMESAS -> btn.getStyleClass().add("filter-pill-active-promise");
                    default -> btn.getStyleClass().add("filter-pill-active");
                }
            }
        }
    }

    private void buildContentArea() {
        VBox routeContainer = new VBox(10);
        VBox.setVgrow(routeContainer, Priority.ALWAYS);

        searchField = new TextField();
        searchField.setPromptText("Buscar cliente por nombre, cédula, dirección o barrio...");
        searchField.getStyleClass().add("search-field");
        searchField.setPrefWidth(270);

        Label lblFreq = UiLabels.keepFullText(new Label("Modalidad:"));
        lblFreq.setStyle("-fx-text-fill: #64748b; -fx-font-size: 11px; -fx-font-weight: bold;");

        cmbFreqFilter = new ComboBox<>();
        cmbFreqFilter.getItems().addAll("TODAS", "DIARIO", "SEMANAL", "QUINCENAL", "MENSUAL", "FECHA FIJA");
        cmbFreqFilter.setValue("TODAS");
        cmbFreqFilter.getStyleClass().add("search-field");
        cmbFreqFilter.setPrefWidth(130);

        filteredData = new FilteredList<>(masterData, p -> true);
        SortedList<CollectionItem> sortedData = new SortedList<>(filteredData);
        sortedData.comparatorProperty().bind(table.comparatorProperty());
        table.setItems(sortedData);
        table.setPlaceholder(UiLabels.emptyState("Sin cobros en vista", "No hay clientes que coincidan con la ruta o los filtros seleccionados."));

        applyFiltersTrigger = () -> {
            String q = searchField.getText() != null ? searchField.getText().toLowerCase().trim() : "";
            String selectedFreq = cmbFreqFilter.getValue();

            filteredData.setPredicate(item -> {
                // 1. Filtro de modalidad
                boolean matchesFreq = selectedFreq == null || "TODAS".equalsIgnoreCase(selectedFreq)
                        || selectedFreq.equalsIgnoreCase(item.frequency());
                if (!matchesFreq) return false;

                // 2. Filtro de píldora de estado (idéntico a móvil)
                boolean hasOverdue = isOverdueItem(item);
                String st = item.statusText() != null ? item.statusText().toUpperCase() : "";

                switch (currentFilter) {
                    case COBRAR_HOY:
                        if (item.isPaidToday() || st.contains("PRÓXIMA CUOTA")) return false;
                        break;
                    case MORA:
                        if (!hasOverdue) return false;
                        break;
                    case AL_DIA:
                        if (hasOverdue) return false;
                        break;
                    case PAGADOS:
                        if (!item.isPaidToday()) return false;
                        break;
                    case PROMESAS:
                        if (!st.contains("PROMESA")) return false;
                        break;
                    case TODOS:
                    default:
                        break;
                }

                // 3. Filtro de texto (null-safe)
                if (q.isBlank()) return true;
                return safeLower(item.fullName()).contains(q)
                        || safeLower(item.documentNumber()).contains(q)
                        || safeLower(item.address()).contains(q)
                        || safeLower(item.neighborhood()).contains(q)
                        || safeLower(item.businessName()).contains(q);
            });

            updateStats(filteredData);
        };

        searchField.textProperty().addListener((obs, oldVal, newVal) -> applyFiltersTrigger.run());
        cmbFreqFilter.valueProperty().addListener((obs, oldVal, newVal) -> applyFiltersTrigger.run());

        // Botón Auto-Ordenar
        btnAutoSort = new Button("Auto-Ordenar Ruta");
        btnAutoSort.getStyleClass().add("btn-secondary");
        btnAutoSort.setStyle("-fx-font-size: 11px; -fx-padding: 6 12; -fx-font-weight: bold;");
        btnAutoSort.setTooltip(new Tooltip("Organizar clientes automáticamente: Mora → Cobro Hoy → Promesas → Pagados"));
        btnAutoSort.setOnAction(e -> autoSortByPriority());

        // Controles de mover manual
        btnMoveUp = new Button("Subir");
        btnMoveUp.getStyleClass().add("btn-secondary");
        btnMoveUp.setStyle("-fx-font-size: 11px; -fx-padding: 6 10;");
        btnMoveUp.setTooltip(new Tooltip("Subir cliente en el orden de visita"));
        btnMoveUp.setOnAction(e -> moveSelectedRow(-1));

        btnMoveDown = new Button("Bajar");
        btnMoveDown.getStyleClass().add("btn-secondary");
        btnMoveDown.setStyle("-fx-font-size: 11px; -fx-padding: 6 10;");
        btnMoveDown.setTooltip(new Tooltip("Bajar cliente en el orden de visita"));
        btnMoveDown.setOnAction(e -> moveSelectedRow(1));

        btnMoveToPosition = new Button("Mover a #");
        btnMoveToPosition.getStyleClass().add("btn-secondary");
        btnMoveToPosition.setStyle("-fx-font-size: 11px; -fx-padding: 6 10; -fx-font-weight: bold;");
        btnMoveToPosition.setTooltip(new Tooltip("Mover el cliente seleccionado directamente a una posición exacta (ej. del último al #5)"));
        btnMoveToPosition.setOnAction(e -> moveSelectedRowToPosition());

        HBox freqGroup = new HBox(6, lblFreq, cmbFreqFilter);
        freqGroup.setAlignment(Pos.CENTER_LEFT);
        FlowPane searchRow = UiLabels.actionFlow(8, 8, searchField, freqGroup, btnAutoSort, btnMoveUp, btnMoveDown, btnMoveToPosition);

        routeContainer.getChildren().addAll(searchRow, buildTableCard());
        getChildren().add(routeContainer);
    }

    private static String safeLower(String s) {
        return s != null ? s.toLowerCase(Locale.ROOT) : "";
    }

    private static boolean isOverdueItem(CollectionItem item) {
        String st = item.statusText() != null ? item.statusText().toUpperCase() : "";
        return (item.overdueTotal() != null && item.overdueTotal().compareTo(BigDecimal.ZERO) > 0)
                || st.contains("MORA")
                || st.contains("VENCID");
    }

    private void moveSelectedRow(int delta) {
        CollectionItem selected = table.getSelectionModel().getSelectedItem();
        if (selected == null) return;
        table.getSortOrder().clear();
        // Intercambiar con el elemento adyacente VISIBLE en la lista filtrada actual
        List<CollectionItem> visible = new ArrayList<>(filteredData);
        int visibleIdx = visible.indexOf(selected);
        int targetVisibleIdx = visibleIdx + delta;
        if (visibleIdx < 0 || targetVisibleIdx < 0 || targetVisibleIdx >= visible.size()) return;

        CollectionItem neighbor = visible.get(targetVisibleIdx);
        int masterIdx = masterData.indexOf(selected);
        int neighborMasterIdx = masterData.indexOf(neighbor);
        if (masterIdx >= 0 && neighborMasterIdx >= 0 && masterIdx != neighborMasterIdx) {
            masterData.set(masterIdx, neighbor);
            masterData.set(neighborMasterIdx, selected);
            persistCurrentRouteOrder(selected.loanId());
        }
    }

    private void moveSelectedRowToPosition() {
        CollectionItem selected = table.getSelectionModel().getSelectedItem();
        if (selected == null) {
            showAlert(Alert.AlertType.INFORMATION, "Seleccione un cliente",
                    "Seleccione primero el cliente en la tabla para moverlo a una posición específica de la ruta.");
            return;
        }
        int total = masterData.size();
        if (total <= 1) return;

        int currentPos = masterData.indexOf(selected) + 1;
        TextInputDialog dialog = new TextInputDialog(String.valueOf(currentPos));
        dialog.initOwner(primaryStage);
        dialog.setTitle("Cambiar posición en la ruta");
        dialog.setHeaderText("Mover a " + selected.fullName() + " (actualmente #" + currentPos + " de " + total + ")");
        dialog.setContentText("Nueva posición (1 a " + total + "):");

        Optional<String> input = dialog.showAndWait();
        if (input.isEmpty()) return;

        int targetPos;
        try {
            targetPos = Integer.parseInt(input.get().trim());
        } catch (NumberFormatException ex) {
            showAlert(Alert.AlertType.WARNING, "Posición inválida", "Ingrese un número entero entre 1 y " + total + ".");
            return;
        }
        if (targetPos < 1 || targetPos > total) {
            showAlert(Alert.AlertType.WARNING, "Fuera de rango", "La posición debe estar entre 1 y " + total + ".");
            return;
        }
        if (targetPos == currentPos) return;

        table.getSortOrder().clear();
        List<String> currentIds = masterData.stream().map(CollectionItem::customerId).toList();
        List<String> reorderedIds = TodayCollectionsService.reorderCustomerIdsToPosition(
                currentIds, selected.customerId(), targetPos);

        Map<String, List<CollectionItem>> byCustomer = new LinkedHashMap<>();
        for (CollectionItem item : masterData) {
            byCustomer.computeIfAbsent(item.customerId(), k -> new ArrayList<>()).add(item);
        }
        List<CollectionItem> reorderedItems = new ArrayList<>(masterData.size());
        for (String cid : reorderedIds) {
            List<CollectionItem> group = byCustomer.remove(cid);
            if (group != null) {
                reorderedItems.addAll(group);
            }
        }
        for (List<CollectionItem> rem : byCustomer.values()) {
            reorderedItems.addAll(rem);
        }

        masterData.setAll(reorderedItems);
        persistCurrentRouteOrder(selected.loanId());
    }

    private void persistCurrentRouteOrder() {
        persistCurrentRouteOrder(null);
    }

    private void persistCurrentRouteOrder(String preserveLoanId) {
        if (collectionsService == null || masterData.isEmpty()) return;
        try {
            List<String> orderedCustomerIds = masterData.stream()
                    .map(CollectionItem::customerId)
                    .distinct()
                    .toList();
            collectionsService.saveCustomerRouteOrder(orderedCustomerIds);

            Map<String, Integer> orderByCustomer = new HashMap<>();
            for (int i = 0; i < orderedCustomerIds.size(); i++) {
                orderByCustomer.put(orderedCustomerIds.get(i), i + 1);
            }
            List<CollectionItem> updated = new ArrayList<>(masterData.size());
            CollectionItem toSelect = null;
            for (CollectionItem item : masterData) {
                int assigned = orderByCustomer.getOrDefault(item.customerId(), item.orderIndex());
                CollectionItem refreshed = item.withOrderIndex(assigned);
                updated.add(refreshed);
                if (preserveLoanId != null && preserveLoanId.equals(refreshed.loanId())) {
                    toSelect = refreshed;
                }
            }
            masterData.setAll(updated);
            if (toSelect != null) {
                table.getSelectionModel().select(toSelect);
                table.scrollTo(toSelect);
            }
            if (onDataUpdated != null) {
                onDataUpdated.run();
            }
        } catch (Exception ignored) {}
    }

    private void openPrintRouteSheetPdf() {
        List<CollectionItem> visible = new ArrayList<>(filteredData);
        if (visible.isEmpty()) {
            showAlert(Alert.AlertType.INFORMATION, "Hoja de Ruta vacía",
                    "No hay clientes visibles con el filtro actual para generar la Hoja de Ruta PDF.");
            return;
        }

        try {
            String officeName = resolveOfficeCompanyName();
            LocalDate opDate = activeOperatingDate != null ? activeOperatingDate : LocalDate.now();
            String operatingDateLabel = formatSpanishOperatingDate(opDate);
            String generatedAt = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy hh:mm a", Locale.forLanguageTag("es-CO")));
            String filterLabel = buildActiveFilterLabel();
            String todayIso = opDate.toString();

            Map<String, LoanEntity> loansById = new HashMap<>();
            if (loanRepository != null) {
                for (LoanEntity l : loanRepository.findAll()) {
                    loansById.put(l.getId(), l);
                }
            }

            Map<String, BigDecimal> promiseAmountByLoan = new HashMap<>();
            if (paymentPromiseRepository != null) {
                for (PaymentPromiseEntity pr : paymentPromiseRepository.findAll()) {
                    String st = pr.getStatus() != null ? pr.getStatus().toUpperCase(Locale.ROOT) : "";
                    boolean active = "PENDIENTE".equals(st) || "ACTIVA".equals(st) || "VIGENTE".equals(st) || "PROMESA".equals(st);
                    if (!active || pr.getLoanId() == null) continue;
                    if (pr.getPromisedDate() != null && pr.getPromisedDate().compareTo(todayIso) <= 0) {
                        BigDecimal amt = pr.getAmount() != null ? pr.getAmount() : BigDecimal.ZERO;
                        promiseAmountByLoan.putIfAbsent(pr.getLoanId(), amt);
                    }
                }
            }

            // Agrupar por ruta manteniendo el orden exacto de visita (orderIndex ascendente por ruta)
            Map<String, List<CollectionItem>> byRoute = new LinkedHashMap<>();
            for (CollectionItem item : visible) {
                String rid = (item.routeId() != null && !item.routeId().isBlank()) ? item.routeId() : "ROUTE-DEFAULT";
                byRoute.computeIfAbsent(rid, k -> new ArrayList<>()).add(item);
            }

            List<RouteSheetSection> sections = new ArrayList<>();
            for (Map.Entry<String, List<CollectionItem>> entry : byRoute.entrySet()) {
                String routeId = entry.getKey();
                List<CollectionItem> routeItems = new ArrayList<>(entry.getValue());
                routeItems.sort(Comparator
                        .comparingInt((CollectionItem i) -> i.orderIndex() > 0 ? 0 : 1)
                        .thenComparingInt(CollectionItem::orderIndex)
                        .thenComparing(CollectionItem::fullName, Comparator.nullsLast(String::compareToIgnoreCase)));

                String routeDisplay = routeNameCache.getOrDefault(routeId, "ROUTE-DEFAULT".equals(routeId) ? "Ruta General" : routeId);
                String collectorId = null;
                if (routeRepository != null) {
                    collectorId = routeRepository.findById(routeId)
                            .map(RouteEntity::getCollectorId)
                            .filter(id -> id != null && !id.isBlank())
                            .orElse(null);
                }
                String collectorDisplay = resolveCollectorDisplayName(collectorId);

                List<RouteSheetStop> stops = new ArrayList<>(routeItems.size());
                for (int i = 0; i < routeItems.size(); i++) {
                    CollectionItem item = routeItems.get(i);
                    LoanEntity loan = loansById.get(item.loanId());
                    BigDecimal principal = (loan != null && loan.getPrincipal() != null)
                            ? loan.getPrincipal()
                            : (item.loanTotal() != null ? item.loanTotal() : BigDecimal.ZERO);
                    BigDecimal totalAgreed = (loan != null && loan.getTotalAgreed() != null)
                            ? loan.getTotalAgreed()
                            : (item.loanTotal() != null ? item.loanTotal() : BigDecimal.ZERO);
                    int totalInsts = (loan != null && loan.getInstallmentCount() != null)
                            ? loan.getInstallmentCount()
                            : 0;
                    boolean hasPromise = item.statusText() != null
                            && item.statusText().toUpperCase(Locale.ROOT).contains("PROMESA");
                    BigDecimal promiseAmt = promiseAmountByLoan.getOrDefault(item.loanId(), item.installmentAmount());

                    stops.add(new RouteSheetStop(
                            i + 1,
                            item.fullName(),
                            item.businessName(),
                            item.address(),
                            item.neighborhood(),
                            item.phone(),
                            principal,
                            totalAgreed,
                            item.installmentNumber(),
                            totalInsts,
                            item.frequency(),
                            item.installmentAmount(),
                            item.overdueTotal(),
                            item.loanBalance(),
                            hasPromise,
                            promiseAmt
                    ));
                }

                sections.add(new RouteSheetSection(
                        officeName,
                        routeDisplay,
                        collectorDisplay,
                        operatingDateLabel,
                        filterLabel,
                        generatedAt,
                        stops
                ));
            }

            byte[] pdfBytes = RouteSheetPdfGenerator.generatePdf(sections);
            Path exportDir = Path.of(System.getProperty("user.home"), ".sistema-cartera", "exports");
            Files.createDirectories(exportDir);

            String routeSlug = sections.size() == 1
                    ? sanitizeFileSlug(sections.get(0).routeName())
                    : "Todas-las-Rutas";
            String fileName = "Hoja-Ruta-" + routeSlug + "-" + opDate + ".pdf";
            Path outFile = exportDir.resolve(fileName);
            Files.write(outFile, pdfBytes);

            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(outFile.toFile());
            } else {
                showAlert(Alert.AlertType.INFORMATION, "Hoja de Ruta PDF generada",
                        "PDF guardado exitosamente en:\n" + outFile.toAbsolutePath());
            }
        } catch (Exception ex) {
            showAlert(Alert.AlertType.ERROR, "Error al generar PDF",
                    "No se pudo generar la Hoja de Ruta PDF: " + ex.getMessage());
        }
    }

    private String resolveOfficeCompanyName() {
        if (systemSettingRepository != null) {
            Optional<String> primary = systemSettingRepository.findById("company_name")
                    .map(SystemSettingEntity::getSettingValue)
                    .filter(v -> v != null && !v.isBlank());
            if (primary.isPresent()) return primary.get().trim();
            Optional<String> secondary = systemSettingRepository.findById("office.company_name")
                    .map(SystemSettingEntity::getSettingValue)
                    .filter(v -> v != null && !v.isBlank());
            if (secondary.isPresent()) return secondary.get().trim();
        }
        return "SISTEMA DE CARTERA";
    }

    private String buildActiveFilterLabel() {
        String pill = switch (currentFilter) {
            case COBRAR_HOY -> "Cobrar hoy";
            case MORA -> "En mora";
            case AL_DIA -> "Al día";
            case PAGADOS -> "Pagados hoy";
            case PROMESAS -> "Promesas";
            case TODOS -> "Toda la ruta";
        };
        String freq = cmbFreqFilter != null ? cmbFreqFilter.getValue() : "TODAS";
        if (freq != null && !"TODAS".equalsIgnoreCase(freq)) {
            return pill + " (" + RouteSheetPdfGenerator.formatFrequencyLabel(freq) + ")";
        }
        return pill;
    }

    private static String formatSpanishOperatingDate(LocalDate date) {
        if (date == null) return "";
        String formatted = date.format(DateTimeFormatter.ofPattern("EEEE dd/MM/yyyy", Locale.forLanguageTag("es-CO")));
        if (formatted.isEmpty()) return formatted;
        return Character.toUpperCase(formatted.charAt(0)) + formatted.substring(1);
    }

    private static String sanitizeFileSlug(String raw) {
        if (raw == null || raw.isBlank()) return "Ruta";
        String clean = raw.trim().replaceAll("[^a-zA-Z0-9_-]+", "-").replaceAll("^-+|-+$", "");
        return clean.isEmpty() ? "Ruta" : clean;
    }

    private void autoSortByPriority() {
        table.getSortOrder().clear();
        List<CollectionItem> sorted = new ArrayList<>(masterData);
        sorted.sort(Comparator
                .comparingInt(this::priorityRank)
                .thenComparing((CollectionItem i) -> i.overdueTotal() != null ? i.overdueTotal() : BigDecimal.ZERO, Comparator.reverseOrder())
                .thenComparing((CollectionItem i) -> i.installmentPending() != null ? i.installmentPending() : BigDecimal.ZERO, Comparator.reverseOrder())
                .thenComparing(CollectionItem::neighborhood, Comparator.nullsLast(String::compareToIgnoreCase))
                .thenComparing(CollectionItem::fullName, Comparator.nullsLast(String::compareToIgnoreCase)));
        masterData.setAll(sorted);
        persistCurrentRouteOrder();
    }

    private int priorityRank(CollectionItem item) {
        String st = item.statusText() != null ? item.statusText().toUpperCase() : "";
        if (st.contains("EN MORA") || st.contains("VENCIDA") || (item.overdueTotal() != null && item.overdueTotal().compareTo(BigDecimal.ZERO) > 0)) return 1;
        if (!item.isPaidToday() && (st.contains("PENDIENTE") || st.contains("COBRO HOY"))) return 2;
        if (st.contains("PROMESA")) return 3;
        if (st.contains("PRÓXIMA CUOTA")) return 4;
        return 5; // PAGADO HOY
    }

    @SuppressWarnings("unchecked")
    private VBox buildTableCard() {
        VBox tableCard = new VBox();
        tableCard.getStyleClass().add("table-card");
        VBox.setVgrow(tableCard, Priority.ALWAYS);

        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        VBox.setVgrow(table, Priority.ALWAYS);

        // 1. Columna Cliente con Avatar
        TableColumn<CollectionItem, CollectionItem> colCustomer = new TableColumn<>("CLIENTE");
        colCustomer.setCellValueFactory(data -> new SimpleObjectProperty<>(data.getValue()));
        colCustomer.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(CollectionItem item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    HBox box = new HBox(12);
                    box.setAlignment(Pos.CENTER_LEFT);

                    Label lblInitials = new Label(getInitials(item.fullName()));
                    lblInitials.setStyle("-fx-text-fill: white; -fx-font-weight: bold; -fx-font-size: 11px;");
                    StackPane avatar = new StackPane(lblInitials);
                    avatar.setPrefSize(32, 32);
                    avatar.setMinSize(32, 32);
                    avatar.setMaxSize(32, 32);
                    avatar.setStyle("-fx-background-color: #2563eb; -fx-background-radius: 16;");

                    VBox textGroup = new VBox(2);
                    HBox nameLine = new HBox(6);
                    nameLine.setAlignment(Pos.CENTER_LEFT);
                    if (item.orderIndex() > 0) {
                        Label ordBadge = new Label("#" + item.orderIndex());
                        ordBadge.setStyle("-fx-background-color: #f1f5f9; -fx-text-fill: #475569; -fx-font-size: 10px; -fx-font-weight: bold; -fx-padding: 1 5; -fx-background-radius: 5;");
                        nameLine.getChildren().add(ordBadge);
                    }
                    Label name = new Label(item.fullName());
                    name.setStyle("-fx-text-fill: #0f172a; -fx-font-weight: bold; -fx-font-size: 13px;");
                    nameLine.getChildren().add(name);

                    String sub = (item.businessName().isBlank() ? "" : item.businessName() + " • ") + item.phone();
                    Label subtitle = new Label(sub);
                    subtitle.setStyle("-fx-text-fill: #64748b; -fx-font-size: 11px;");

                    textGroup.getChildren().addAll(nameLine, subtitle);
                    box.getChildren().addAll(avatar, textGroup);
                    setGraphic(box);
                    setText(null);
                }
            }
        });
        colCustomer.setMinWidth(150);
        colCustomer.setPrefWidth(185);

        // 2. Columna Dirección con Pin y Botón Google Maps
        TableColumn<CollectionItem, CollectionItem> colAddress = new TableColumn<>("DIRECCIÓN / UBICACIÓN");
        colAddress.setCellValueFactory(data -> new SimpleObjectProperty<>(data.getValue()));
        colAddress.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(CollectionItem item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    VBox box = new VBox(2);
                    box.setAlignment(Pos.CENTER_LEFT);

                    HBox addrRow = new HBox(6);
                    addrRow.setAlignment(Pos.CENTER_LEFT);
                    Label address = new Label(item.address());
                    address.setStyle("-fx-text-fill: #1e293b; -fx-font-size: 13px; -fx-font-weight: 500;");
                    HBox.setHgrow(address, Priority.SOMETIMES);

                    Button btnMap = UiLabels.keepFullText(new Button("Mapa"));
                    btnMap.setStyle("-fx-background-color: #f1f5f9; -fx-text-fill: #0f172a; -fx-border-color: #cbd5e1; -fx-border-radius: 6; -fx-background-radius: 6; -fx-cursor: hand; -fx-padding: 1 6; -fx-font-size: 10px; -fx-font-weight: bold;");
                    btnMap.setTooltip(new Tooltip("Abrir dirección en Google Maps"));
                    btnMap.setOnAction(e -> openMap(item.address(), item.neighborhood()));
                    addrRow.getChildren().addAll(address, btnMap);

                    Label neighborhood = new Label(item.neighborhood() + " • " + resolveRouteName(item.routeId()));
                    neighborhood.setStyle("-fx-text-fill: #64748b; -fx-font-size: 11px;");

                    box.getChildren().addAll(addrRow, neighborhood);
                    setGraphic(box);
                    setText(null);
                }
            }
        });
        colAddress.setMinWidth(145);
        colAddress.setPrefWidth(175);

        // 3. Columna Cuota del Día
        TableColumn<CollectionItem, CollectionItem> colCuota = new TableColumn<>("CUOTA DEL DÍA");
        colCuota.setCellValueFactory(data -> new SimpleObjectProperty<>(data.getValue()));
        colCuota.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(CollectionItem item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    VBox box = new VBox(2);
                    box.setAlignment(Pos.CENTER_LEFT);

                    boolean isFuture = item.statusText() != null && item.statusText().contains("PRÓXIMA CUOTA");
                    boolean isPending = !isFuture && item.installmentPending().compareTo(BigDecimal.ZERO) > 0;
                    Label amount = new Label(CURRENCY.format(item.installmentPending()));
                    amount.setStyle(isPending
                            ? "-fx-text-fill: #059669; -fx-font-weight: bold; -fx-font-size: 13px;"
                            : "-fx-text-fill: #94a3b8; -fx-font-weight: bold; -fx-font-size: 13px;");

                    HBox tagBox = new HBox(6);
                    tagBox.setAlignment(Pos.CENTER_LEFT);

                    Label tag = new Label("Cuota #" + item.installmentNumber());
                    tag.setStyle("-fx-text-fill: #64748b; -fx-font-size: 11px;");

                    Label freqTag = new Label(item.frequency());
                    freqTag.setStyle("-fx-background-color: #eff6ff; -fx-text-fill: #1d4ed8; -fx-font-size: 9px; -fx-font-weight: bold; -fx-padding: 1 5 1 5; -fx-background-radius: 4; -fx-border-color: #bfdbfe; -fx-border-radius: 4;");

                    tagBox.getChildren().addAll(tag, freqTag);
                    box.getChildren().addAll(amount, tagBox);
                    setGraphic(box);
                    setText(null);
                }
            }
        });
        colCuota.setMinWidth(105);
        colCuota.setPrefWidth(125);

        // 4. Columna Saldo Total
        TableColumn<CollectionItem, CollectionItem> colBalance = new TableColumn<>("SALDO TOTAL");
        colBalance.setCellValueFactory(data -> new SimpleObjectProperty<>(data.getValue()));
        colBalance.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(CollectionItem item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    VBox box = new VBox(2);
                    box.setAlignment(Pos.CENTER_LEFT);
                    Label amount = new Label(CURRENCY.format(item.loanBalance()));
                    amount.setStyle("-fx-text-fill: #2563eb; -fx-font-weight: bold; -fx-font-size: 13px;");

                    Label tag = new Label("Saldo crédito");
                    tag.setStyle("-fx-text-fill: #64748b; -fx-font-size: 11px;");

                    box.getChildren().addAll(amount, tag);
                    setGraphic(box);
                    setText(null);
                }
            }
        });
        colBalance.setMinWidth(95);
        colBalance.setPrefWidth(115);

        // 5. Columna Estado (Pill Badge alineada con mobile)
        TableColumn<CollectionItem, CollectionItem> colStatus = new TableColumn<>("ESTADO");
        colStatus.setCellValueFactory(data -> new SimpleObjectProperty<>(data.getValue()));
        colStatus.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(CollectionItem item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    Label badge = new Label();
                    badge.setAlignment(Pos.CENTER);
                    String st = item.statusText() != null ? item.statusText().toUpperCase() : "";
                    String nonPayReason = todayNonPaymentReasonByLoanId.get(item.loanId());

                    if (item.isPaidToday() && !st.contains("EN MORA")) {
                        badge.setText("PAGADO HOY");
                        badge.getStyleClass().setAll("badge-al-dia");
                    } else if (nonPayReason != null && !item.isPaidToday()) {
                        badge.setText((st.contains("EN MORA") || st.contains("VENCIDA")) ? "MORA • NO PAGÓ" : "NO PAGÓ HOY");
                        badge.setStyle("-fx-background-color: #fff7ed; -fx-text-fill: #c2410c; -fx-border-color: #fdba74; -fx-border-radius: 10; -fx-background-radius: 10; -fx-padding: 3 8; -fx-font-size: 10.5px; -fx-font-weight: bold;");
                        badge.setTooltip(new Tooltip("Visita sin pago hoy: " + nonPayReason));
                    } else if (st.contains("EN MORA") || st.contains("VENCIDA") || (item.overdueTotal() != null && item.overdueTotal().compareTo(BigDecimal.ZERO) > 0)) {
                        badge.setText("EN MORA");
                        badge.getStyleClass().setAll("badge-mora");
                    } else if (st.contains("PROMESA")) {
                        badge.setText("PROMESA");
                        badge.getStyleClass().setAll("badge-promesa");
                    } else if (st.contains("PRÓXIMA CUOTA")) {
                        badge.setText("PRÓXIMA CUOTA");
                        badge.getStyleClass().setAll("badge-proxima");
                    } else {
                        badge.setText("COBRO HOY");
                        badge.getStyleClass().setAll("badge-hoy");
                    }
                    setGraphic(badge);
                    setText(null);
                }
            }
        });
        colStatus.setMinWidth(100);
        colStatus.setPrefWidth(115);

        // 6. Columna Acción (Cobrar + Recibo/Recordatorio WhatsApp)
        TableColumn<CollectionItem, Void> colAction = new TableColumn<>("ACCIÓN");
        colAction.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(Void val, boolean empty) {
                super.updateItem(val, empty);
                if (empty || getIndex() < 0 || getIndex() >= getTableView().getItems().size()) {
                    setGraphic(null);
                } else {
                    CollectionItem item = getTableView().getItems().get(getIndex());
                    HBox actBox = new HBox(5);
                    actBox.setAlignment(Pos.CENTER_LEFT);

                    Button btnFicha = UiLabels.keepFullText(new Button("360°"));
                    btnFicha.setTooltip(new Tooltip("Abrir Ficha 360° completa del cliente"));
                    btnFicha.setStyle("-fx-background-color: #f1f5f9; -fx-text-fill: #0f172a; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 5 8; -fx-background-radius: 6; -fx-border-color: #cbd5e1; -fx-border-radius: 6; -fx-cursor: hand;");
                    btnFicha.setOnAction(e -> {
                        if (onOpenCustomer360 != null) onOpenCustomer360.accept(item.customerId());
                    });

                    Button btnWhatsApp = UiLabels.keepFullText(new Button("WhatsApp"));
                    btnWhatsApp.setStyle("-fx-background-color: #dcfce7; -fx-text-fill: #15803d; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 5 8; -fx-background-radius: 6; -fx-border-color: #86efac; -fx-border-radius: 6; -fx-cursor: hand;");
                    btnWhatsApp.setOnAction(e -> sendQuickWhatsAppFor(item));

                    if (item.isPaidToday()) {
                        Button btnExtra = UiLabels.keepFullText(new Button("Abonar +"));
                        btnExtra.setStyle("-fx-background-color: #f1f5f9; -fx-text-fill: #059669; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 5 8; -fx-background-radius: 6; -fx-border-color: #a7f3d0; -fx-border-radius: 6; -fx-cursor: hand;");
                        btnExtra.setOnAction(e -> {
                            PaymentDialog.show(primaryStage, item, paymentUseCase, systemSettingRepository, loanRepository, activeOperatingDate, success -> {
                                if (success) {
                                    refreshData();
                                    if (onDataUpdated != null) onDataUpdated.run();
                                }
                            });
                        });

                        Button btnReceipt = UiLabels.keepFullText(new Button("Recibo"));
                        btnReceipt.setStyle("-fx-background-color: #eff6ff; -fx-text-fill: #1d4ed8; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 5 8; -fx-background-radius: 6; -fx-border-color: #bfdbfe; -fx-border-radius: 6; -fx-cursor: hand;");
                        btnReceipt.setOnAction(e -> showReceiptFor(item));

                        actBox.getChildren().addAll(btnExtra, btnReceipt, btnFicha, btnWhatsApp);
                    } else {
                        Button btnPay = UiLabels.keepFullText(new Button("Cobrar"));
                        btnPay.setStyle("-fx-background-color: #059669; -fx-text-fill: white; -fx-font-weight: bold; -fx-font-size: 12px; -fx-padding: 5 11; -fx-background-radius: 6; -fx-cursor: hand;");
                        btnPay.setOnAction(e -> {
                            PaymentDialog.show(primaryStage, item, paymentUseCase, systemSettingRepository, loanRepository, activeOperatingDate, success -> {
                                if (success) {
                                    refreshData();
                                    if (onDataUpdated != null) onDataUpdated.run();
                                }
                            });
                        });

                        if (followUpService != null) {
                            Button btnNoPago = UiLabels.keepFullText(new Button("No pagó"));
                            btnNoPago.setTooltip(new Tooltip("Registrar novedad de visita sin pago (sincroniza con Móvil)"));
                            btnNoPago.setStyle("-fx-background-color: #fff7ed; -fx-text-fill: #c2410c; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 5 8; -fx-background-radius: 6; -fx-border-color: #fdba74; -fx-border-radius: 6; -fx-cursor: hand;");
                            btnNoPago.setOnAction(e -> showQuickNonPaymentDialog(item));
                            actBox.getChildren().addAll(btnPay, btnNoPago, btnFicha, btnWhatsApp);
                        } else {
                            actBox.getChildren().addAll(btnPay, btnFicha, btnWhatsApp);
                        }
                    }
                    setGraphic(actBox);
                }
            }
        });
        colAction.setMinWidth(305);
        colAction.setPrefWidth(320);

        table.setRowFactory(tv -> {
            TableRow<CollectionItem> row = new TableRow<>();
            row.setOnMouseClicked(event -> {
                if (event.getClickCount() == 2 && !row.isEmpty() && onOpenCustomer360 != null) {
                    onOpenCustomer360.accept(row.getItem().customerId());
                }
            });
            return row;
        });

        table.getColumns().addAll(colCustomer, colAddress, colCuota, colBalance, colStatus, colAction);

        // Footer Summary Bar
        HBox footer = new HBox(28);
        footer.getStyleClass().add("table-card-footer");
        footer.setAlignment(Pos.CENTER_LEFT);

        lblFooterClients.setStyle("-fx-text-fill: #64748b; -fx-font-size: 12px;");
        lblFooterPending.setStyle("-fx-text-fill: #64748b; -fx-font-size: 12px;");
        lblFooterTotalCuotas.setStyle("-fx-text-fill: #059669; -fx-font-size: 12px; -fx-font-weight: bold;");
        lblFooterTotalBalance.setStyle("-fx-text-fill: #2563eb; -fx-font-size: 12px; -fx-font-weight: bold;");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        footer.getChildren().addAll(lblFooterClients, lblFooterPending, spacer, lblFooterTotalCuotas, lblFooterTotalBalance);

        tableCard.getChildren().addAll(table, footer);
        return tableCard;
    }

    private boolean isPolicyEnabled(String key) {
        if (systemSettingRepository == null) return true;
        return systemSettingRepository.findById(key)
                .map(s -> !"false".equalsIgnoreCase(s.getSettingValue()))
                .orElse(true);
    }

    private String resolveRouteName(String routeId) {
        if (routeId == null || routeId.isBlank()) return "Sin Ruta";
        return routeNameCache.getOrDefault(routeId, routeId);
    }

    private void showAlert(Alert.AlertType type, String title, String message) {
        Alert alert = new Alert(type, message);
        alert.initOwner(primaryStage);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.showAndWait();
    }

    private void openReportExpenseDialog() {
        boolean isCollector = UserSessionContext.getSession().map(UserSession::isCollector).orElse(false);
        if (isCollector && !isPolicyEnabled("route_allow_expenses")) {
            showAlert(Alert.AlertType.WARNING, "Política de Oficina",
                    "La oficina deshabilitó el registro de gastos desde la vista de cobrador.");
            return;
        }
        String routeId = UserSessionContext.getSelectedRouteId();
        if (routeId == null || "ALL".equalsIgnoreCase(routeId) || "NONE".equalsIgnoreCase(routeId)) {
            showAlert(Alert.AlertType.WARNING, "Selección de Ruta Requerida",
                    "Seleccione una ruta específica en la barra superior antes de registrar un gasto operativo.");
            return;
        }
        String collectorId = null;
        if (routeRepository != null) {
            collectorId = routeRepository.findById(routeId)
                    .map(RouteEntity::getCollectorId)
                    .filter(id -> id != null && !id.isBlank())
                    .orElse(null);
        }
        if (collectorId == null || collectorId.isBlank()) {
            collectorId = UserSessionContext.getSession()
                    .map(UserSession::userId)
                    .orElse(null);
        }
        if (collectorId == null || collectorId.isBlank()) {
            showAlert(Alert.AlertType.WARNING, "Sesión Requerida",
                    "No se pudo determinar el cobrador titular de la ruta seleccionada.");
            return;
        }
        RouteExpenseDialog.show(primaryStage, collectorId, routeId, activeOperatingDate, settlementUseCase, saved -> {
            if (saved) {
                refreshData();
                if (onDataUpdated != null) onDataUpdated.run();
            }
        });
    }

    public void refreshData() {
        boolean isCollector = UserSessionContext.getSession().map(UserSession::isCollector).orElse(false);
        if (btnReportExpense != null) {
            boolean allowExp = !isCollector || isPolicyEnabled("route_allow_expenses");
            btnReportExpense.setVisible(allowExp);
            btnReportExpense.setManaged(allowExp);
        }
        boolean allowReorder = !isCollector || isPolicyEnabled("route_allow_reorder");
        if (btnAutoSort != null) btnAutoSort.setDisable(!allowReorder);
        if (btnMoveUp != null) btnMoveUp.setDisable(!allowReorder);
        if (btnMoveDown != null) btnMoveDown.setDisable(!allowReorder);
        if (btnMoveToPosition != null) btnMoveToPosition.setDisable(!allowReorder);

        Map<String, String> freshRoutes = new HashMap<>();
        if (routeRepository != null) {
            for (RouteEntity r : routeRepository.findAll()) {
                freshRoutes.put(r.getId(), r.getName() != null ? r.getName() : r.getId());
            }
        }
        routeNameCache = freshRoutes;

        activeOperatingDate = collectionsService.resolveActiveOperatingDate();
        String todayIso = activeOperatingDate.toString();
        Map<String, String> freshNonPay = new HashMap<>();
        if (auditLogRepository != null) {
            for (var log : auditLogRepository.findAll()) {
                if (!"NON_PAYMENT_VISIT".equals(log.getEntityType()) || log.getEntityId() == null) continue;
                String newVal = log.getNewValue() != null ? log.getNewValue() : "";
                String createdAt = log.getCreatedAt() != null ? log.getCreatedAt() : "";
                boolean isToday = newVal.contains("Fecha=" + todayIso) || createdAt.startsWith(todayIso);
                if (isToday) {
                    freshNonPay.put(log.getEntityId(), log.getReason() != null ? log.getReason() : "No pagó");
                }
            }
        }
        todayNonPaymentReasonByLoanId = freshNonPay;

        var items = collectionsService.getTodayCollectionItems(activeOperatingDate);
        masterData.setAll(items);

        // Actualizar contadores de píldoras (100% alineados con el predicado de filtrado)
        long totalCount = items.size();
        long cobrarHoyCount = items.stream()
                .filter(i -> !i.isPaidToday() && (i.statusText() == null
                        || (!i.statusText().toUpperCase().contains("PRÓXIMA CUOTA") && !"AL DÍA".equalsIgnoreCase(i.statusText()))))
                .count();
        long moraCount = items.stream().filter(TodayCollectionsView::isOverdueItem).count();
        long alDiaCount = items.stream().filter(i -> !isOverdueItem(i)).count();
        long pagadosCount = items.stream().filter(CollectionItem::isPaidToday).count();
        long promesasCount = items.stream().filter(i -> i.statusText() != null && i.statusText().toUpperCase().contains("PROMESA")).count();

        btnPillTodos.setText("Todos (" + totalCount + ")");
        btnPillCobrarHoy.setText("Cobrar Hoy (" + cobrarHoyCount + ")");
        btnPillMora.setText("En Mora (" + moraCount + ")");
        btnPillAlDia.setText("Al Día (" + alDiaCount + ")");
        btnPillPagados.setText("Pagados (" + pagadosCount + ")");
        btnPillPromesas.setText("Promesas (" + promesasCount + ")");

        // Actualizar KPIs mini strip (paridad exacta con Móvil — Spec 026: sin fallback que infle cuotas adelantadas)
        var m = collectionsService.getDailyMetrics(activeOperatingDate);
        BigDecimal target = m.expectedDailyGoal() != null
                ? m.expectedDailyGoal()
                : BigDecimal.ZERO;

        lblKpiCollected.setText(CURRENCY.format(m.collectedToday() != null ? m.collectedToday() : BigDecimal.ZERO));
        lblKpiTarget.setText(CURRENCY.format(target));
        lblKpiPending.setText(cobrarHoyCount + " clientes");
        lblKpiOverdue.setText(CURRENCY.format(m.overdueAmount()) + " (" + moraCount + ")");

        if (pastSessionBanner != null && lblPastSessionBanner != null) {
            LocalDate calToday = LocalDate.now();
            boolean pastOpen = activeOperatingDate != null && activeOperatingDate.isBefore(calToday);
            if (pastOpen) {
                lblPastSessionBanner.setText("Jornada pendiente del " + activeOperatingDate
                        + " sin liquidar — Liquídala en Liquidación y Arqueo antes de cobrar hoy (" + calToday + ").");
            }
            pastSessionBanner.setVisible(pastOpen);
            pastSessionBanner.setManaged(pastOpen);
        }

        updateStats(filteredData != null ? filteredData : masterData);
    }

    private void updateStats(List<CollectionItem> items) {
        int total = items.size();
        long pending = items.stream()
                .filter(i -> !i.isPaidToday() && (i.statusText() == null
                        || (!i.statusText().contains("PRÓXIMA CUOTA") && !"AL DÍA".equalsIgnoreCase(i.statusText()))))
                .count();
        BigDecimal totalCuotas = items.stream()
                .filter(i -> !i.isPaidToday() && (i.statusText() == null
                        || (!i.statusText().contains("PRÓXIMA CUOTA") && !"AL DÍA".equalsIgnoreCase(i.statusText()))))
                .map(CollectionItem::installmentPending)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalBalance = items.stream()
                .map(CollectionItem::loanBalance)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        String jornadaPrefix = (activeOperatingDate != null && !activeOperatingDate.equals(LocalDate.now()))
                ? "Jornada activa: " + activeOperatingDate + " • "
                : "";
        lblCounter.setText(jornadaPrefix + total + " clientes en vista • " + pending + " pendientes de cobro");
        lblFooterClients.setText("Total mostrados: " + total);
        lblFooterPending.setText("Pendientes: " + pending);
        lblFooterTotalCuotas.setText("Cuotas pendientes: " + CURRENCY.format(totalCuotas));
        lblFooterTotalBalance.setText("Cartera total: " + CURRENCY.format(totalBalance));
    }

    private static String getInitials(String fullName) {
        if (fullName == null || fullName.isBlank()) return "CL";
        String[] parts = fullName.trim().split("\\s+");
        if (parts.length >= 2) {
            return (parts[0].substring(0, 1) + parts[1].substring(0, 1)).toUpperCase();
        }
        return fullName.substring(0, Math.min(2, fullName.length())).toUpperCase();
    }

    private void showQuickNonPaymentDialog(CollectionItem item) {
        if (followUpService == null || item == null || item.loanId() == null) return;
        Dialog<ButtonType> dlg = new Dialog<>();
        if (primaryStage != null) dlg.initOwner(primaryStage);
        dlg.setTitle("Novedad de No Pago — " + item.fullName());
        dlg.setHeaderText("Registrar visita sin pago (" + item.fullName() + ")");

        ComboBox<String> cmbReason = new ComboBox<>();
        cmbReason.getItems().addAll(
                "No estaba en el domicilio",
                "Negocio / local cerrado",
                "Pidió pasar más tarde",
                "Sin dinero hoy",
                "Otro motivo"
        );
        cmbReason.setValue("No estaba en el domicilio");
        cmbReason.setMaxWidth(Double.MAX_VALUE);

        TextArea txtNotes = new TextArea();
        txtNotes.setPromptText("Nota adicional (opcional, ej. regresa a las 5pm)...");
        txtNotes.setPrefRowCount(3);
        txtNotes.setWrapText(true);

        VBox content = new VBox(8,
                new Label("Motivo de la visita no efectiva:"),
                cmbReason,
                new Label("Observación adicional (opcional):"),
                txtNotes
        );
        content.setPadding(new Insets(10, 4, 4, 4));
        content.setPrefWidth(390);
        dlg.getDialogPane().setContent(content);

        ButtonType btnSave = new ButtonType("Guardar Novedad", ButtonBar.ButtonData.OK_DONE);
        dlg.getDialogPane().getButtonTypes().setAll(ButtonType.CANCEL, btnSave);

        dlg.showAndWait().ifPresent(choice -> {
            if (choice == btnSave) {
                try {
                    String label = cmbReason.getValue() != null ? cmbReason.getValue().trim() : "No pagó";
                    String extra = txtNotes.getText() != null ? txtNotes.getText().trim() : "";
                    String formatted = extra.isBlank() ? label : (label + " — " + extra);
                    String id = "npv-" + System.currentTimeMillis() + "-" + (int) (Math.random() * 1000);
                    followUpService.visit(id, item.loanId(), formatted);
                    refreshData();
                    if (onDataUpdated != null) onDataUpdated.run();
                } catch (Exception ex) {
                    showAlert(Alert.AlertType.ERROR, "Error", "No se pudo registrar la novedad: " + ex.getMessage());
                }
            }
        });
    }

    private void openMap(String address, String neighborhood) {
        try {
            String city = systemSettingRepository != null
                    ? systemSettingRepository.findById("company_city").map(SystemSettingEntity::getSettingValue).orElse("")
                    : "";
            String combined = ((address != null ? address : "") + ", " + (neighborhood != null ? neighborhood : "")
                    + (city.isBlank() ? "" : ", " + city) + ", Colombia").replaceAll("^[,\\s]+", "");
            if (combined.equalsIgnoreCase("Colombia")) {
                showAlert(Alert.AlertType.WARNING, "Dirección Incompleta", "El cliente no tiene dirección registrada.");
                return;
            }
            String query = java.net.URLEncoder.encode(combined, java.nio.charset.StandardCharsets.UTF_8);
            if (java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
                java.awt.Desktop.getDesktop().browse(new java.net.URI("https://www.google.com/maps/search/?api=1&query=" + query));
            } else {
                showAlert(Alert.AlertType.WARNING, "Navegador no disponible", "No se pudo abrir Google Maps automáticamente en este equipo.");
            }
        } catch (Exception ex) {
            showAlert(Alert.AlertType.ERROR, "Error al abrir mapa", "No se pudo abrir Google Maps: " + ex.getMessage());
        }
    }

    private Optional<PaymentEntity> findLatestValidPayment(String loanId) {
        if (paymentRepository == null || loanId == null) return Optional.empty();
        String todayPrefix = activeOperatingDate != null ? activeOperatingDate.toString() : LocalDate.now().toString();
        List<PaymentEntity> valid = paymentRepository.findByLoanId(loanId).stream()
                .filter(p -> !"ANULADO".equalsIgnoreCase(p.getStatus())
                        && !"REVERTIDO".equalsIgnoreCase(p.getStatus())
                        && !"REVERSED".equalsIgnoreCase(p.getStatus()))
                .sorted(Comparator.comparing((PaymentEntity p) -> p.getCreatedAt() != null ? p.getCreatedAt() : "").reversed())
                .toList();
        return valid.stream()
                .filter(p -> p.getCreatedAt() != null && p.getCreatedAt().startsWith(todayPrefix))
                .findFirst()
                .or(() -> valid.stream().findFirst());
    }

    private String resolveTargetWhatsAppPhone(CollectionItem item) {
        if (customerRepository != null && item.customerId() != null) {
            Optional<CustomerEntity> cust = customerRepository.findById(item.customerId());
            if (cust.isPresent() && cust.get().getAltPhone() != null && !cust.get().getAltPhone().isBlank()) {
                return cust.get().getAltPhone();
            }
        }
        return item.phone();
    }

    private String resolveCollectorDisplayName(String collectorId) {
        if (collectorId != null && !collectorId.isBlank() && appUserRepository != null) {
            Optional<String> name = appUserRepository.findById(collectorId).map(AppUserEntity::getFullName);
            if (name.isPresent() && !name.get().isBlank()) {
                return name.get();
            }
        }
        return UserSessionContext.getSession().map(UserSession::fullName).orElse("Cobrador de Ruta");
    }

    private String formatPaymentTimestamp(String createdAt) {
        if (createdAt == null || createdAt.isBlank()) {
            return LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"));
        }
        try {
            LocalDateTime dt = LocalDateTime.parse(createdAt.length() >= 19 ? createdAt.substring(0, 19) : createdAt);
            return dt.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"));
        } catch (Exception ex) {
            return createdAt.replace("T", " ");
        }
    }

    private void sendQuickWhatsAppFor(CollectionItem item) {
        String companyName = systemSettingRepository != null
                ? systemSettingRepository.findById("company_name").map(SystemSettingEntity::getSettingValue).orElse("SISTEMA DE CARTERA")
                : "SISTEMA DE CARTERA";
        String targetPhone = resolveTargetWhatsAppPhone(item);

        String msg;
        if (item.isPaidToday()) {
            Optional<PaymentEntity> realPayment = findLatestValidPayment(item.loanId());
            String receiptId = realPayment.map(PaymentEntity::getId).orElse("REC-" + item.loanId());
            BigDecimal paidAmt = realPayment.map(PaymentEntity::getAmount).orElse(item.installmentAmount());
            String method = realPayment.map(PaymentEntity::getMethod).orElse("EFECTIVO");
            String collectorName = resolveCollectorDisplayName(realPayment.map(PaymentEntity::getCollectorId).orElse(null));
            int instCount = realPayment
                    .map(p -> paymentAllocationRepository != null ? Math.max(1, paymentAllocationRepository.findByPaymentId(p.getId()).size()) : 1)
                    .orElse(1);
            String ts = realPayment.map(p -> OfficialReceiptService.formatIsoToDisplay(p.getCreatedAt()))
                    .orElse(OfficialReceiptService.nowDisplay());
            String instLabel = instCount > 1 ? instCount + " cuotas" : "Cuota #" + item.installmentNumber();
            String loanShort = item.loanId() != null && item.loanId().length() > 8
                    ? "#" + item.loanId().substring(0, 8).toUpperCase()
                    : (item.loanId() != null ? item.loanId() : "");

            OfficialReceiptModel draft = new OfficialReceiptModel(
                    OfficialReceiptService.localCode(receiptId),
                    "PAYMENT",
                    receiptId,
                    companyName,
                    "",
                    item.fullName(),
                    item.documentNumber(),
                    targetPhone,
                    loanShort,
                    paidAmt,
                    "APPROVED",
                    ts,
                    "Pago de cuota · " + instLabel,
                    instLabel,
                    item.installmentAmount(),
                    item.loanBalance().max(BigDecimal.ZERO),
                    method,
                    null,
                    null,
                    0,
                    "",
                    null,
                    null,
                    null,
                    "",
                    "",
                    collectorName,
                    "",
                    false
            );
            OfficialReceiptModel published = OfficialReceiptService.publishOrFallback(draft);
            msg = WhatsAppReceiptUtil.formatOfficialReceiptWhatsAppMessage(published);
        } else {
            BigDecimal paid = item.loanTotal().subtract(item.loanBalance()).max(BigDecimal.ZERO);
            String todayStr = activeOperatingDate != null ? activeOperatingDate.toString() : LocalDate.now().toString();
            int overdueCount = (item.overdueTotal() != null && item.overdueTotal().compareTo(BigDecimal.ZERO) > 0) ? 1 : 0;
            String nextDue = todayStr;
            if (installmentRepository != null) {
                List<InstallmentEntity> insts = installmentRepository.findByLoanId(item.loanId());
                overdueCount = (int) insts.stream().filter(i ->
                        i.getPendingAmount() != null && i.getPendingAmount().compareTo(BigDecimal.ZERO) > 0
                        && i.getDueDate() != null && i.getDueDate().compareTo(todayStr) < 0
                ).count();
                nextDue = insts.stream()
                        .filter(i -> i.getPendingAmount() != null && i.getPendingAmount().compareTo(BigDecimal.ZERO) > 0 && i.getDueDate() != null)
                        .map(InstallmentEntity::getDueDate)
                        .sorted()
                        .findFirst()
                        .orElse(todayStr);
            }
            msg = WhatsAppReceiptUtil.generateAccountStatementMessage(
                    companyName,
                    item.fullName(),
                    item.loanId(),
                    item.loanTotal(),
                    paid,
                    item.loanBalance(),
                    overdueCount,
                    item.installmentPending(),
                    nextDue
            );
        }
        if (!WhatsAppReceiptUtil.sendViaWhatsApp(targetPhone, msg)) {
            showAlert(Alert.AlertType.WARNING, "WhatsApp",
                    "El mensaje se copió al portapapeles, pero no se pudo abrir WhatsApp automáticamente. Verifique el número (" + targetPhone + ").");
        }
    }

    private void showReceiptFor(CollectionItem item) {
        String companyName = systemSettingRepository != null
                ? systemSettingRepository.findById("company_name").map(SystemSettingEntity::getSettingValue).orElse("SISTEMA DE CARTERA")
                : "SISTEMA DE CARTERA";
        String targetPhone = resolveTargetWhatsAppPhone(item);
        Optional<PaymentEntity> realPayment = findLatestValidPayment(item.loanId());

        String receiptId = realPayment.map(PaymentEntity::getId)
                .orElse("REC-" + (item.loanId().length() > 8 ? item.loanId().substring(0, 8) : item.loanId()));
        BigDecimal paidAmt = realPayment.map(PaymentEntity::getAmount).orElse(item.installmentAmount());
        String method = realPayment.map(PaymentEntity::getMethod).orElse("EFECTIVO");
        String collectorName = resolveCollectorDisplayName(realPayment.map(PaymentEntity::getCollectorId).orElse(null));
        int instCount = realPayment
                .map(p -> paymentAllocationRepository != null ? Math.max(1, paymentAllocationRepository.findByPaymentId(p.getId()).size()) : 1)
                .orElse(1);
        String ts = realPayment.map(p -> formatPaymentTimestamp(p.getCreatedAt())).orElse(null);

        ReceiptDialog.ReceiptData rData = new ReceiptDialog.ReceiptData(
                receiptId,
                item.fullName(),
                item.documentNumber(),
                item.loanId(),
                paidAmt,
                item.loanBalance(),
                instCount,
                collectorName,
                method,
                companyName,
                targetPhone
        );
        new ReceiptDialog(rData, ts, primaryStage).show();
    }
}
