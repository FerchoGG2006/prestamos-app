package com.cartera.ui.util;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Accordion;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.MenuButton;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TitledPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Traducción centralizada de códigos internos a lenguaje comercial para la interfaz.
 * Ninguna pantalla debe mostrar códigos crudos (GASTO_RUTA_DATOS, EGRESO, route-norte…).
 */
public final class UiLabels {

    private UiLabels() {}

    private static final Map<String, String> CASH_CATEGORIES = Map.ofEntries(
            Map.entry("BASE_INICIAL", "Base inicial / Fondeo"),
            Map.entry("RECAUDO_OFICINA", "Entrega de recaudo a oficina"),
            Map.entry("RETIRO_CAJA_PRINCIPAL", "Retiro a caja principal"),
            Map.entry("AJUSTE_ARQUEO", "Ajuste de arqueo"),
            Map.entry("GASTO_GASOLINA", "Gasolina"),
            Map.entry("GASTO_VIATICOS", "Viáticos"),
            Map.entry("GASTO_RUTA_GASOLINA", "Gasolina (ruta)"),
            Map.entry("GASTO_RUTA_PINCHAZO", "Pinchazo / Taller"),
            Map.entry("GASTO_RUTA_DATOS", "Recarga de datos"),
            Map.entry("GASTO_RUTA_VIATICOS", "Peaje / Viáticos"),
            Map.entry("GASTO_RUTA_OTRO", "Gasto operativo de ruta"),
            Map.entry("DESCUENTO_NOMINA_DESCUADRE", "Descuento de nómina"),
            Map.entry("DESEMBOLSO", "Desembolso de crédito"),
            Map.entry("DESEMBOLSO_CREDITO", "Desembolso de crédito"),
            Map.entry("DESEMBOLSO_RENOVACION", "Desembolso de renovación"),
            Map.entry("ANULACION_CREDITO", "Reintegro por anulación de crédito"),
            Map.entry("ANULACION_PAGO", "Reverso por anulación de pago"),
            Map.entry("COBRO", "Cobro de cuota"),
            Map.entry("COBRO_CUOTA", "Cobro de cuota"),
            Map.entry("PAGO_CUOTA", "Cobro de cuota"),
            Map.entry("PAPELERIA", "Papelería"),
            Map.entry("PAPELERIA_RENOVACION", "Papelería de renovación"),
            Map.entry("RETIRO_PAPELERIA", "Retiro de papelería"),
            Map.entry("TRASLADO_RUTA", "Traslado entre rutas"),
            Map.entry("INYECCION_CAPITAL", "Inyección de capital"),
            Map.entry("INGRESO_MANUAL", "Ingreso manual"),
            Map.entry("EGRESO_MANUAL", "Egreso manual"),
            Map.entry("OTRO", "Otro")
    );

    /** Etiqueta comercial para una categoría de caja; humaniza códigos desconocidos. */
    public static String cashCategory(String code) {
        if (code == null || code.isBlank()) return "Sin concepto";
        String key = code.trim().toUpperCase(Locale.ROOT);
        String known = CASH_CATEGORIES.get(key);
        return known != null ? known : humanize(key);
    }

