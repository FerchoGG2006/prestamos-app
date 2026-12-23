package com.cartera.ui;

import com.cartera.ui.util.UiLabels;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TitledPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiButtonReadabilityTest {

    private static boolean fxAvailable = false;

    @BeforeAll
    static void initFx() {
        try {
            CountDownLatch latch = new CountDownLatch(1);
            try {
                Platform.startup(latch::countDown);
            } catch (IllegalStateException alreadyStarted) {
                latch.countDown();
            }
            fxAvailable = latch.await(5, TimeUnit.SECONDS);
        } catch (Throwable ignored) {
            fxAvailable = false;
        }
    }

    @Test
    void ensureReadableButtonsProtectsNestedButtonsWithoutBreakingExplicitWidthsOrWrappingChecks() throws Exception {
        Assumptions.assumeTrue(fxAvailable, "JavaFX toolkit unavailable in headless environment");

        AtomicReference<Throwable> error = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        Platform.runLater(() -> {
            try {
                Button btnHeader = new Button("+ Registrar Gasto");
                Button btnFixedTile = new Button("1\n29/11");
                btnFixedTile.setMinWidth(62);
                ToggleButton pill = new ToggleButton("En Mora");
                Hyperlink link = new Hyperlink("Restaurar automático");
                MenuButton menu = new MenuButton("Opciones");
                CheckBox checkBox = new CheckBox("Enviar recibo digital por WhatsApp automáticamente");
                RadioButton radio = new RadioButton("Mantener base completa en ruta para mañana");

                Tab tab = new Tab("Historial", new HBox(8, link, menu));
                TabPane tabPane = new TabPane(tab);
                TitledPane titled = new TitledPane("Avanzado", new HBox(8, pill, checkBox, radio));
                SplitPane split = new SplitPane(new VBox(8, btnHeader, btnFixedTile), titled);
                ScrollPane scroll = new ScrollPane(new VBox(10, split, tabPane));

                UiLabels.ensureReadableButtons(scroll);

                assertEquals(Region.USE_PREF_SIZE, btnHeader.getMinWidth(), "Default button must never shrink to '...'");
                assertEquals(62.0, btnFixedTile.getMinWidth(), "Explicit positive minWidth must be preserved");
                assertEquals(Region.USE_PREF_SIZE, pill.getMinWidth(), "ToggleButton pill must keep full text");
                assertEquals(Region.USE_PREF_SIZE, link.getMinWidth(), "Hyperlink must keep full text");
                assertEquals(Region.USE_PREF_SIZE, menu.getMinWidth(), "MenuButton must keep full text");
                assertEquals(Region.USE_COMPUTED_SIZE, checkBox.getMinWidth(), "CheckBox may remain flexible/wrapping");
                assertEquals(Region.USE_COMPUTED_SIZE, radio.getMinWidth(), "RadioButton may remain flexible/wrapping");

                Label lbl = new Label("Fecha:");
                Button btnRecalc = new Button("Recalcular");
                FlowPane flow = UiLabels.actionFlow(8, 8, lbl, btnRecalc);
                assertEquals(2, flow.getChildren().size());
                assertEquals(Region.USE_PREF_SIZE, lbl.getMinWidth(), "Toolbar label inside actionFlow must keep full text");
                assertEquals(Region.USE_PREF_SIZE, btnRecalc.getMinWidth(), "Button inside actionFlow must keep full text");
            } catch (Throwable t) {
                error.set(t);
            } finally {
                done.countDown();
            }
        });

        assertTrue(done.await(5, TimeUnit.SECONDS), "JavaFX assertion timed out");
        if (error.get() != null) {
            throw new AssertionError("JavaFX readability test failed", error.get());
        }
    }

    @Test
    void majorDesktopViewsAndTablesProtectButtonsAgainstTruncation() throws Exception {
        Path uiRoot = Path.of("src/main/java/com/cartera/ui");
        assertTrue(Files.exists(uiRoot), "Desktop UI source directory must exist");

        List<String> protectedViews = List.of(
                "CarteraApplication.java",
                "views/SettlementManagementView.java",
                "views/CashManagementView.java",
                "views/CustomersView.java",
                "views/LoansView.java",
                "views/ReportsView.java",
                "views/TodayCollectionsView.java",
                "views/TreasuryManagementView.java",
                "views/DashboardView.java",
                "views/AuditView.java",
                "views/CreditHistoryView.java",
                "views/ConfigurationView.java",
                "views/Customer360Dialog.java",
                "views/PaymentDialog.java",
                "views/ReceiptDialog.java",
                "views/ImportMobileSyncDialog.java",
                "views/RecoveryDialog.java",
                "views/VendorLicensingDialog.java",
                "views/CreatorSupportPane.java",
                "views/NotificationsDialog.java",
                "views/CreateLoanDialog.java",
                "views/CustomerOperationsDialog.java",
                "views/RenewLoanDialog.java",
                "views/EditLoanDialog.java",
                "views/CustomerDialog.java",
                "views/RouteExpenseDialog.java"
        );

        for (String rel : protectedViews) {
            String src = Files.readString(uiRoot.resolve(rel));
            boolean usesProtection = src.contains("UiLabels.keepFullText")
                    || src.contains("UiLabels.actionFlow")
                    || src.contains("UiLabels.ensureReadableButtons");
            assertTrue(usesProtection, rel + " must protect its buttons with UiLabels readability helpers");
        }

        String collections = Files.readString(uiRoot.resolve("views/TodayCollectionsView.java"));
        assertTrue(collections.contains("colAction.setMinWidth(305)"), "TodayCollectionsView colAction must reserve minWidth for 4 action buttons");

        String loans = Files.readString(uiRoot.resolve("views/LoansView.java"));
        assertTrue(loans.contains("colAction.setMinWidth(320)"), "LoansView colAction must reserve minWidth for Ver Cuotas + Renovar + Editar + Fechas + Anular");

        String config = Files.readString(uiRoot.resolve("views/ConfigurationView.java"));
        assertTrue(config.contains("colRouteActions.setMinWidth(175)"), "ConfigurationView routes colRouteActions must reserve minWidth");
        assertTrue(config.contains("colAction.setMinWidth(165)"), "ConfigurationView users colAction must reserve minWidth for Editar + Desactivar");

        String history = Files.readString(uiRoot.resolve("views/CreditHistoryView.java"));
        assertTrue(history.contains("colActions.setMinWidth(105)"), "CreditHistoryView colActions must reserve minWidth for Ver Cuotas");

        String settlement = Files.readString(uiRoot.resolve("views/SettlementManagementView.java"));
        assertTrue(settlement.contains("UiLabels.actionFlow(10, 8, dateGroup, collectorGroup, btnHeaderAddExpense, btnRefresh)"),
                "SettlementManagementView header must use wrapping actionFlow");
    }
}
