package com.cartera.ui.views;

import com.cartera.analytics.application.FraudDetectionService;
import com.cartera.analytics.application.PortfolioAnalyticsService;
import com.cartera.analytics.application.SecurityKriService;
import com.cartera.infrastructure.security.ForensicEvidenceService;
import com.cartera.infrastructure.persistence.entity.CustomerEntity;
import com.cartera.infrastructure.persistence.entity.InstallmentEntity;
import com.cartera.infrastructure.persistence.entity.LoanEntity;
import com.cartera.infrastructure.persistence.entity.PaymentEntity;
import com.cartera.infrastructure.persistence.repository.AppUserRepository;
import com.cartera.infrastructure.persistence.repository.AuditLogRepository;
import com.cartera.infrastructure.persistence.repository.CustomerRepository;
import com.cartera.infrastructure.persistence.repository.InstallmentRepository;
import com.cartera.infrastructure.persistence.repository.LoanRepository;
import com.cartera.infrastructure.persistence.repository.PaymentRepository;
import com.cartera.infrastructure.security.UserSessionContext;
import com.cartera.infrastructure.telemetry.DesktopTelemetryService;
import com.cartera.ledger.application.DoubleEntryAccountingService;
import com.cartera.ledger.application.ImmutableLedgerService;
import com.cartera.reports.application.ExcelReportExporter;
import com.cartera.ui.util.UiLabels;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import java.awt.Desktop;
import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * Vista unificada de Informes y Auditoría del Negocio con exportación ejecutiva a Excel (.xlsx).
 */
public class ReportsView extends VBox {

    private static final NumberFormat CURRENCY = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-CO"));
    static {
        CURRENCY.setMaximumFractionDigits(0);
    }

    private final LoanRepository loanRepository;
    private final InstallmentRepository installmentRepository;
    private final PaymentRepository paymentRepository;
    private final CustomerRepository customerRepository;
    private final AuditLogRepository auditLogRepository;
    private final ExcelReportExporter excelReportExporter;
    private final Stage ownerStage;
    private AppUserRepository appUserRepository;
    private PortfolioAnalyticsService analyticsService;
    private FraudDetectionService fraudDetectionService;
    private ImmutableLedgerService ledgerService;
    private DoubleEntryAccountingService doubleEntryService;
    private DesktopTelemetryService telemetryService;
    private SecurityKriService securityKriService;
    private ForensicEvidenceService forensicEvidenceService;

    public void setAppUserRepository(AppUserRepository appUserRepository) {
        this.appUserRepository = appUserRepository;
        if (auditLogRepository != null) {
            auditView = new AuditView(auditLogRepository, appUserRepository, true);
            if (forensicEvidenceService != null) {
                auditView.setForensicEvidenceService(forensicEvidenceService, ownerStage);
            }
        }
    }

    public void setFintechServices(
            PortfolioAnalyticsService analyticsService,
            FraudDetectionService fraudDetectionService,
            ImmutableLedgerService ledgerService,
            DoubleEntryAccountingService doubleEntryService,
            DesktopTelemetryService telemetryService
    ) {
        this.analyticsService = analyticsService;
        this.fraudDetectionService = fraudDetectionService;
        this.ledgerService = ledgerService;
        this.doubleEntryService = doubleEntryService;
        this.telemetryService = telemetryService;
    }

    public void setCyberResilienceServices(
            SecurityKriService securityKriService,
            ForensicEvidenceService forensicEvidenceService
    ) {
        this.securityKriService = securityKriService;
        this.forensicEvidenceService = forensicEvidenceService;
        if (auditView != null && forensicEvidenceService != null) {
            auditView.setForensicEvidenceService(forensicEvidenceService, ownerStage);
        }
    }

    private AuditView auditView;
    private StackPane contentArea;
    private VBox reportsContainer;
    private ScrollPane biRiskContainer;
    private Button btnTabReports;
    private Button btnTabBiRisk;
    private Button btnTabAudit;

    private final Label lblPar1 = new Label("0% ($ 0)");
    private final Label lblPar7 = new Label("0% ($ 0)");
    private final Label lblPar30 = new Label("0% ($ 0)");
    private final Label lblPar90 = new Label("0% ($ 0)");
    private final Label lblCashflowSummary = new Label("7d: $ 0 | 15d: $ 0 | 30d: $ 0");
    private final Label lblLedgerIntegrity = new Label("Sin verificar");
    private final Label lblTelemetrySummary = new Label("Salud del sistema: OK");
    private final Label lblKriBadge = new Label("RIESGO: PENDIENTE");
    private final Label lblKriMetrics = new Label("Evaluando postura de ciberseguridad (KRI)...");
    private final Label lblKriRecommendations = new Label();
    private final ObservableList<PortfolioAnalyticsService.VintageCohort> vintageRows = FXCollections.observableArrayList();
    private final ObservableList<FraudDetectionService.FraudAlert> fraudRows = FXCollections.observableArrayList();

