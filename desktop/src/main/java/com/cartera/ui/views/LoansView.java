package com.cartera.ui.views;

import com.cartera.customers.application.AttachmentService;
import com.cartera.infrastructure.persistence.entity.CustomerEntity;
import com.cartera.infrastructure.persistence.entity.InstallmentEntity;
import com.cartera.infrastructure.persistence.entity.LoanEntity;
import com.cartera.infrastructure.persistence.entity.RouteEntity;
import com.cartera.infrastructure.persistence.repository.CustomerRepository;
import com.cartera.infrastructure.persistence.repository.InstallmentRepository;
import com.cartera.infrastructure.persistence.repository.LoanRepository;
import com.cartera.infrastructure.persistence.repository.PaymentRepository;
import com.cartera.infrastructure.persistence.repository.RouteRepository;
import com.cartera.infrastructure.persistence.repository.SystemSettingRepository;
import com.cartera.infrastructure.security.UserSession;
import com.cartera.infrastructure.security.UserSessionContext;
import com.cartera.loans.application.CancelLoanUseCase;
import com.cartera.loans.application.EditUnpaidLoanUseCase;
import com.cartera.loans.application.RescheduleLoanDueDatesUseCase;
import com.cartera.ui.util.UiLabels;
import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Modality;
import javafx.stage.Stage;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

public class LoansView extends VBox {
    private static final NumberFormat CURRENCY = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-CO"));
    static {
        CURRENCY.setMaximumFractionDigits(0);
    }

    private final LoanRepository loanRepository;
    private final CustomerRepository customerRepository;
    private final com.cartera.loans.application.CreateLoanUseCase createLoanUseCase;
    private final com.cartera.renewals.application.RenewLoanUseCase renewLoanUseCase;
    private final CancelLoanUseCase cancelLoanUseCase;
    private final InstallmentRepository installmentRepository;
    private final SystemSettingRepository settingRepository;
    private final RouteRepository routeRepository;
    private final javafx.stage.Stage ownerStage;
    private final Runnable onLoanCreatedCallback;
    private AttachmentService attachmentService;

    private final ObservableList<LoanEntity> loansList = FXCollections.observableArrayList();
    private FilteredList<LoanEntity> filteredLoans;
    private TextField searchField;
    private ComboBox<String> cmbStatusFilter;
    private Button btnMigrate;
    private Map<String, String> customerNames = Map.of();
    private Map<String, String> routeNames = Map.of();

    private final Label lblFooterCount = new Label();
    private final Label lblFooterPrincipal = new Label();
    private final Label lblFooterTotalAgreed = new Label();

    private com.cartera.customers.application.CreateCustomerWithLoanUseCase createCustomerWithLoanUseCase;
    private java.util.function.Consumer<String> onOpenCustomer360;
    private EditUnpaidLoanUseCase editUnpaidLoanUseCase;
    private RescheduleLoanDueDatesUseCase rescheduleLoanDueDatesUseCase;
    private PaymentRepository paymentRepository;
    private java.util.function.Function<String, BigDecimal> routeBaseLookup;

    public void setEditUseCases(
            EditUnpaidLoanUseCase editUnpaidLoanUseCase,
            RescheduleLoanDueDatesUseCase rescheduleLoanDueDatesUseCase,
            PaymentRepository paymentRepository
    ) {
        this.editUnpaidLoanUseCase = editUnpaidLoanUseCase;
        this.rescheduleLoanDueDatesUseCase = rescheduleLoanDueDatesUseCase;
        this.paymentRepository = paymentRepository;
    }

    public void setRouteBaseLookup(java.util.function.Function<String, BigDecimal> routeBaseLookup) {
        this.routeBaseLookup = routeBaseLookup;
    }

    public void setAttachmentService(AttachmentService attachmentService) {
        this.attachmentService = attachmentService;
    }

    public void setCreateCustomerWithLoanUseCase(com.cartera.customers.application.CreateCustomerWithLoanUseCase useCase) {
        this.createCustomerWithLoanUseCase = useCase;
    }

    public void setOnOpenCustomer360(java.util.function.Consumer<String> onOpenCustomer360) {
        this.onOpenCustomer360 = onOpenCustomer360;
    }

    public void clearFilters() {
        if (searchField != null) searchField.clear();
        if (cmbStatusFilter != null) cmbStatusFilter.setValue("TODOS");
        applyFilters();
    }

    public LoansView(LoanRepository loanRepository,
                     CustomerRepository customerRepository,
                     InstallmentRepository installmentRepository,
                     com.cartera.loans.application.CreateLoanUseCase createLoanUseCase,
                     com.cartera.renewals.application.RenewLoanUseCase renewLoanUseCase,
                     javafx.stage.Stage ownerStage,
                     Runnable onLoanCreatedCallback) {
        this(loanRepository, customerRepository, installmentRepository, createLoanUseCase, renewLoanUseCase, null, null, null, ownerStage, onLoanCreatedCallback);
    }

