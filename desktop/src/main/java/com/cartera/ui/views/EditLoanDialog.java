package com.cartera.ui.views;

import com.cartera.domain.money.Money;
import com.cartera.infrastructure.persistence.entity.InstallmentEntity;
import com.cartera.infrastructure.persistence.entity.LoanEntity;
import com.cartera.infrastructure.persistence.repository.InstallmentRepository;
import com.cartera.loans.application.CreateLoanUseCase;
import com.cartera.loans.application.CreateLoanUseCase.InstallmentPlanItem;
import com.cartera.loans.application.EditUnpaidLoanUseCase;
import com.cartera.loans.application.EditUnpaidLoanUseCase.EditUnpaidLoanCommand;
import com.cartera.loans.application.RescheduleLoanDueDatesUseCase;
import com.cartera.loans.application.RescheduleLoanDueDatesUseCase.RescheduleCommand;
import com.cartera.ui.util.CurrencyInputUtil;
import com.cartera.ui.util.UiLabels;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Modality;
import javafx.stage.Stage;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Spec 025: Diálogo nativo JavaFX 21 para (a) Editar un crédito activo SIN abonos o
 * (b) Reprogramar el día/fecha de pago de cuotas pendientes (exclusivo Administrador / Supervisor).
 */
public class EditLoanDialog extends Stage {

    public enum Mode {
        EDIT_UNPAID,
        RESCHEDULE_DATES
    }

    private static final NumberFormat CURRENCY = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-CO"));
    private static final DateTimeFormatter DISPLAY_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    static {
        CURRENCY.setMaximumFractionDigits(0);
    }

    private final Mode mode;
    private final LoanEntity loan;
    private final String customerName;
    private final CreateLoanUseCase createLoanUseCase;
    private final EditUnpaidLoanUseCase editUnpaidLoanUseCase;
    private final RescheduleLoanDueDatesUseCase rescheduleLoanDueDatesUseCase;
    private final InstallmentRepository installmentRepository;
    private final Runnable onSuccess;

    private final TextField txtPrincipal = new TextField();
    private final TextField txtInterestPercent = new TextField();
    private final ComboBox<String> cmbFrequency = new ComboBox<>();
    private final TextField txtInstallmentCount = new TextField();
    private final DatePicker dpTargetDate = new DatePicker();
    private final HBox rowWeekdayChips = new HBox(6);
    private final TextField txtReason = new TextField();
    private final Label lblSummary = new Label();
    private final Label lblFeedback = new Label();
    private final TableView<InstallmentPlanItem> previewTable = new TableView<>();
    private final Button btnSave = new Button();

    private List<InstallmentEntity> currentInstallments = List.of();
    private LocalDate loanStartDate;

    public EditLoanDialog(
            Mode mode,
            LoanEntity loan,
            String customerName,
            CreateLoanUseCase createLoanUseCase,
            EditUnpaidLoanUseCase editUnpaidLoanUseCase,
            RescheduleLoanDueDatesUseCase rescheduleLoanDueDatesUseCase,
            InstallmentRepository installmentRepository,
            Stage ownerStage,
            Runnable onSuccess
    ) {
        this.mode = mode;
        this.loan = loan;
        this.customerName = customerName;
        this.createLoanUseCase = createLoanUseCase;
        this.editUnpaidLoanUseCase = editUnpaidLoanUseCase;
        this.rescheduleLoanDueDatesUseCase = rescheduleLoanDueDatesUseCase;
        this.installmentRepository = installmentRepository;
        this.onSuccess = onSuccess;

        this.currentInstallments = installmentRepository.findByLoanIdOrderByInstallmentNumberAsc(loan.getId());
        this.loanStartDate = parseLocalDate(loan.getStartDate(), LocalDate.now());

        initModality(Modality.WINDOW_MODAL);
        if (ownerStage != null) initOwner(ownerStage);
        setTitle(mode == Mode.EDIT_UNPAID ? "Editar Crédito sin Abonos" : "Reprogramar Día de Pago");
        setResizable(true);

        buildUI();
        refreshPreview();
    }