    private final Label lblTotalPrincipal = new Label("$ 0");
    private final Label lblTotalInterest = new Label("$ 0");
    private final Label lblTotalCollected = new Label("$ 0");
    private final Label lblTotalOverdue = new Label("$ 0");

    public record LoanReportItem(
            String loanId,
            String customerName,
            BigDecimal principal,
            BigDecimal totalAgreed,
            BigDecimal paidAmount,
            BigDecimal balance,
            String status
    ) {}

    private final ObservableList<LoanReportItem> reportItems = FXCollections.observableArrayList();
    private final TableView<LoanReportItem> table = new TableView<>();

    public ReportsView(LoanRepository loanRepository,
                       InstallmentRepository installmentRepository,
                       PaymentRepository paymentRepository,
                       CustomerRepository customerRepository) {
        this(loanRepository, installmentRepository, paymentRepository, customerRepository, null, null, null);
    }

    public ReportsView(LoanRepository loanRepository,
                       InstallmentRepository installmentRepository,
                       PaymentRepository paymentRepository,
                       CustomerRepository customerRepository,
                       AuditLogRepository auditLogRepository) {
        this(loanRepository, installmentRepository, paymentRepository, customerRepository, auditLogRepository, null, null);
    }

    public ReportsView(LoanRepository loanRepository,
                       InstallmentRepository installmentRepository,
                       PaymentRepository paymentRepository,
                       CustomerRepository customerRepository,
                       AuditLogRepository auditLogRepository,
                       ExcelReportExporter excelReportExporter,
                       Stage ownerStage) {
        this.loanRepository = loanRepository;
        this.installmentRepository = installmentRepository;
        this.paymentRepository = paymentRepository;
        this.customerRepository = customerRepository;
        this.auditLogRepository = auditLogRepository;
        this.excelReportExporter = excelReportExporter != null
                ? excelReportExporter
                : new ExcelReportExporter(loanRepository, installmentRepository, paymentRepository, customerRepository, null, null, null);
        this.ownerStage = ownerStage;

        setSpacing(18);
        setPadding(new Insets(24));
        setStyle("-fx-background-color: #f8fafc;");

        buildHeader();
        buildContentArea();
    }

    private void buildHeader() {
        VBox top = new VBox(10);

        VBox titleBox = new VBox(4);
        Label title = new Label("Informes y Auditoría");
        title.getStyleClass().add("section-title");
        Label subtitle = new Label("Consolidado general de rentabilidad, colocación, exportación contable en Excel y auditoría");
        subtitle.getStyleClass().add("muted");
        subtitle.setWrapText(true);
        titleBox.getChildren().addAll(title, subtitle);

        // Segmented Control
        HBox segmentBar = new HBox(4);
        segmentBar.getStyleClass().add("segment-bar");
        segmentBar.setAlignment(Pos.CENTER);

        btnTabReports = UiLabels.keepFullText(new Button("Métricas y Rentabilidad"));
        btnTabReports.getStyleClass().addAll("segment-btn", "segment-btn-active");
        btnTabReports.setOnAction(e -> showSection("reports"));

        btnTabBiRisk = UiLabels.keepFullText(new Button("Analítica BI y Riesgo"));
        btnTabBiRisk.getStyleClass().add("segment-btn");
        btnTabBiRisk.setOnAction(e -> showSection("bi"));

        btnTabAudit = UiLabels.keepFullText(new Button("Auditoría del Sistema"));
        btnTabAudit.getStyleClass().add("segment-btn");
        btnTabAudit.setOnAction(e -> showSection("audit"));

        segmentBar.getChildren().addAll(btnTabReports, btnTabBiRisk, btnTabAudit);

        Button btnExportExcel = UiLabels.keepFullText(new Button("Exportar Reporte Contable en Excel (.xlsx)"));
        btnExportExcel.setStyle("-fx-background-color: #15803d; -fx-text-fill: white; -fx-font-weight: bold; -fx-font-size: 12px; -fx-padding: 8 14; -fx-background-radius: 8; -fx-cursor: hand;");
        btnExportExcel.setOnAction(e -> exportExcelReport());

        Button btnExportPuc = UiLabels.keepFullText(new Button("Exportar Libro PUC (.csv)"));
        btnExportPuc.getStyleClass().add("btn-secondary");
        btnExportPuc.setOnAction(e -> exportPucCsvReport());

        Button btnRefresh = UiLabels.keepFullText(new Button("Actualizar"));
        btnRefresh.getStyleClass().add("btn-secondary");
        btnRefresh.setOnAction(e -> refresh());

        FlowPane controls = UiLabels.actionFlow(10, 8, segmentBar, btnExportExcel, btnExportPuc, btnRefresh);
        top.getChildren().addAll(titleBox, controls);
        getChildren().add(top);
    }