    public LoansView(LoanRepository loanRepository,
                     CustomerRepository customerRepository,
                     InstallmentRepository installmentRepository,
                     com.cartera.loans.application.CreateLoanUseCase createLoanUseCase,
                     com.cartera.renewals.application.RenewLoanUseCase renewLoanUseCase,
                     SystemSettingRepository settingRepository,
                     javafx.stage.Stage ownerStage,
                     Runnable onLoanCreatedCallback) {
        this(loanRepository, customerRepository, installmentRepository, createLoanUseCase, renewLoanUseCase, null, settingRepository, null, ownerStage, onLoanCreatedCallback);
    }

    public LoansView(LoanRepository loanRepository,
                     CustomerRepository customerRepository,
                     InstallmentRepository installmentRepository,
                     com.cartera.loans.application.CreateLoanUseCase createLoanUseCase,
                     com.cartera.renewals.application.RenewLoanUseCase renewLoanUseCase,
                     CancelLoanUseCase cancelLoanUseCase,
                     SystemSettingRepository settingRepository,
                     javafx.stage.Stage ownerStage,
                     Runnable onLoanCreatedCallback) {
        this(loanRepository, customerRepository, installmentRepository, createLoanUseCase, renewLoanUseCase, cancelLoanUseCase, settingRepository, null, ownerStage, onLoanCreatedCallback);
    }

    public LoansView(LoanRepository loanRepository,
                     CustomerRepository customerRepository,
                     InstallmentRepository installmentRepository,
                     com.cartera.loans.application.CreateLoanUseCase createLoanUseCase,
                     com.cartera.renewals.application.RenewLoanUseCase renewLoanUseCase,
                     CancelLoanUseCase cancelLoanUseCase,
                     SystemSettingRepository settingRepository,
                     RouteRepository routeRepository,
                     javafx.stage.Stage ownerStage,
                     Runnable onLoanCreatedCallback) {
        this.loanRepository = loanRepository;
        this.customerRepository = customerRepository;
        this.installmentRepository = installmentRepository;
        this.createLoanUseCase = createLoanUseCase;
        this.renewLoanUseCase = renewLoanUseCase;
        this.cancelLoanUseCase = cancelLoanUseCase;
        this.settingRepository = settingRepository;
        this.routeRepository = routeRepository;
        this.ownerStage = ownerStage;
        this.onLoanCreatedCallback = onLoanCreatedCallback;

        setSpacing(18);
        setPadding(new Insets(24));
        setStyle("-fx-background-color: #f8fafc;");

        buildHeader();
        buildFilterBar();
        buildTableCard();
    }

    private void buildHeader() {
        VBox top = new VBox(10);

        VBox titleBox = new VBox(4);
        Label title = new Label("Créditos Otorgados");
        title.getStyleClass().add("section-title");
        Label subtitle = new Label("Listado de contratos, renovaciones y control de anulación auditada");
        subtitle.getStyleClass().add("muted");
        subtitle.setWrapText(true);
        titleBox.getChildren().addAll(title, subtitle);

        Button btnNewLoan = new Button("+ Otorgar Crédito");
        btnNewLoan.getStyleClass().add("btn-primary");
        btnNewLoan.setOnAction(e -> {
            if (createLoanUseCase != null) {
                var dlg = new CreateLoanDialog(createLoanUseCase, customerRepository, settingRepository, loanRepository, routeRepository, ownerStage, l -> {
                    refresh();
                    if (onLoanCreatedCallback != null) onLoanCreatedCallback.run();
                });
                dlg.setAttachmentService(attachmentService);
                dlg.setInstallmentRepository(installmentRepository);
                dlg.setCreateCustomerWithLoanUseCase(createCustomerWithLoanUseCase);
                dlg.setRouteBaseLookup(routeBaseLookup);
                dlg.showAndWait();
            }
        });

        btnMigrate = new Button("Cargar Cartulina Anterior");
        btnMigrate.setStyle("-fx-background-color: #fef3c7; -fx-text-fill: #92400e; -fx-font-weight: 800; -fx-font-size: 12px; -fx-border-color: #fde68a; -fx-border-radius: 8; -fx-background-radius: 8; -fx-cursor: hand; -fx-padding: 7 14;");
        btnMigrate.setOnAction(e -> {
            if (createLoanUseCase != null) {
                var dlg = new CreateLoanDialog(createLoanUseCase, customerRepository, settingRepository, loanRepository, routeRepository, ownerStage, l -> {
                    refresh();
                    if (onLoanCreatedCallback != null) onLoanCreatedCallback.run();
                });
                dlg.setAttachmentService(attachmentService);
                dlg.setInstallmentRepository(installmentRepository);
                dlg.setCreateCustomerWithLoanUseCase(createCustomerWithLoanUseCase);
                dlg.setMigrationMode(true);
                dlg.showAndWait();
            }
        });

        Button btnRefresh = new Button("Actualizar");
        btnRefresh.getStyleClass().add("btn-secondary");
        btnRefresh.setOnAction(e -> refresh());

        FlowPane controls = UiLabels.actionFlow(8, 8, btnMigrate, btnNewLoan, btnRefresh);
        top.getChildren().addAll(titleBox, controls);
        getChildren().add(top);
    }