    /** Convierte "ALGO_ASI" en "Algo así" de forma legible. */
    public static String humanize(String code) {
        if (code == null || code.isBlank()) return "";
        String s = code.replace('_', ' ').replace('-', ' ').trim().toLowerCase(Locale.forLanguageTag("es-CO"));
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** Formato "dd/MM/yyyy" a partir de una fecha ISO "YYYY-MM-DD"; tolera valores incompletos. */
    public static String formatDate(String iso) {
        if (iso == null || iso.length() < 10) return "—";
        return iso.substring(8, 10) + "/" + iso.substring(5, 7) + "/" + iso.substring(0, 4);
    }

    /** Formato "dd/MM/yyyy HH:mm" a partir de una marca ISO; tolera valores incompletos. */
    public static String formatDateTime(String iso) {
        if (iso == null || iso.length() < 10) return "—";
        String date = iso.substring(8, 10) + "/" + iso.substring(5, 7) + "/" + iso.substring(0, 4);
        if (iso.length() >= 16 && iso.charAt(10) == 'T') {
            return date + " " + iso.substring(11, 16);
        }
        return date;
    }

    /** Estado vacío consistente para tablas y listas. */
    public static Node emptyState(String title, String hint) {
        Label t = new Label(title);
        t.getStyleClass().add("empty-title");
        Label h = new Label(hint);
        h.getStyleClass().add("empty-hint");
        h.setWrapText(true);
        VBox box = new VBox(4, t, h);
        box.setAlignment(Pos.CENTER);
        return box;
    }

    /**
     * Garantiza que un botón, enlace o etiqueta de barra de herramientas nunca se encoja a "..."
     * cuando el contenedor horizontal se estrecha.
     */
    public static <T extends Labeled> T keepFullText(T control) {
        if (control != null) {
            control.setMinWidth(Region.USE_PREF_SIZE);
        }
        return control;
    }

    /** Aplica {@link #keepFullText(Labeled)} a múltiples controles de texto o botones. */
    public static void keepFullText(Labeled... controls) {
        if (controls == null) return;
        for (Labeled control : controls) {
            keepFullText(control);
        }
    }

    /**
     * Crea un {@link FlowPane} envolvente para barras de acciones y filtros, protegiendo
     * automáticamente todo botón, enlace o etiqueta corta contra truncamiento "...".
     */
    public static FlowPane actionFlow(double hgap, double vgap, Node... nodes) {
        FlowPane flow = new FlowPane(hgap, vgap);
        flow.setAlignment(Pos.CENTER_LEFT);
        if (nodes != null && nodes.length > 0) {
            for (Node n : nodes) {
                if (n == null) continue;
                if (n instanceof Labeled lbl && !lbl.isWrapText() && !(n instanceof RadioButton)) {
                    keepFullText(lbl);
                } else {
                    ensureReadableButtons(n);
                }
                flow.getChildren().add(n);
            }
        }
        return flow;
    }

    /**
     * Recorre recursivamente el árbol de nodos de una vista o diálogo y configura
     * {@code minWidth = Region.USE_PREF_SIZE} en todos los botones, toggle buttons,
     * hyperlinks y menu buttons sin ancho mínimo fijo explícito, evitando cualquier "...".
     */
    public static void ensureReadableButtons(Node root) {
        if (root == null) return;
        Set<Node> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        walkReadableButtons(root, visited);
    }

    private static void walkReadableButtons(Node node, Set<Node> visited) {
        if (node == null || !visited.add(node)) return;

        if ((node instanceof Button
                || (node instanceof ToggleButton && !(node instanceof RadioButton))
                || node instanceof Hyperlink
                || node instanceof MenuButton)
                && ((Region) node).getMinWidth() == Region.USE_COMPUTED_SIZE) {
            ((Region) node).setMinWidth(Region.USE_PREF_SIZE);
        }

        if (node instanceof ScrollPane sp) {
            walkReadableButtons(sp.getContent(), visited);
        }
        if (node instanceof SplitPane split) {
            for (Node item : split.getItems()) {
                walkReadableButtons(item, visited);
            }
        }
        if (node instanceof TabPane tp) {
            for (Tab tab : tp.getTabs()) {
                if (tab != null) {
                    walkReadableButtons(tab.getContent(), visited);
                }
            }
        }
        if (node instanceof TitledPane titled) {
            walkReadableButtons(titled.getContent(), visited);
        }
        if (node instanceof Accordion acc) {
            for (TitledPane pane : acc.getPanes()) {
                walkReadableButtons(pane, visited);
            }
        }
        if (node instanceof ButtonBar bar) {
            for (Node btn : bar.getButtons()) {
                walkReadableButtons(btn, visited);
            }
        }
        if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                walkReadableButtons(child, visited);
            }
        }
    }
}