    private void exportExcelReport() {
        try {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Exportar Libro Contable en Excel (.xlsx)");
            chooser.setInitialFileName("Reporte_Contable_Cartera_" + LocalDate.now() + ".xlsx");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Libro de Excel (*.xlsx)", "*.xlsx"));

            File dest = chooser.showSaveDialog(ownerStage);
            if (dest != null) {
                Path targetPath = dest.toPath();
                if (!targetPath.getFileName().toString().toLowerCase().endsWith(".xlsx")) {
                    targetPath = targetPath.resolveSibling(targetPath.getFileName() + ".xlsx");
                }
                String activeRoute = UserSessionContext.getSelectedRouteId();
                Path savedPath = excelReportExporter.exportAccountingWorkbook(targetPath, activeRoute);
                Alert ok = new Alert(Alert.AlertType.INFORMATION);
                if (ownerStage != null) ok.initOwner(ownerStage);
                ok.setTitle("Exportación Contable Completada");
                ok.setHeaderText("Libro Excel (.xlsx) generado con éxito");
                ok.setContentText(
                        "Archivo guardado en:\n" + savedPath.toAbsolutePath() + "\n\n" +
                        "Hojas incluidas:\n" +
                        "1. Resumen Ejecutivo (KPIs)\n" +
                        "2. Cartera Activa y Contratos\n" +
                        "3. Cartera en Mora\n" +
                        "4. Historial de Cobros\n" +
                        "5. Libro Diario de Caja"
                );
                ok.showAndWait();

                final File fileToOpen = savedPath.toFile();
                Thread opener = new Thread(() -> {
                    try {
                        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                            Desktop.getDesktop().open(fileToOpen);
                        }
                    } catch (Exception openEx) {
                        javafx.application.Platform.runLater(() -> {
                            Alert warn = new Alert(Alert.AlertType.WARNING,
                                    "El archivo Excel se guardó correctamente, pero no se pudo abrir automáticamente: " + openEx.getMessage());
                            if (ownerStage != null) warn.initOwner(ownerStage);
                            warn.showAndWait();
                        });
                    }
                }, "kredia-open-excel");
                opener.setDaemon(true);
                opener.start();
            }
        } catch (Exception ex) {
            Alert err = new Alert(Alert.AlertType.ERROR, "Error al exportar a Excel: " + ex.getMessage());
            if (ownerStage != null) err.initOwner(ownerStage);
            err.showAndWait();
        }
    }

    private void exportPucCsvReport() {
        try {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Exportar Libro Diario y Balance de Prueba PUC (.csv)");
            chooser.setInitialFileName("Libro_Diario_PUC_" + LocalDate.now() + ".csv");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV Contable (*.csv)", "*.csv"));
            File dest = chooser.showSaveDialog(ownerStage);
            if (dest != null) {
                Path targetPath = dest.toPath();
                if (!targetPath.getFileName().toString().toLowerCase().endsWith(".csv")) {
                    targetPath = targetPath.resolveSibling(targetPath.getFileName() + ".csv");
                }
                Path saved = excelReportExporter.exportPucJournalCsv(targetPath, doubleEntryService, "ALL");
                Alert ok = new Alert(Alert.AlertType.INFORMATION);
                if (ownerStage != null) ok.initOwner(ownerStage);
                ok.setTitle("Exportación PUC Completada");
                ok.setHeaderText("Libro Diario y Balance de Prueba PUC generado");
                ok.setContentText("Archivo guardado en:\n" + saved.toAbsolutePath());
                ok.showAndWait();
            }
        } catch (Exception ex) {
            Alert err = new Alert(Alert.AlertType.ERROR, "Error exportando Libro PUC: " + ex.getMessage());
            if (ownerStage != null) err.initOwner(ownerStage);
            err.showAndWait();
        }
    }

    public void showSection(String section) {
        btnTabReports.getStyleClass().remove("segment-btn-active");
        btnTabBiRisk.getStyleClass().remove("segment-btn-active");
        btnTabAudit.getStyleClass().remove("segment-btn-active");

        if ("audit".equalsIgnoreCase(section)) {
            btnTabAudit.getStyleClass().add("segment-btn-active");
            if (auditView != null) {
                auditView.refresh();
                contentArea.getChildren().setAll(auditView);
            }
        } else if ("bi".equalsIgnoreCase(section)) {
            btnTabBiRisk.getStyleClass().add("segment-btn-active");
            refreshBiRiskPanel();
            contentArea.getChildren().setAll(biRiskContainer);
        } else {
            btnTabReports.getStyleClass().add("segment-btn-active");
            contentArea.getChildren().setAll(reportsContainer);
        }
    }

    private void buildContentArea() {
        contentArea = new StackPane();
        VBox.setVgrow(contentArea, Priority.ALWAYS);

        reportsContainer = new VBox(18);
        VBox.setVgrow(reportsContainer, Priority.ALWAYS);
        reportsContainer.getChildren().addAll(buildMetrics(), buildTableCard());

        biRiskContainer = buildBiRiskPanel();

        if (auditLogRepository != null) {
            auditView = new AuditView(auditLogRepository, appUserRepository, true);
            if (forensicEvidenceService != null) {
                auditView.setForensicEvidenceService(forensicEvidenceService, ownerStage);
            }
        } else if (btnTabAudit != null) {
            btnTabAudit.setVisible(false);
            btnTabAudit.setManaged(false);
        }

        contentArea.getChildren().setAll(reportsContainer);
        getChildren().add(contentArea);
    }

    @SuppressWarnings("unchecked")
    private ScrollPane buildBiRiskPanel() {
        VBox box = new VBox(16);
        box.setPadding(new Insets(4, 2, 16, 2));

        // 1. PAR 1 / 7 / 30 / 90 cards
        HBox parRow = new HBox(12);
        for (Label lbl : List.of(lblPar1, lblPar7, lblPar30, lblPar90)) {
            lbl.setStyle("-fx-font-size: 16px; -fx-font-weight: bold; -fx-text-fill: #0f172a;");
        }
        parRow.getChildren().addAll(
                createMetricCard("PAR 1+ días (Cartera en Riesgo)", lblPar1),
                createMetricCard("PAR 7+ días", lblPar7),
                createMetricCard("PAR 30+ días", lblPar30),
                createMetricCard("PAR 90+ días", lblPar90)
        );

        // 2. Proyección de flujo de caja + Integridad del Libro Mayor + Telemetría
        VBox healthCard = new VBox(10);
        healthCard.getStyleClass().add("metric-card");
        Label lblHealthTitle = new Label("Proyección de Flujo de Caja, Integridad Contable y Salud Operativa");
        lblHealthTitle.setStyle("-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: #0f172a;");
        lblCashflowSummary.setStyle("-fx-font-size: 12.5px; -fx-font-weight: bold; -fx-text-fill: #15803d;");
        lblLedgerIntegrity.setStyle("-fx-font-size: 12px; -fx-text-fill: #1e293b;");
        lblLedgerIntegrity.setWrapText(true);
        lblTelemetrySummary.setStyle("-fx-font-size: 11.5px; -fx-text-fill: #64748b;");
        lblTelemetrySummary.setWrapText(true);

        Button btnVerifyLedger = UiLabels.keepFullText(new Button("Verificar Integridad Hash-Chain y Partida Doble"));
        btnVerifyLedger.getStyleClass().add("btn-secondary");
        btnVerifyLedger.setOnAction(e -> verifyLedgerIntegrityNow());

        healthCard.getChildren().addAll(lblHealthTitle, lblCashflowSummary, lblLedgerIntegrity, lblTelemetrySummary, btnVerifyLedger);

        // 2b. Tarjeta de Postura de Ciberseguridad (KRI — AF8 UT1-UT5)
        VBox kriCard = new VBox(8);
        kriCard.getStyleClass().add("metric-card");
        HBox kriHeader = new HBox(10);
        kriHeader.setAlignment(Pos.CENTER_LEFT);
        Label lblKriTitle = new Label("Postura de Ciberseguridad y Continuidad (KRI)");
        lblKriTitle.setStyle("-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: #0f172a;");
        lblKriBadge.setStyle("-fx-background-color: #e2e8f0; -fx-text-fill: #334155; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 3 10; -fx-background-radius: 12;");
        Region kriSpacer = new Region();
        HBox.setHgrow(kriSpacer, Priority.ALWAYS);
        Button btnExportForensicQuick = UiLabels.keepFullText(new Button("Exportar Evidencia Forense"));
        btnExportForensicQuick.getStyleClass().add("btn-secondary");
        btnExportForensicQuick.setOnAction(e -> {
            if (auditView != null) {
                auditView.openForensicExportDialog();
            }
        });
        kriHeader.getChildren().addAll(lblKriTitle, lblKriBadge, kriSpacer, btnExportForensicQuick);

        lblKriMetrics.setStyle("-fx-font-size: 12px; -fx-text-fill: #1e293b;");
        lblKriMetrics.setWrapText(true);
        lblKriRecommendations.setStyle("-fx-font-size: 11.5px; -fx-text-fill: #475569;");
        lblKriRecommendations.setWrapText(true);
        kriCard.getChildren().addAll(kriHeader, lblKriMetrics, lblKriRecommendations);

        // 3. Tabla de Cosechas Mensuales (Vintage)
        VBox vintageCard = new VBox(8);
        vintageCard.getStyleClass().add("table-card");
        Label lblVintageTitle = new Label("Análisis de Cosechas Mensuales (Vintage)");
        lblVintageTitle.setStyle("-fx-text-fill: #475569; -fx-font-size: 13px; -fx-font-weight: bold; -fx-padding: 12 14 4 14;");

        TableView<PortfolioAnalyticsService.VintageCohort> vintageTable = new TableView<>(vintageRows);
        vintageTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        vintageTable.setPrefHeight(200);
        vintageTable.setPlaceholder(UiLabels.emptyState("Sin cosechas registradas", "Las cosechas aparecerán al otorgar créditos."));

        TableColumn<PortfolioAnalyticsService.VintageCohort, String> vcMonth = new TableColumn<>("COSECHA");
        vcMonth.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().cohortMonth()));
        TableColumn<PortfolioAnalyticsService.VintageCohort, String> vcCount = new TableColumn<>("CRÉDITOS");
        vcCount.setCellValueFactory(d -> new SimpleStringProperty(String.valueOf(d.getValue().loansCount())));
        TableColumn<PortfolioAnalyticsService.VintageCohort, String> vcPrin = new TableColumn<>("CAPITAL");
        vcPrin.setCellValueFactory(d -> new SimpleStringProperty(CURRENCY.format(d.getValue().principalPlaced())));
        TableColumn<PortfolioAnalyticsService.VintageCohort, String> vcCol = new TableColumn<>("RECAUDADO");
        vcCol.setCellValueFactory(d -> new SimpleStringProperty(CURRENCY.format(d.getValue().totalCollected())));
        TableColumn<PortfolioAnalyticsService.VintageCohort, String> vcOver = new TableColumn<>("MORA ACTUAL");
        vcOver.setCellValueFactory(d -> new SimpleStringProperty(CURRENCY.format(d.getValue().overdueBalance())));
        TableColumn<PortfolioAnalyticsService.VintageCohort, String> vcRate = new TableColumn<>("% RECUPERACIÓN");
        vcRate.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().recoveryRatePercent().toPlainString() + "%"));
        vintageTable.getColumns().addAll(vcMonth, vcCount, vcPrin, vcCol, vcOver, vcRate);
        vintageCard.getChildren().addAll(lblVintageTitle, vintageTable);

        // 4. Tabla de Alertas Antifraude Operativo
        VBox fraudCard = new VBox(8);
        fraudCard.getStyleClass().add("table-card");
        Label lblFraudTitle = new Label("Detector de Anomalías y Antifraude Operativo");
        lblFraudTitle.setStyle("-fx-text-fill: #475569; -fx-font-size: 13px; -fx-font-weight: bold; -fx-padding: 12 14 4 14;");

        TableView<FraudDetectionService.FraudAlert> fraudTable = new TableView<>(fraudRows);
        fraudTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        fraudTable.setPrefHeight(190);
        fraudTable.setPlaceholder(UiLabels.emptyState("Sin anomalías detectadas", "No se encontraron alertas operativas en el periodo."));

        TableColumn<FraudDetectionService.FraudAlert, String> fcSev = new TableColumn<>("SEVERIDAD");
        fcSev.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().severity().name()));
        TableColumn<FraudDetectionService.FraudAlert, String> fcTitle = new TableColumn<>("ALERTA");
        fcTitle.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().title()));
        TableColumn<FraudDetectionService.FraudAlert, String> fcActor = new TableColumn<>("ACTOR / RUTA");
        fcActor.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().actorOrRoute()));
        TableColumn<FraudDetectionService.FraudAlert, String> fcDetail = new TableColumn<>("DETALLE");
        fcDetail.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().detail()));
        fraudTable.getColumns().addAll(fcSev, fcTitle, fcActor, fcDetail);
        fraudCard.getChildren().addAll(lblFraudTitle, fraudTable);

        box.getChildren().addAll(parRow, healthCard, kriCard, vintageCard, fraudCard);
        ScrollPane scroll = new ScrollPane(box);
        scroll.setFitToWidth(true);
        scroll.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        return scroll;
    }

    private void verifyLedgerIntegrityNow() {
        if (ledgerService == null) {
            lblLedgerIntegrity.setText("Servicio de libro mayor no inyectado.");
            return;
        }
        var report = ledgerService.verifyIntegrity("ALL");
        lblLedgerIntegrity.setText(report.summary());
        lblLedgerIntegrity.setStyle(report.verified()
                ? "-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: #15803d;"
                : "-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: #dc2626;");
    }

    private void refreshBiRiskPanel() {
        String selectedRoute = UserSessionContext.getSelectedRouteId();
        LocalDate today = LocalDate.now();
        if (analyticsService != null) {
            var par = analyticsService.computeParMetrics(today, selectedRoute);
            lblPar1.setText(par.par1Percent() + "% (" + CURRENCY.format(par.par1Amount()) + ")");
            lblPar7.setText(par.par7Percent() + "% (" + CURRENCY.format(par.par7Amount()) + ")");
            lblPar30.setText(par.par30Percent() + "% (" + CURRENCY.format(par.par30Amount()) + ")");
            lblPar90.setText(par.par90Percent() + "% (" + CURRENCY.format(par.par90Amount()) + ")");

            var cf = analyticsService.computeCashflowProjection(today, selectedRoute);
            lblCashflowSummary.setText("Flujo esperado — 7 días: " + CURRENCY.format(cf.expectedNext7Days())
                    + "  |  15 días: " + CURRENCY.format(cf.expectedNext15Days())
                    + "  |  30 días: " + CURRENCY.format(cf.expectedNext30Days()));

            vintageRows.setAll(analyticsService.computeMonthlyVintages(today, selectedRoute));
        }
        if (fraudDetectionService != null) {
            fraudRows.setAll(fraudDetectionService.detectAnomalies(today));
        }
        verifyLedgerIntegrityNow();
        if (telemetryService != null) {
            var health = telemetryService.getHealthSnapshot();
            lblTelemetrySummary.setText("Telemetría operativa (v" + health.appVersion() + ") — Eventos: "
                    + health.totalEvents() + " | Errores: " + health.errorCount()
                    + " | Seguridad: " + health.securityEventsCount()
                    + " | Latencia promedio sync: " + health.avgSyncDurationMs() + " ms");
        }
        if (securityKriService != null) {
            var kri = securityKriService.evaluate(today);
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
        }
    }

    private HBox buildMetrics() {
        HBox metrics = new HBox(16);

        lblTotalPrincipal.getStyleClass().add("metric-value");
        lblTotalInterest.getStyleClass().add("metric-value");
        lblTotalCollected.getStyleClass().add("metric-value-green");
        lblTotalOverdue.getStyleClass().add("metric-value-red");

        metrics.getChildren().addAll(
                createMetricCard("Capital Total Colocado", lblTotalPrincipal),
                createMetricCard("Intereses Proyectados", lblTotalInterest),
                createMetricCard("Total Cobrado Histórico", lblTotalCollected),
                createMetricCard("Cuotas Vencidas / Riesgo", lblTotalOverdue)
        );
        return metrics;
    }

    private VBox createMetricCard(String title, Label val) {
        VBox card = new VBox(6);
        card.getStyleClass().add("metric-card");
        HBox.setHgrow(card, Priority.ALWAYS);
        Label lbl = new Label(title);
        lbl.getStyleClass().add("muted");
        card.getChildren().addAll(lbl, val);
        return card;
    }

    @SuppressWarnings("unchecked")
    private VBox buildTableCard() {
        VBox tableCard = new VBox();
        tableCard.getStyleClass().add("table-card");
        VBox.setVgrow(tableCard, Priority.ALWAYS);

        Label title = new Label("Consolidado por Crédito");
        title.setStyle("-fx-text-fill: #64748b; -fx-font-size: 13px; -fx-font-weight: bold; -fx-padding: 14 16 8 16;");

        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        VBox.setVgrow(table, Priority.ALWAYS);

        TableColumn<LoanReportItem, String> colCust = new TableColumn<>("CLIENTE");
        colCust.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().customerName()));
        colCust.setPrefWidth(180);

        TableColumn<LoanReportItem, BigDecimal> colPrin = createMoneyCol("CAPITAL", LoanReportItem::principal);
        TableColumn<LoanReportItem, BigDecimal> colTot = createMoneyCol("TOTAL PACTADO", LoanReportItem::totalAgreed);
        TableColumn<LoanReportItem, BigDecimal> colPaid = createMoneyCol("TOTAL ABONADO", LoanReportItem::paidAmount);
        TableColumn<LoanReportItem, BigDecimal> colBal = createMoneyCol("SALDO RESTANTE", LoanReportItem::balance);

        TableColumn<LoanReportItem, String> colSt = new TableColumn<>("ESTADO");
        colSt.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().status() != null ? d.getValue().status() : ""));
        colSt.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(String statusVal, boolean empty) {
                super.updateItem(statusVal, empty);
                if (empty || statusVal == null) {
                    setText(null);
                    setGraphic(null);
                } else {
                    String st = statusVal.toUpperCase();
                    Label badge = new Label(st);
                    if (st.contains("FINALIZADO") || st.contains("COMPLETADO") || st.contains("PAGADO") || st.contains("CANCELADO")) {
                        badge.setStyle("-fx-background-color: #eff6ff; -fx-text-fill: #2563eb; -fx-padding: 3 8; -fx-background-radius: 10; -fx-font-weight: bold; -fx-font-size: 11px;");
                    } else if (st.contains("RENOVADO")) {
                        badge.setStyle("-fx-background-color: #eef2ff; -fx-text-fill: #4338ca; -fx-padding: 3 8; -fx-background-radius: 10; -fx-font-weight: bold; -fx-font-size: 11px;");
                    } else if (st.contains("ACTIVO")) {
                        badge.setStyle("-fx-background-color: #ecfdf5; -fx-text-fill: #059669; -fx-padding: 3 8; -fx-background-radius: 10; -fx-font-weight: bold; -fx-font-size: 11px;");
                    } else if (st.contains("ANULADO")) {
                        badge.setStyle("-fx-background-color: #fef2f2; -fx-text-fill: #991b1b; -fx-padding: 3 8; -fx-background-radius: 10; -fx-font-weight: bold; -fx-font-size: 11px;");
                    } else if (st.contains("MORA")) {
                        badge.setStyle("-fx-background-color: #fef2f2; -fx-text-fill: #dc2626; -fx-padding: 3 8; -fx-background-radius: 10; -fx-font-weight: bold; -fx-font-size: 11px;");
                    } else {
                        badge.setStyle("-fx-background-color: #f1f5f9; -fx-text-fill: #64748b; -fx-padding: 3 8; -fx-background-radius: 10; -fx-font-weight: bold; -fx-font-size: 11px;");
                    }
                    setGraphic(badge);
                    setText(null);
                }
            }
        });
        colSt.setPrefWidth(120);

        table.setPlaceholder(com.cartera.ui.util.UiLabels.emptyState("Sin datos de cartera", "No hay créditos registrados bajo el criterio o ruta seleccionada."));
        table.getColumns().addAll(colCust, colPrin, colTot, colPaid, colBal, colSt);
        table.setItems(reportItems);

        tableCard.getChildren().addAll(title, table);
        return tableCard;
    }

    private TableColumn<LoanReportItem, BigDecimal> createMoneyCol(String title, java.util.function.Function<LoanReportItem, BigDecimal> extractor) {
        TableColumn<LoanReportItem, BigDecimal> col = new TableColumn<>(title);
        col.setCellValueFactory(d -> new SimpleObjectProperty<>(extractor.apply(d.getValue())));
        col.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(BigDecimal val, boolean empty) {
                super.updateItem(val, empty);
                setText(empty || val == null ? null : CURRENCY.format(val));
            }
        });
        col.setPrefWidth(120);
        return col;
    }

    public void refresh() {
        String selectedRoute = UserSessionContext.getSelectedRouteId();
        boolean filterRoute = selectedRoute != null && !"ALL".equalsIgnoreCase(selectedRoute);

        List<LoanEntity> loans = loanRepository.findAll().stream()
                .filter(l -> !filterRoute || selectedRoute.equalsIgnoreCase(l.getRouteId()))
                .toList();
        var filteredLoanIds = loans.stream().map(LoanEntity::getId).collect(java.util.stream.Collectors.toSet());
        var activeLoanIds = loans.stream()
                .filter(l -> "ACTIVO".equalsIgnoreCase(l.getStatus()))
                .map(LoanEntity::getId)
                .collect(java.util.stream.Collectors.toSet());
        var instByLoan = installmentRepository.findAll().stream()
                .filter(i -> filteredLoanIds.contains(i.getLoanId()))
                .collect(java.util.stream.Collectors.groupingBy(InstallmentEntity::getLoanId));
        List<PaymentEntity> payments = paymentRepository.findAll().stream()
                .filter(p -> filteredLoanIds.contains(p.getLoanId()))
                .toList();
        var customerMap = customerRepository.findAll().stream()
                .collect(java.util.stream.Collectors.toMap(CustomerEntity::getId, CustomerEntity::getFullName, (a, b) -> a));

        BigDecimal totalPrincipal = loans.stream()
                .filter(l -> !"ANULADO".equalsIgnoreCase(l.getStatus()) && !"CANCELLED".equalsIgnoreCase(l.getStatus()))
                .map(LoanEntity::getPrincipal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalInterest = loans.stream()
                .filter(l -> !"ANULADO".equalsIgnoreCase(l.getStatus()) && !"CANCELLED".equalsIgnoreCase(l.getStatus()))
                .map(LoanEntity::getInterestAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalCollected = payments.stream()
                .filter(p -> "APLICADO".equalsIgnoreCase(p.getStatus()) || "REGISTRADO".equalsIgnoreCase(p.getStatus()))
                .map(PaymentEntity::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        String todayStr = LocalDate.now().toString();
        BigDecimal totalOverdue = instByLoan.entrySet().stream()
                .filter(e -> activeLoanIds.contains(e.getKey()))
                .flatMap(e -> e.getValue().stream())
                .filter(i -> !"ANULADA".equalsIgnoreCase(i.getStatus()))
                .filter(i -> i.getPendingAmount() != null && i.getPendingAmount().compareTo(BigDecimal.ZERO) > 0)
                .filter(i -> i.getDueDate() != null && i.getDueDate().compareTo(todayStr) < 0)
                .map(InstallmentEntity::getPendingAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        lblTotalPrincipal.setText(CURRENCY.format(totalPrincipal));
        lblTotalInterest.setText(CURRENCY.format(totalInterest));
        lblTotalCollected.setText(CURRENCY.format(totalCollected));
        lblTotalOverdue.setText(CURRENCY.format(totalOverdue));

        var items = loans.stream().map(l -> {
            String cName = customerMap.getOrDefault(l.getCustomerId(), "Cliente #" + l.getCustomerId());
            boolean isCancelled = "ANULADO".equalsIgnoreCase(l.getStatus()) || "CANCELLED".equalsIgnoreCase(l.getStatus());
            BigDecimal paid = isCancelled
                    ? BigDecimal.ZERO
                    : instByLoan.getOrDefault(l.getId(), List.of()).stream()
                            .filter(i -> !"ANULADA".equalsIgnoreCase(i.getStatus()))
                            .map(i -> i.getPaidAmount() != null ? i.getPaidAmount() : BigDecimal.ZERO)
                            .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal balance = isCancelled
                    ? BigDecimal.ZERO
                    : l.getTotalAgreed().subtract(paid).max(BigDecimal.ZERO);

            return new LoanReportItem(
                    l.getId(),
                    cName,
                    l.getPrincipal() != null ? l.getPrincipal() : BigDecimal.ZERO,
                    l.getTotalAgreed() != null ? l.getTotalAgreed() : BigDecimal.ZERO,
                    paid,
                    balance,
                    l.getStatus()
            );
        }).toList();

        reportItems.setAll(items);
        if (biRiskContainer != null && contentArea != null && contentArea.getChildren().contains(biRiskContainer)) {
            refreshBiRiskPanel();
        }
        if (auditView != null) {
            auditView.refresh();
        }
    }
}