    @SuppressWarnings("unchecked")
    private void buildUI() {
        VBox root = new VBox(14);
        root.setPadding(new Insets(20, 24, 20, 24));
        root.setStyle("-fx-background-color: #ffffff;");
        root.setPrefWidth(760);

        boolean isEdit = mode == Mode.EDIT_UNPAID;
        String shortId = loan.getLoanNumber() != null && !loan.getLoanNumber().isBlank()
                ? loan.getLoanNumber()
                : "#" + loan.getId().substring(0, Math.min(8, loan.getId().length())).toUpperCase();

        Label badge = new Label(isEdit ? "EDICIÓN SEGURA" : "REPROGRAMACIÓN");
        badge.setStyle(isEdit
                ? "-fx-background-color: #f0fdfa; -fx-text-fill: #0f766e; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 5 10; -fx-background-radius: 8; -fx-border-color: #99f6e4; -fx-border-radius: 8;"
                : "-fx-background-color: #eef2ff; -fx-text-fill: #3730a3; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 5 10; -fx-background-radius: 8; -fx-border-color: #c7d2fe; -fx-border-radius: 8;");

        Label title = new Label(isEdit ? "Editar Crédito sin Abonos (" + shortId + ")" : "Reprogramar Día de Pago (" + shortId + ")");
        title.setStyle("-fx-text-fill: #0f172a; -fx-font-size: 17px; -fx-font-weight: bold;");
        Label subtitle = new Label("Titular: " + customerName + "  •  Desembolso: " + loanStartDate.format(DISPLAY_FMT));
        subtitle.setStyle("-fx-text-fill: #64748b; -fx-font-size: 12px;");
        HBox header = new HBox(12, badge, new VBox(2, title, subtitle));
        header.setAlignment(Pos.CENTER_LEFT);

        long paidCount = currentInstallments.stream()
                .filter(i -> "PAGADA".equalsIgnoreCase(i.getStatus()) || (i.getPaidAmount() != null && i.getPaidAmount().signum() > 0))
                .count();
        long pendingCount = currentInstallments.size() - paidCount;

        Label safetyNote = new Label(isEdit
                ? "Corrige modalidad (Diario/Semanal/Quincenal/Mensual/Fecha Fija), cuotas, tasa, capital o 1ª cuota en el mismo contrato sin borrar al cliente ni tocar su historial."
                : "Solo se actualizarán las fechas de las " + pendingCount + " cuota(s) pendiente(s). Las " + paidCount + " cuota(s) pagada(s), los montos y tu Base en caja quedan intactos.");
        safetyNote.setWrapText(true);
        safetyNote.setStyle("-fx-background-color: #f0fdfa; -fx-text-fill: #115e59; -fx-font-size: 11.5px; -fx-font-weight: bold; -fx-padding: 10 12; -fx-background-radius: 8; -fx-border-color: #99f6e4; -fx-border-radius: 8;");

        HBox body = new HBox(18);
        VBox leftForm = new VBox(10);
        leftForm.setPrefWidth(315);

        if (isEdit) {
            txtPrincipal.setText(loan.getPrincipal() != null ? loan.getPrincipal().setScale(0, RoundingMode.HALF_UP).toPlainString() : "200000");
            BigDecimal ratePct = loan.getInterestRate() != null
                    ? (loan.getInterestRate().compareTo(BigDecimal.ONE) <= 0
                        ? loan.getInterestRate().multiply(BigDecimal.valueOf(100))
                        : loan.getInterestRate())
                    : BigDecimal.valueOf(20);
            txtInterestPercent.setText(ratePct.stripTrailingZeros().toPlainString());
            cmbFrequency.getItems().addAll("DIARIO", "SEMANAL", "QUINCENAL", "MENSUAL", "FECHA FIJA");
            String initFreq = normalizeFreqUi(loan.getFrequency());
            cmbFrequency.setValue(initFreq);
            cmbFrequency.setMaxWidth(Double.MAX_VALUE);
            cmbFrequency.getStyleClass().add("search-field");

            txtInstallmentCount.setText(String.valueOf(loan.getInstallmentCount() != null ? loan.getInstallmentCount() : 30));
            txtInstallmentCount.setDisable(CreateLoanUseCase.isFixedDateFrequency(initFreq));

            cmbFrequency.valueProperty().addListener((obs, oldV, newV) -> {
                boolean isFixed = CreateLoanUseCase.isFixedDateFrequency(newV);
                if (isFixed) {
                    txtInstallmentCount.setText("1");
                    txtInstallmentCount.setDisable(true);
                } else {
                    txtInstallmentCount.setDisable(false);
                    String def = switch (newV != null ? newV.toUpperCase() : "DIARIO") {
                        case "SEMANAL" -> "4";
                        case "QUINCENAL" -> "2";
                        case "MENSUAL" -> "1";
                        default -> "30";
                    };
                    txtInstallmentCount.setText(def);
                }
                dpTargetDate.setValue(defaultFirstDue(loanStartDate, newV));
                rebuildWeekdayChips();
                refreshPreview();
            });
            txtPrincipal.textProperty().addListener((o, ov, nv) -> refreshPreview());
            txtInterestPercent.textProperty().addListener((o, ov, nv) -> refreshPreview());
            txtInstallmentCount.textProperty().addListener((o, ov, nv) -> refreshPreview());

            leftForm.getChildren().addAll(
                    fieldBox("Capital Prestado ($) *", txtPrincipal),
                    fieldBox("Tasa de Interés (%) *", txtInterestPercent),
                    nodeBox("Modalidad / Frecuencia *", cmbFrequency),
                    fieldBox("Número de Cuotas *", txtInstallmentCount)
            );
        }

        LocalDate initialTargetDate;
        if (isEdit) {
            initialTargetDate = !currentInstallments.isEmpty()
                    ? parseLocalDate(currentInstallments.get(0).getDueDate(), defaultFirstDue(loanStartDate, loan.getFrequency()))
                    : defaultFirstDue(loanStartDate, loan.getFrequency());
        } else {
            InstallmentEntity firstPending = currentInstallments.stream()
                    .filter(i -> i.getPendingAmount().compareTo(BigDecimal.ZERO) > 0 && !"PAGADA".equalsIgnoreCase(i.getStatus()))
                    .findFirst()
                    .orElse(null);
            initialTargetDate = firstPending != null
                    ? parseLocalDate(firstPending.getDueDate(), LocalDate.now())
                    : LocalDate.now();
        }
        dpTargetDate.setValue(initialTargetDate);
        dpTargetDate.setMaxWidth(Double.MAX_VALUE);
        dpTargetDate.getStyleClass().add("search-field");
        dpTargetDate.valueProperty().addListener((o, ov, nv) -> {
            rebuildWeekdayChips();
            refreshPreview();
        });

        rowWeekdayChips.setAlignment(Pos.CENTER_LEFT);
        rebuildWeekdayChips();

        txtReason.setPromptText(isEdit
                ? "Ej. Se registró diario por error, corresponde semanal"
                : "Ej. Cliente acordó pagar todos los sábados");

        VBox dateBlock = new VBox(6,
                labelBold(isEdit ? "Fecha acordada de 1ª cuota *" : "Nueva fecha próxima cuota pendiente *"),
                dpTargetDate,
                rowWeekdayChips
        );
        dateBlock.setStyle("-fx-background-color: #f8fafc; -fx-padding: 10; -fx-background-radius: 8; -fx-border-color: #cbd5e1; -fx-border-radius: 8;");

        leftForm.getChildren().addAll(dateBlock, fieldBox("Motivo de auditoría", txtReason));

        // Columna derecha: vista previa del cronograma
        VBox rightPane = new VBox(8);
        HBox.setHgrow(rightPane, Priority.ALWAYS);

        lblSummary.setWrapText(true);
        lblSummary.setStyle("-fx-background-color: #f8fafc; -fx-text-fill: #0f172a; -fx-font-size: 12px; -fx-font-weight: bold; -fx-padding: 10 12; -fx-background-radius: 8; -fx-border-color: #e2e8f0; -fx-border-radius: 8;");

        previewTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        previewTable.setPrefHeight(280);
        VBox.setVgrow(previewTable, Priority.ALWAYS);

        TableColumn<InstallmentPlanItem, Integer> colNum = new TableColumn<>("#");
        colNum.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue().installmentNumber()));
        colNum.setPrefWidth(45);

        TableColumn<InstallmentPlanItem, String> colDate = new TableColumn<>("NUEVO VENCIMIENTO");
        colDate.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().dueDate().format(DISPLAY_FMT)));
        colDate.setPrefWidth(130);

        TableColumn<InstallmentPlanItem, String> colAmt = new TableColumn<>("CUOTA");
        colAmt.setCellValueFactory(d -> new SimpleStringProperty(CURRENCY.format(d.getValue().amount())));
        colAmt.setPrefWidth(115);

        previewTable.getColumns().addAll(colNum, colDate, colAmt);
        rightPane.getChildren().addAll(lblSummary, previewTable);

        body.getChildren().addAll(leftForm, rightPane);

        lblFeedback.setWrapText(true);
        lblFeedback.setVisible(false);
        lblFeedback.setManaged(false);

        Button btnCancel = new Button("Cancelar");
        btnCancel.getStyleClass().add("btn-secondary");
        btnCancel.setOnAction(e -> close());

        btnSave.setText(isEdit ? "Guardar Cambios del Crédito" : "Guardar Nuevo Día de Pago");
        btnSave.getStyleClass().add("btn-primary");
        btnSave.setOnAction(e -> handleSave());

        HBox actions = new HBox(10, btnCancel, btnSave);
        actions.setAlignment(Pos.CENTER_RIGHT);

        root.getChildren().addAll(header, safetyNote, body, lblFeedback, actions);
        UiLabels.ensureReadableButtons(root);

        Scene scene = new Scene(root, 780, 560);
        var css = getClass().getResource("/ui/theme.css");
        if (css != null) scene.getStylesheets().add(css.toExternalForm());
        setScene(scene);
    }

    private void rebuildWeekdayChips() {
        rowWeekdayChips.getChildren().clear();
        String freq = mode == Mode.EDIT_UNPAID
                ? (cmbFrequency.getValue() != null ? cmbFrequency.getValue() : "DIARIO")
                : normalizeFreqUi(loan.getFrequency());
        LocalDate sel = dpTargetDate.getValue() != null ? dpTargetDate.getValue() : LocalDate.now();

        if ("SEMANAL".equalsIgnoreCase(freq)) {
            DayOfWeek[] dows = {DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY};
            String[] labels = {"Lun", "Mar", "Mié", "Jue", "Vie", "Sáb"};
            for (int i = 0; i < dows.length; i++) {
                DayOfWeek dow = dows[i];
                boolean active = sel.getDayOfWeek() == dow;
                Button b = new Button(labels[i]);
                b.setStyle(active
                        ? "-fx-background-color: #0f766e; -fx-text-fill: white; -fx-font-weight: 900; -fx-font-size: 11px; -fx-padding: 4 8; -fx-background-radius: 6; -fx-cursor: hand;"
                        : "-fx-background-color: #ffffff; -fx-text-fill: #334155; -fx-font-weight: bold; -fx-font-size: 11px; -fx-padding: 4 8; -fx-background-radius: 6; -fx-border-color: #cbd5e1; -fx-border-radius: 6; -fx-cursor: hand;");
                b.setOnAction(e -> dpTargetDate.setValue(
                        mode == Mode.EDIT_UNPAID
                                ? CreateLoanUseCase.nextAgreedWeekday(loanStartDate, dow)
                                : CreateLoanUseCase.upcomingWeekday(LocalDate.now(), dow)
                ));
                rowWeekdayChips.getChildren().add(b);
            }
        } else {
            LocalDate today = LocalDate.now();
            Button btnToday = new Button("Hoy");
            btnToday.setStyle("-fx-background-color: #ffffff; -fx-text-fill: #334155; -fx-font-weight: bold; -fx-font-size: 11px; -fx-padding: 4 10; -fx-background-radius: 6; -fx-border-color: #cbd5e1; -fx-border-radius: 6; -fx-cursor: hand;");
            btnToday.setOnAction(e -> dpTargetDate.setValue(today));
            Button btnTmr = new Button("Mañana");
            btnTmr.setStyle("-fx-background-color: #ffffff; -fx-text-fill: #334155; -fx-font-weight: bold; -fx-font-size: 11px; -fx-padding: 4 10; -fx-background-radius: 6; -fx-border-color: #cbd5e1; -fx-border-radius: 6; -fx-cursor: hand;");
            btnTmr.setOnAction(e -> dpTargetDate.setValue(today.plusDays(1)));
            rowWeekdayChips.getChildren().addAll(btnToday, btnTmr);
        }
    }

    private void refreshPreview() {
        try {
            LocalDate targetDate = dpTargetDate.getValue() != null ? dpTargetDate.getValue() : LocalDate.now();
            if (mode == Mode.EDIT_UNPAID) {
                BigDecimal principal = CurrencyInputUtil.parseAmount(txtPrincipal.getText());
                BigDecimal ratePct = CurrencyInputUtil.parseAmount(txtInterestPercent.getText());
                String freq = cmbFrequency.getValue() != null ? cmbFrequency.getValue() : "DIARIO";
                boolean isFixed = CreateLoanUseCase.isFixedDateFrequency(freq);
                int count = isFixed ? 1 : Integer.parseInt(txtInstallmentCount.getText().trim());
                if (principal.compareTo(BigDecimal.ZERO) <= 0 || count <= 0) {
                    btnSave.setDisable(true);
                    return;
                }
                BigDecimal rateDec = ratePct.divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP);
                BigDecimal totalAgreed = new Money(principal.add(principal.multiply(rateDec))).amount();
                List<InstallmentPlanItem> plan = createLoanUseCase.simulatePlan(totalAgreed, count, freq, loanStartDate, targetDate);
                previewTable.setItems(FXCollections.observableArrayList(plan));

                boolean principalChanged = loan.getPrincipal() == null || loan.getPrincipal().compareTo(principal) != 0;
                String baseEffect = principalChanged
                        ? "El desembolso en Base se ajustará al nuevo capital."
                        : "Sin efecto en Base en caja ($0).";
                lblSummary.setText(String.format(
                        "Nuevo total: %s  •  %d cuota(s) de %s (%s)\n1ª cuota: %s  •  Última: %s\n%s",
                        CURRENCY.format(totalAgreed),
                        plan.size(),
                        plan.isEmpty() ? "$ 0" : CURRENCY.format(plan.get(0).amount()),
                        freq,
                        plan.isEmpty() ? "-" : plan.get(0).dueDate().format(DISPLAY_FMT),
                        plan.isEmpty() ? "-" : plan.get(plan.size() - 1).dueDate().format(DISPLAY_FMT),
                        baseEffect
                ));
                btnSave.setDisable(false);
            } else {
                List<InstallmentEntity> pending = currentInstallments.stream()
                        .filter(i -> i.getPendingAmount().compareTo(BigDecimal.ZERO) > 0
                                && !"PAGADA".equalsIgnoreCase(i.getStatus())
                                && !"ANULADA".equalsIgnoreCase(i.getStatus()))
                        .toList();
                boolean excludeSundays = createLoanUseCase.isExcludeSundaysEnabled();
                String freq = normalizeFreqUi(loan.getFrequency());
                boolean isFixed = CreateLoanUseCase.isFixedDateFrequency(freq);
                boolean isMonthly = "MENSUAL".equalsIgnoreCase(freq);
                LocalDate anchor = (!isFixed && excludeSundays && targetDate.getDayOfWeek() == DayOfWeek.SUNDAY)
                        ? targetDate.plusDays(1)
                        : targetDate;

                List<InstallmentPlanItem> preview = new ArrayList<>();
                LocalDate cursor = anchor;
                int idx = 0;
                for (InstallmentEntity inst : pending) {
                    if (idx > 0) {
                        if (isFixed) cursor = anchor;
                        else if (isMonthly) {
                            LocalDate m = anchor.plusMonths(idx);
                            cursor = (excludeSundays && m.getDayOfWeek() == DayOfWeek.SUNDAY) ? m.plusDays(1) : m;
                        } else {
                            cursor = CreateLoanUseCase.stepDate(cursor, freq, 1, excludeSundays);
                        }
                    }
                    preview.add(new InstallmentPlanItem(inst.getInstallmentNumber(), cursor, inst.getAmount()));
                    idx++;
                }
                previewTable.setItems(FXCollections.observableArrayList(preview));
                lblSummary.setText(String.format(
                        "Cuotas pendientes a reprogramar: %d  •  Frecuencia: %s\nNueva próxima cuota: %s  •  Última cuota: %s",
                        preview.size(),
                        freq,
                        preview.isEmpty() ? "-" : preview.get(0).dueDate().format(DISPLAY_FMT),
                        preview.isEmpty() ? "-" : preview.get(preview.size() - 1).dueDate().format(DISPLAY_FMT)
                ));
                btnSave.setDisable(preview.isEmpty());
            }
            lblFeedback.setVisible(false);
            lblFeedback.setManaged(false);
        } catch (Exception ex) {
            btnSave.setDisable(true);
        }
    }

    private void handleSave() {
        try {
            LocalDate targetDate = dpTargetDate.getValue();
            if (targetDate == null) {
                showError("Seleccione una fecha válida.");
                return;
            }
            if (mode == Mode.EDIT_UNPAID) {
                BigDecimal principal = CurrencyInputUtil.parseAmount(txtPrincipal.getText());
                BigDecimal ratePct = CurrencyInputUtil.parseAmount(txtInterestPercent.getText());
                String freq = cmbFrequency.getValue() != null ? cmbFrequency.getValue() : "DIARIO";
                int count = CreateLoanUseCase.isFixedDateFrequency(freq)
                        ? 1
                        : Integer.parseInt(txtInstallmentCount.getText().trim());
                editUnpaidLoanUseCase.execute(new EditUnpaidLoanCommand(
                        loan.getId(),
                        principal,
                        ratePct,
                        count,
                        freq,
                        targetDate,
                        txtReason.getText()
                ));
            } else {
                rescheduleLoanDueDatesUseCase.execute(new RescheduleCommand(
                        loan.getId(),
                        targetDate,
                        txtReason.getText()
                ));
            }
            if (onSuccess != null) onSuccess.run();
            close();
        } catch (Exception ex) {
            showError(ex.getMessage() != null ? ex.getMessage() : "No se pudieron guardar los cambios.");
        }
    }

    private void showError(String msg) {
        lblFeedback.setText(msg);
        lblFeedback.setStyle("-fx-text-fill: #b91c1c; -fx-background-color: #fef2f2; -fx-padding: 8 10; -fx-background-radius: 6; -fx-border-color: #fecaca; -fx-border-radius: 6;");
        lblFeedback.setVisible(true);
        lblFeedback.setManaged(true);
    }

    private LocalDate defaultFirstDue(LocalDate start, String freq) {
        boolean exSun = createLoanUseCase.isExcludeSundaysEnabled();
        String f = freq != null ? freq.trim().toUpperCase() : "DIARIO";
        if ("FECHA FIJA".equals(f) || "FECHA_FIJA".equals(f) || "FIXED_DATE".equals(f)) {
            return start.plusDays(7);
        }
        return CreateLoanUseCase.stepDate(start, f, 1, exSun);
    }

    private static String normalizeFreqUi(String raw) {
        if (raw == null) return "DIARIO";
        return switch (raw.trim().toUpperCase()) {
            case "SEMANAL", "WEEKLY" -> "SEMANAL";
            case "QUINCENAL", "BIWEEKLY" -> "QUINCENAL";
            case "MENSUAL", "MONTHLY" -> "MENSUAL";
            case "FECHA_FIJA", "FECHA FIJA", "FIXED_DATE" -> "FECHA FIJA";
            default -> "DIARIO";
        };
    }

    private static LocalDate parseLocalDate(String raw, LocalDate fallback) {
        if (raw == null || raw.length() < 10) return fallback;
        try {
            return LocalDate.parse(raw.substring(0, 10));
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static Label labelBold(String text) {
        Label l = new Label(text);
        l.setStyle("-fx-text-fill: #334155; -fx-font-size: 11px; -fx-font-weight: bold;");
        return l;
    }

    private static VBox fieldBox(String label, TextField field) {
        field.getStyleClass().add("search-field");
        field.setMaxWidth(Double.MAX_VALUE);
        return new VBox(3, labelBold(label), field);
    }

    private static VBox nodeBox(String label, javafx.scene.Node node) {
        return new VBox(3, labelBold(label), node);
    }
}