    private void buildFilterBar() {
        searchField = new TextField();
        searchField.setPromptText("Buscar por cliente, código de contrato o ruta...");
        searchField.getStyleClass().add("search-field");
        searchField.setPrefWidth(300);
        searchField.textProperty().addListener((obs, old, val) -> applyFilters());

        Label lblSt = UiLabels.keepFullText(new Label("Estado:"));
        lblSt.setStyle("-fx-text-fill: #64748b; -fx-font-size: 11px; -fx-font-weight: bold;");

        cmbStatusFilter = new ComboBox<>();
        cmbStatusFilter.getItems().addAll("TODOS", "ACTIVO", "FINALIZADO", "RENOVADO", "ANULADO");
        cmbStatusFilter.setValue("TODOS");
        cmbStatusFilter.getStyleClass().add("search-field");
        cmbStatusFilter.setPrefWidth(150);
        cmbStatusFilter.valueProperty().addListener((obs, old, val) -> applyFilters());

        HBox statusGroup = new HBox(6, lblSt, cmbStatusFilter);
        statusGroup.setAlignment(Pos.CENTER_LEFT);
        FlowPane filterBar = UiLabels.actionFlow(10, 8, searchField, statusGroup);
        getChildren().add(filterBar);
    }

    private void applyFilters() {
        if (filteredLoans == null) return;
        String q = searchField != null && searchField.getText() != null
                ? searchField.getText().toLowerCase(Locale.ROOT).trim() : "";
        String statusFilter = cmbStatusFilter != null ? cmbStatusFilter.getValue() : "TODOS";

        filteredLoans.setPredicate(l -> {
            if (statusFilter != null && !"TODOS".equalsIgnoreCase(statusFilter)) {
                String st = l.getStatus() != null ? l.getStatus().toUpperCase(Locale.ROOT) : "";
                if ("FINALIZADO".equalsIgnoreCase(statusFilter)) {
                    if (!("FINALIZADO".equals(st) || "COMPLETADO".equals(st) || "PAGADO".equals(st) || "PAID".equals(st))) {
                        return false;
                    }
                } else if (!statusFilter.equalsIgnoreCase(st)) {
                    return false;
                }
            }
            if (q.isBlank()) return true;
            String custName = customerNames.getOrDefault(l.getCustomerId(), "").toLowerCase(Locale.ROOT);
            String rName = routeNames.getOrDefault(l.getRouteId(), l.getRouteId() != null ? l.getRouteId() : "").toLowerCase(Locale.ROOT);
            String id = l.getId() != null ? l.getId().toLowerCase(Locale.ROOT) : "";
            return custName.contains(q) || rName.contains(q) || id.contains(q);
        });
        updateFooterTotals();
    }

