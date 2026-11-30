package com.cartera.ui.views;

import com.cartera.ui.util.UiLabels;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Vista unificada de Tesorería y Cierres.
 * Integra el Flujo y Arqueo de Caja con las Liquidaciones de Ruta y Cierre de Cobradores.
 */
public class TreasuryManagementView extends BorderPane {

    private final CashManagementView cashManagementView;
    private final SettlementManagementView settlementManagementView;

    private final Button btnCash;
    private final Button btnSettlements;
    private final Label subTitle;
    private String activeSection = "cash";

    public TreasuryManagementView(CashManagementView cashManagementView,
                                  SettlementManagementView settlementManagementView) {
        this.cashManagementView = cashManagementView;
        this.settlementManagementView = settlementManagementView;

        setPadding(new Insets(0));
        setStyle("-fx-background-color: #f8fafc;");

        // Barra superior con selector segmentado
        var topBar = new VBox(8);
        topBar.setPadding(new Insets(14, 24, 12, 24));
        topBar.setStyle("-fx-background-color: #ffffff; -fx-border-color: #e2e8f0; -fx-border-width: 0 0 1 0;");

        var titleRow = new FlowPane(14, 8);
        titleRow.setAlignment(Pos.CENTER_LEFT);

        var mainTitle = new Label("Administrativo de Ruta");
        mainTitle.setStyle("-fx-text-fill: #0f172a; -fx-font-size: 18px; -fx-font-weight: bold;");

        // Segmented Control
        var segmentBar = new HBox(4);
        segmentBar.getStyleClass().add("segment-bar");
        segmentBar.setAlignment(Pos.CENTER);

        btnCash = UiLabels.keepFullText(new Button("Base y Arqueo de Caja"));
        btnCash.getStyleClass().addAll("segment-btn", "segment-btn-active");
        btnCash.setOnAction(e -> showSection("cash"));

        btnSettlements = UiLabels.keepFullText(new Button("Liquidación de Rutas"));
        btnSettlements.getStyleClass().add("segment-btn");
        btnSettlements.setOnAction(e -> showSection("settlements"));

        segmentBar.getChildren().addAll(btnCash, btnSettlements);
        titleRow.getChildren().addAll(UiLabels.keepFullText(mainTitle), segmentBar);

        subTitle = new Label("Patrimonio total de la ruta (préstamos + intereses), base disponible y liquidaciones");
        subTitle.getStyleClass().add("muted");
        subTitle.setWrapText(true);

        topBar.getChildren().addAll(titleRow, subTitle);
        setTop(topBar);

        // Montar vista inicial sin disparar escrituras/consultas antes de login
        setCenter(cashManagementView);
    }

    public void showSection(String section) {
        if ("settlements".equalsIgnoreCase(section)) {
            activeSection = "settlements";
            btnCash.getStyleClass().remove("segment-btn-active");
            if (!btnSettlements.getStyleClass().contains("segment-btn-active")) {
                btnSettlements.getStyleClass().add("segment-btn-active");
            }
            subTitle.setText("Liquidaciones de cobradores, entregas de dinero y balances por ruta");
            setCenter(settlementManagementView);
            try {
                settlementManagementView.refresh();
            } catch (Exception ex) {
                subTitle.setText("Error cargando liquidación: " + (ex.getMessage() != null ? ex.getMessage() : "verifica rutas/cobradores"));
            }
        } else {
            activeSection = "cash";
            btnSettlements.getStyleClass().remove("segment-btn-active");
            if (!btnCash.getStyleClass().contains("segment-btn-active")) {
                btnCash.getStyleClass().add("segment-btn-active");
            }
            subTitle.setText("Control de efectivo, papelería disponible, ingresos por cobros y saldo operativo");
            setCenter(cashManagementView);
            try {
                cashManagementView.refresh();
            } catch (Exception ex) {
                subTitle.setText("Error cargando caja: " + (ex.getMessage() != null ? ex.getMessage() : "intenta nuevamente"));
            }
        }
    }

    public void refresh() {
        showSection(activeSection);
    }
}