    @SuppressWarnings("unchecked")
    private void buildTableCard() {
        VBox tableCard = new VBox();
        tableCard.getStyleClass().add("table-card");
        VBox.setVgrow(tableCard, Priority.ALWAYS);

        TableView<LoanEntity> table = new TableView<>();
        table.setRowFactory(tv -> {
            TableRow<LoanEntity> row = new TableRow<>();
            row.setOnMouseClicked(event -> {
                if (event.getClickCount() == 2 && !row.isEmpty() && onOpenCustomer360 != null) {
                    onOpenCustomer360.accept(row.getItem().getCustomerId());
                }
            });
            return row;
        });
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        table.setPlaceholder(UiLabels.emptyState("Sin créditos otorgados", "Los contratos de crédito vigentes y cancelados aparecerán en este listado."));
        VBox.setVgrow(table, Priority.ALWAYS);

        // 1. Cliente con Avatar
        TableColumn<LoanEntity, LoanEntity> colCustomer = new TableColumn<>("CLIENTE");
        colCustomer.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue()));
        colCustomer.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(LoanEntity l, boolean empty) {
                super.updateItem(l, empty);
                if (empty || l == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    HBox box = new HBox(12);
                    box.setAlignment(Pos.CENTER_LEFT);

                    String name = customerNames.getOrDefault(l.getCustomerId(), "Cliente #" + l.getCustomerId());
                    Label lblInitials = new Label(getInitials(name));
                    lblInitials.setStyle("-fx-text-fill: white; -fx-font-weight: bold; -fx-font-size: 11px;");
                    StackPane avatar = new StackPane(lblInitials);
                    avatar.setPrefSize(34, 34);
                    avatar.setMinSize(34, 34);
                    avatar.setMaxSize(34, 34);
                    avatar.setStyle("-fx-background-color: linear-gradient(to bottom right, #0ea5e9, #0284c7); -fx-background-radius: 17;");

                    VBox textGroup = new VBox(2);
                    Label lblName = new Label(name);
                    lblName.setStyle("-fx-text-fill: #0f172a; -fx-font-weight: bold; -fx-font-size: 13px;");

                    String rName = routeNames.getOrDefault(l.getRouteId(), l.getRouteId() != null ? l.getRouteId() : "Sin Ruta");
                    String contractCode = l.getId() != null ? "N° " + (l.getId().length() > 8 ? l.getId().substring(0, 8).toUpperCase() : l.getId().toUpperCase()) : "Contrato";
                    Label lblId = new Label(contractCode + " • " + rName);
                    lblId.setStyle("-fx-text-fill: #64748b; -fx-font-size: 11px;");

                    textGroup.getChildren().addAll(lblName, lblId);
                    box.getChildren().addAll(avatar, textGroup);
                    setGraphic(box);
                    setText(null);
                }
            }
        });
        colCustomer.setPrefWidth(240);
        colCustomer.setComparator(Comparator.comparing(l -> customerNames.getOrDefault(l.getCustomerId(), ""), String.CASE_INSENSITIVE_ORDER));

        // 2. Capital Inicial
        TableColumn<LoanEntity, LoanEntity> colPrincipal = new TableColumn<>("CAPITAL INICIAL");
        colPrincipal.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue()));
        colPrincipal.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(LoanEntity l, boolean empty) {
                super.updateItem(l, empty);
                if (empty || l == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    VBox box = new VBox(2);
                    box.setAlignment(Pos.CENTER_LEFT);
                    Label amount = new Label(CURRENCY.format(l.getPrincipal()));
                    amount.setStyle("-fx-text-fill: #0f172a; -fx-font-weight: bold; -fx-font-size: 13px;");
                    Label tag = new Label("Desembolsado");
                    tag.setStyle("-fx-text-fill: #64748b; -fx-font-size: 11px;");
                    box.getChildren().addAll(amount, tag);
                    setGraphic(box);
                    setText(null);
                }
            }
        });
        colPrincipal.setPrefWidth(135);
        colPrincipal.setComparator(Comparator.comparing(l -> l.getPrincipal() != null ? l.getPrincipal() : BigDecimal.ZERO));

        // 3. Total Pactado
        TableColumn<LoanEntity, LoanEntity> colTotal = new TableColumn<>("TOTAL PACTADO");
        colTotal.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue()));
        colTotal.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(LoanEntity l, boolean empty) {
                super.updateItem(l, empty);
                if (empty || l == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    VBox box = new VBox(2);
                    box.setAlignment(Pos.CENTER_LEFT);
                    Label amount = new Label(CURRENCY.format(l.getTotalAgreed()));
                    amount.setStyle("-fx-text-fill: #2563eb; -fx-font-weight: bold; -fx-font-size: 13px;");
                    Label tag = new Label("Capital + Interés");
                    tag.setStyle("-fx-text-fill: #64748b; -fx-font-size: 11px;");
                    box.getChildren().addAll(amount, tag);
                    setGraphic(box);
                    setText(null);
                }
            }
        });
        colTotal.setPrefWidth(145);
        colTotal.setComparator(Comparator.comparing(l -> l.getTotalAgreed() != null ? l.getTotalAgreed() : BigDecimal.ZERO));

        // 4. Plazo y Cuotas
        TableColumn<LoanEntity, LoanEntity> colTerms = new TableColumn<>("PLAZO Y CUOTAS");
        colTerms.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue()));
        colTerms.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(LoanEntity l, boolean empty) {
                super.updateItem(l, empty);
                if (empty || l == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    VBox box = new VBox(2);
                    box.setAlignment(Pos.CENTER_LEFT);
                    Label terms = new Label(l.getInstallmentCount() + " cuotas (" + l.getFrequency() + ")");
                    terms.setStyle("-fx-text-fill: #1e293b; -fx-font-weight: 500; -fx-font-size: 13px;");
                    Label tag = new Label("Modalidad de cobro");
                    tag.setStyle("-fx-text-fill: #64748b; -fx-font-size: 11px;");
                    box.getChildren().addAll(terms, tag);
                    setGraphic(box);
                    setText(null);
                }
            }
        });
        colTerms.setPrefWidth(150);

        // 5. Fecha Inicio
        TableColumn<LoanEntity, LoanEntity> colDate = new TableColumn<>("FECHA INICIO");
        colDate.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue()));
        colDate.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(LoanEntity l, boolean empty) {
                super.updateItem(l, empty);
                if (empty || l == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    VBox box = new VBox(2);
                    box.setAlignment(Pos.CENTER_LEFT);
                    Label date = new Label(l.getStartDate());
                    date.setStyle("-fx-text-fill: #334155; -fx-font-size: 13px;");
                    Label tag = new Label("Desembolso");
                    tag.setStyle("-fx-text-fill: #64748b; -fx-font-size: 11px;");
                    box.getChildren().addAll(date, tag);
                    setGraphic(box);
                    setText(null);
                }
            }
        });
        colDate.setPrefWidth(120);

        // 6. Estado
        TableColumn<LoanEntity, String> colStatus = new TableColumn<>("ESTADO");
        colStatus.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue().getStatus()));
        colStatus.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(String text, boolean empty) {
                super.updateItem(text, empty);
                if (empty || text == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    Label badge = new Label();
                    badge.setAlignment(Pos.CENTER);
                    String base = "-fx-padding: 4 12; -fx-background-radius: 20; -fx-font-weight: bold; -fx-font-size: 11px;";
                    if ("FINALIZADO".equalsIgnoreCase(text) || "COMPLETADO".equalsIgnoreCase(text)
                            || "PAGADO".equalsIgnoreCase(text) || "PAID".equalsIgnoreCase(text)) {
                        badge.setText("FINALIZADO");
                        badge.setStyle(base + "-fx-background-color: #ecfdf5; -fx-text-fill: #047857; -fx-border-color: #a7f3d0; -fx-border-radius: 20;");
                    } else if ("RENOVADO".equalsIgnoreCase(text)) {
                        badge.setText("RENOVADO");
                        badge.setStyle(base + "-fx-background-color: #f5f3ff; -fx-text-fill: #6d28d9; -fx-border-color: #ddd6fe; -fx-border-radius: 20;");
                    } else if ("ANULADO".equalsIgnoreCase(text)) {
                        badge.setText("ANULADO");
                        badge.setStyle(base + "-fx-background-color: #fef2f2; -fx-text-fill: #dc2626; -fx-border-color: #fecaca; -fx-border-radius: 20;");
                    } else {
                        badge.setText(text.toUpperCase());
                        badge.setStyle(base + "-fx-background-color: #eff6ff; -fx-text-fill: #2563eb; -fx-border-color: #bfdbfe; -fx-border-radius: 20;");
                    }
                    setGraphic(badge);
                    setText(null);
                }
            }
        });
        colStatus.setPrefWidth(125);

        // 7. Acciones (Ver Cuotas siempre + Renovar y Anular Crédito para activos)
        TableColumn<LoanEntity, LoanEntity> colAction = new TableColumn<>("ACCIONES");
        colAction.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue()));
        colAction.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(LoanEntity l, boolean empty) {
                super.updateItem(l, empty);
                if (empty || l == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    HBox box = new HBox(6);
                    box.setAlignment(Pos.CENTER_LEFT);

                    if (installmentRepository != null) {
                        Button btnPlan = UiLabels.keepFullText(new Button("Ver Cuotas"));
                        btnPlan.setStyle("-fx-background-color: #f8fafc; -fx-border-color: #cbd5e1; -fx-border-radius: 6; -fx-text-fill: #334155; -fx-font-size: 10.5px; -fx-font-weight: bold; -fx-padding: 4 8; -fx-background-radius: 6; -fx-cursor: hand;");
                        btnPlan.setOnAction(e -> showLoanInstallmentsModal(l));
                        box.getChildren().add(btnPlan);
                    }

                    if ("ACTIVO".equalsIgnoreCase(l.getStatus())) {
                        Button btnRenew = UiLabels.keepFullText(new Button("Renovar"));
                        btnRenew.setStyle("-fx-background-color: #ffffff; -fx-border-color: #cbd5e1; -fx-border-radius: 6; -fx-text-fill: #334155; -fx-font-size: 10.5px; -fx-font-weight: bold; -fx-padding: 4 8; -fx-background-radius: 6; -fx-cursor: hand;");
                        btnRenew.setOnAction(e -> {
                            if (renewLoanUseCase != null) {
                                String name = customerNames.getOrDefault(l.getCustomerId(), "Cliente #" + l.getCustomerId());
                                new RenewLoanDialog(l, name, renewLoanUseCase, installmentRepository, settingRepository, ownerStage, res -> {
                                    refresh();
                                    if (onLoanCreatedCallback != null) onLoanCreatedCallback.run();
                                }).showAndWait();
                            }
                        });
                        box.getChildren().add(btnRenew);

                        // Solo ADMIN y SUPERVISOR ven Editar sin abonos, Reprogramar fecha y Anular Crédito
                        if (UserSessionContext.canCurrentUserReverseOrCancel()) {
                            if (editUnpaidLoanUseCase != null && canEditUnpaidLoan(l)) {
                                Button btnEditLoan = UiLabels.keepFullText(new Button("Editar"));
                                btnEditLoan.setStyle("-fx-background-color: #f0fdfa; -fx-border-color: #99f6e4; -fx-border-radius: 6; -fx-text-fill: #0f766e; -fx-font-size: 10.5px; -fx-font-weight: bold; -fx-padding: 4 8; -fx-background-radius: 6; -fx-cursor: hand;");
                                btnEditLoan.setOnAction(e -> openEditLoanDialog(l, EditLoanDialog.Mode.EDIT_UNPAID));
                                box.getChildren().add(btnEditLoan);
                            }
                            if (rescheduleLoanDueDatesUseCase != null) {
                                Button btnResched = UiLabels.keepFullText(new Button("Fechas"));
                                btnResched.setStyle("-fx-background-color: #eef2ff; -fx-border-color: #c7d2fe; -fx-border-radius: 6; -fx-text-fill: #3730a3; -fx-font-size: 10.5px; -fx-font-weight: bold; -fx-padding: 4 8; -fx-background-radius: 6; -fx-cursor: hand;");
                                btnResched.setOnAction(e -> openEditLoanDialog(l, EditLoanDialog.Mode.RESCHEDULE_DATES));
                                box.getChildren().add(btnResched);
                            }
                            if (cancelLoanUseCase != null) {
                                Button btnCancelLoan = UiLabels.keepFullText(new Button("Anular"));
                                btnCancelLoan.setStyle("-fx-background-color: #fef2f2; -fx-border-color: #fecaca; -fx-border-radius: 6; -fx-text-fill: #dc2626; -fx-font-size: 10.5px; -fx-font-weight: bold; -fx-padding: 4 8; -fx-background-radius: 6; -fx-cursor: hand;");
                                btnCancelLoan.setOnAction(e -> promptAndCancelLoan(l));
                                box.getChildren().add(btnCancelLoan);
                            }
                        }
                    }
                    setGraphic(box);
                    setText(null);
                }
            }
        });
        colAction.setMinWidth(320);
        colAction.setPrefWidth(340);

        table.getColumns().addAll(colCustomer, colPrincipal, colTotal, colTerms, colDate, colStatus, colAction);
        filteredLoans = new FilteredList<>(loansList, p -> true);
        SortedList<LoanEntity> sortedLoans = new SortedList<>(filteredLoans);
        sortedLoans.comparatorProperty().bind(table.comparatorProperty());
        table.setItems(sortedLoans);

        // Footer Summary Bar
        HBox footer = new HBox(28);
        footer.getStyleClass().add("table-card-footer");
        footer.setAlignment(Pos.CENTER_LEFT);

        lblFooterCount.setStyle("-fx-text-fill: #64748b; -fx-font-size: 12px;");
        lblFooterPrincipal.setStyle("-fx-text-fill: #0f172a; -fx-font-size: 12px; -fx-font-weight: bold;");
        lblFooterTotalAgreed.setStyle("-fx-text-fill: #2563eb; -fx-font-size: 12px; -fx-font-weight: bold;");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        footer.getChildren().addAll(lblFooterCount, spacer, lblFooterPrincipal, lblFooterTotalAgreed);

        tableCard.getChildren().addAll(table, footer);
        getChildren().add(tableCard);
    }

    @SuppressWarnings("unchecked")
    private void showLoanInstallmentsModal(LoanEntity loan) {
        if (installmentRepository == null) return;
        Stage modal = new Stage();
        modal.initModality(Modality.WINDOW_MODAL);
        if (ownerStage != null) modal.initOwner(ownerStage);
        String custName = customerNames.getOrDefault(loan.getCustomerId(), loan.getCustomerId());
        String shortId = loan.getId().length() > 8 ? loan.getId().substring(0, 8).toUpperCase() : loan.getId();
        modal.setTitle("Plan de Cuotas — Crédito #" + shortId + " (" + custName + ")");

        TableView<InstallmentEntity> tbl = new TableView<>();
        tbl.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        tbl.setPlaceholder(UiLabels.emptyState("Sin cuotas registradas", "Este contrato no tiene cuotas."));
        VBox.setVgrow(tbl, Priority.ALWAYS);

        TableColumn<InstallmentEntity, Integer> cNum = new TableColumn<>("#");
        cNum.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue().getInstallmentNumber()));
        cNum.setPrefWidth(55);

        TableColumn<InstallmentEntity, String> cDate = new TableColumn<>("VENCIMIENTO");
        cDate.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue().getDueDate()));
        cDate.setPrefWidth(100);

        TableColumn<InstallmentEntity, BigDecimal> cVal = new TableColumn<>("VALOR");
        cVal.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue().getAmount()));
        cVal.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(BigDecimal v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty || v == null ? null : CURRENCY.format(v));
            }
        });

        TableColumn<InstallmentEntity, BigDecimal> cPaid = new TableColumn<>("ABONADO");
        cPaid.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue().getPaidAmount() != null ? d.getValue().getPaidAmount() : BigDecimal.ZERO));
        cPaid.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(BigDecimal v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty || v == null ? null : CURRENCY.format(v));
            }
        });

        TableColumn<InstallmentEntity, BigDecimal> cPend = new TableColumn<>("PENDIENTE");
        cPend.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue().getPendingAmount()));
        cPend.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(BigDecimal v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty || v == null ? null : CURRENCY.format(v));
            }
        });

        String todayStr = LocalDate.now().toString();
        TableColumn<InstallmentEntity, String> cSt = new TableColumn<>("ESTADO");
        cSt.setCellValueFactory(d -> {
            InstallmentEntity i = d.getValue();
            String st = i.getStatus() != null ? i.getStatus().toUpperCase() : "PENDIENTE";
            if (!"PAGADA".equals(st) && !"ADELANTADA".equals(st) && !"ANULADA".equals(st)
                    && i.getPendingAmount().compareTo(BigDecimal.ZERO) > 0
                    && i.getDueDate() != null && i.getDueDate().compareTo(todayStr) < 0) {
                return new SimpleObjectProperty<>("VENCIDA");
            }
            return new SimpleObjectProperty<>(st);
        });

        tbl.getColumns().addAll(cNum, cDate, cVal, cPaid, cPend, cSt);
        tbl.setItems(FXCollections.observableArrayList(installmentRepository.findByLoanIdOrderByInstallmentNumberAsc(loan.getId())));

        Button btnClose = new Button("Cerrar");
        btnClose.getStyleClass().add("btn-secondary");
        btnClose.setOnAction(e -> modal.close());
        HBox bot = new HBox(btnClose);
        bot.setAlignment(Pos.CENTER_RIGHT);

        Label header = new Label(custName + " · Prestado: " + CURRENCY.format(loan.getPrincipal()) + " · Pactado: " + CURRENCY.format(loan.getTotalAgreed()) + " (" + loan.getStatus() + ")");
        header.setStyle("-fx-text-fill: #0f172a; -fx-font-weight: bold; -fx-font-size: 13px;");

        VBox root = new VBox(12, header, tbl, bot);
        root.setPadding(new Insets(18));
        root.setPrefSize(640, 420);
        Scene scene = new Scene(root);
        var css = getClass().getResource("/ui/theme.css");
        if (css != null) scene.getStylesheets().add(css.toExternalForm());
        modal.setScene(scene);
        modal.showAndWait();
    }

    private boolean canEditUnpaidLoan(LoanEntity l) {
        if (l == null || l.getPreviousLoanId() != null) return false;
        if (paymentRepository != null) {
            boolean hasActivePay = paymentRepository.findByLoanId(l.getId()).stream()
                    .anyMatch(p -> "APLICADO".equalsIgnoreCase(p.getStatus()) || "REGISTRADO".equalsIgnoreCase(p.getStatus()));
            if (hasActivePay) return false;
        }
        if (installmentRepository != null) {
            boolean hasPaidInst = installmentRepository.findByLoanId(l.getId()).stream()
                    .anyMatch(i -> i.getPaidAmount() != null && i.getPaidAmount().signum() > 0);
            if (hasPaidInst) return false;
        }
        return true;
    }

    private void openEditLoanDialog(LoanEntity loan, EditLoanDialog.Mode mode) {
        String name = customerNames.getOrDefault(loan.getCustomerId(), "Cliente #" + loan.getCustomerId());
        new EditLoanDialog(
                mode,
                loan,
                name,
                createLoanUseCase,
                editUnpaidLoanUseCase,
                rescheduleLoanDueDatesUseCase,
                installmentRepository,
                ownerStage,
                () -> {
                    refresh();
                    if (onLoanCreatedCallback != null) onLoanCreatedCallback.run();
                }
        ).showAndWait();
    }

    private void showAlert(Alert.AlertType type, String msg) {
        Alert alert = new Alert(type, msg);
        if (ownerStage != null) alert.initOwner(ownerStage);
        alert.showAndWait();
    }

    private void promptAndCancelLoan(LoanEntity loan) {
        if (!UserSessionContext.canCurrentUserReverseOrCancel()) {
            showAlert(Alert.AlertType.ERROR, "Operación restringida exclusivamente a Administradores y Supervisores.");
            return;
        }
        String customerName = customerNames.getOrDefault(loan.getCustomerId(), "Cliente #" + loan.getCustomerId());
        TextInputDialog dialog = new TextInputDialog();
        if (ownerStage != null) dialog.initOwner(ownerStage);
        dialog.setTitle("Anulación Auditada de Crédito");
        dialog.setHeaderText("Anular Crédito de " + customerName + " (" + CURRENCY.format(loan.getPrincipal()) + ")");
        dialog.setContentText("Ingrese el motivo obligatorio de auditoría:");

        Optional<String> result = dialog.showAndWait();
        if (result.isPresent()) {
            String reason = result.get().trim();
            if (reason.isEmpty()) {
                showAlert(Alert.AlertType.WARNING, "Debe especificar un motivo de auditoría válido.");
                return;
            }
            try {
                cancelLoanUseCase.execute(loan.getId(), reason);
                refresh();
                if (onLoanCreatedCallback != null) onLoanCreatedCallback.run();
                showAlert(Alert.AlertType.INFORMATION, "Crédito anulado y desembolso reintegrado a caja exitosamente.");
            } catch (Exception ex) {
                showAlert(Alert.AlertType.ERROR, ex.getMessage());
            }
        }
    }

    private void updateFooterTotals() {
        List<LoanEntity> visible = filteredLoans != null ? filteredLoans : loansList;
        // Evitar doble conteo de renovados y anulados en los totales colocados vigentes
        List<LoanEntity> nonCancelledNonRenewed = visible.stream()
                .filter(l -> !"ANULADO".equalsIgnoreCase(l.getStatus()) && !"RENOVADO".equalsIgnoreCase(l.getStatus()))
                .toList();
        long activeCount = visible.stream().filter(l -> "ACTIVO".equalsIgnoreCase(l.getStatus())).count();
        BigDecimal sumPrincipal = nonCancelledNonRenewed.stream()
                .map(LoanEntity::getPrincipal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal sumTotalAgreed = nonCancelledNonRenewed.stream()
                .map(LoanEntity::getTotalAgreed)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        lblFooterCount.setText("Mostrando: " + visible.size() + " contratos (" + activeCount + " activos)");
        lblFooterPrincipal.setText("Capital vigente/finalizado: " + CURRENCY.format(sumPrincipal));
        lblFooterTotalAgreed.setText("Total pactado (sin renov./anul.): " + CURRENCY.format(sumTotalAgreed));
    }

    public void refresh() {
        boolean isCollector = UserSessionContext.getSession().map(UserSession::isCollector).orElse(false);
        if (btnMigrate != null) {
            btnMigrate.setVisible(!isCollector);
            btnMigrate.setManaged(!isCollector);
        }

        customerNames = customerRepository.findAll().stream()
                .collect(Collectors.toMap(CustomerEntity::getId, CustomerEntity::getFullName, (a, b) -> a));
        if (routeRepository != null) {
            routeNames = routeRepository.findAll().stream()
                    .collect(Collectors.toMap(RouteEntity::getId, RouteEntity::getName, (a, b) -> a));
        }

        String selectedRoute = UserSessionContext.getSelectedRouteId();
        boolean filterRoute = selectedRoute != null && !"ALL".equalsIgnoreCase(selectedRoute);

        var loans = loanRepository.findAll().stream()
                .filter(l -> {
                    if ("NONE".equalsIgnoreCase(selectedRoute)) return false;
                    return !filterRoute || selectedRoute.equalsIgnoreCase(l.getRouteId());
                })
                .toList();
        loansList.setAll(loans);
        applyFilters();
    }

    private static String getInitials(String fullName) {
        if (fullName == null || fullName.isBlank()) return "CL";
        String[] parts = fullName.trim().split("\\s+");
        if (parts.length >= 2) {
            return (parts[0].substring(0, 1) + parts[1].substring(0, 1)).toUpperCase();
        }
        return fullName.substring(0, Math.min(2, fullName.length())).toUpperCase();
    }
}
