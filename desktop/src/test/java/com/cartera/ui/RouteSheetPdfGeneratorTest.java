package com.cartera.ui;

import com.cartera.collections.application.TodayCollectionsService;
import com.cartera.ui.util.RouteSheetPdfGenerator;
import com.cartera.ui.util.RouteSheetPdfGenerator.RouteSheetSection;
import com.cartera.ui.util.RouteSheetPdfGenerator.RouteSheetStop;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pruebas automatizadas para Spec 024: Hoja de Ruta PDF a 2 columnas,
 * notación de crédito en miles (300 x 360) y reordenamiento directo de clientes.
 */
class RouteSheetPdfGeneratorTest {

    @Test
    void formatsLoanPairInThousandsMatchingColombianRouteConvention() {
        assertEquals("300 x 360", RouteSheetPdfGenerator.formatLoanPair(
                new BigDecimal("300000"), new BigDecimal("360000")));
        assertEquals("500 x 600", RouteSheetPdfGenerator.formatLoanPair(
                new BigDecimal("500000"), new BigDecimal("600000")));
        assertEquals("1.000 x 1.200", RouteSheetPdfGenerator.formatLoanPair(
                new BigDecimal("1000000"), new BigDecimal("1200000")));
        assertEquals("350,5 x 420,6", RouteSheetPdfGenerator.formatLoanPair(
                new BigDecimal("350500"), new BigDecimal("420600")));
        assertEquals("0 x 0", RouteSheetPdfGenerator.formatLoanPair(null, BigDecimal.ZERO));
    }

    @Test
    void generatesValidTwoColumnMultiPagePdfWithoutForbiddenBlocks() {
        List<RouteSheetStop> stops = new ArrayList<>();
        for (int i = 1; i <= 64; i++) {
            stops.add(new RouteSheetStop(
                    i,
                    "Cliente Prueba " + i,
                    "Negocio " + i,
                    "Cll " + i + " #10-20",
                    "Centro",
                    "300 000 00" + String.format("%02d", i),
                    i == 1 ? new BigDecimal("300000") : new BigDecimal("500000"),
                    i == 1 ? new BigDecimal("360000") : new BigDecimal("600000"),
                    10,
                    30,
                    "DIARIO",
                    i == 1 ? new BigDecimal("12000") : new BigDecimal("20000"),
                    i % 5 == 0 ? new BigDecimal("40000") : BigDecimal.ZERO,
                    new BigDecimal("240000"),
                    i == 4,
                    new BigDecimal("40000")
            ));
        }

        RouteSheetSection section = new RouteSheetSection(
                "INVERSIONES FBV",
                "Ruta Centro",
                "Juan Carlos Perez",
                "Lunes 07/12/2026",
                "Cobrar hoy",
                "07/12/2026 07:15 a.m.",
                stops
        );

        byte[] pdf = RouteSheetPdfGenerator.generatePdf(section);
        assertNotNull(pdf);
        assertTrue(pdf.length > 5000, "El PDF debe incluir contenido real y logo embebido");

        String raw = new String(pdf, StandardCharsets.ISO_8859_1);
        assertTrue(raw.startsWith("%PDF-1.4"), "Debe comenzar con cabecera PDF 1.4");
        assertTrue(raw.contains("%%EOF"), "Debe cerrar con %%EOF");
        assertTrue(raw.contains("/Count 2"), "64 clientes a 54/hoja deben generar exactamente 2 páginas");
        assertTrue(raw.contains("Paradas #1 a #54 de 64"), "Página 1 debe alojar 54 paradas en 2 columnas");
        assertTrue(raw.contains("Paradas #55 a #64 de 64"), "Página 2 debe continuar desde #55 hasta #64");
        assertTrue(raw.contains("HOJA DE RUTA \\(CONT.\\)"), "Página 2 debe llevar encabezado de continuación");
        assertTrue(raw.contains("(300 x 360)"), "Debe mostrar la columna CRÉDITO en formato 300 x 360");
        assertTrue(raw.contains("(500 x 600)"), "Debe mostrar el resto de créditos en formato miles");
        assertTrue(raw.contains("(MORA $40.000)"), "Debe resaltar clientes en mora");
        assertTrue(raw.contains("(PROM $40.000)"), "Debe resaltar promesas del día");

        // Verificar exclusión estricta de bloques rechazados por el usuario
        assertFalse(raw.contains("CUADRE DE CAMPO"), "No debe incluir bloque Cuadre de campo");
        assertFalse(raw.contains("PARADAS EN RUTA"), "No debe incluir tarjetas KPI");
        assertFalse(raw.contains("META CUOTAS HOY"), "No debe incluir tarjetas KPI");
        assertFalse(raw.contains("MORA ACUMULADA"), "No debe incluir tarjetas KPI");
        assertFalse(raw.contains("CARTERA EN RUTA"), "No debe incluir tarjetas KPI");
        assertFalse(raw.contains("ABONO ($)"), "No debe incluir columnas de lapicero OK/ABONO/OBS");
    }

    @Test
    void separatesMultipleRoutesIntoIndependentPages() {
        RouteSheetSection r1 = new RouteSheetSection(
                "INVERSIONES FBV", "Ruta Norte", "Cobrador Norte", "Lunes 07/12/2026", "Toda la ruta", "08:00 a.m.",
                List.of(sampleStop(1, "Cliente Norte", 300000, 360000))
        );
        RouteSheetSection r2 = new RouteSheetSection(
                "INVERSIONES FBV", "Ruta Sur", "Cobrador Sur", "Lunes 07/12/2026", "Toda la ruta", "08:00 a.m.",
                List.of(sampleStop(1, "Cliente Sur", 500000, 600000))
        );

        String raw = new String(RouteSheetPdfGenerator.generatePdf(List.of(r1, r2)), StandardCharsets.ISO_8859_1);
        assertTrue(raw.contains("/Count 2"), "Dos rutas deben iniciar en páginas separadas");
        assertTrue(raw.contains("Ruta Norte"), "Debe aparecer Ruta Norte");
        assertTrue(raw.contains("Ruta Sur"), "Debe aparecer Ruta Sur");
    }

    @Test
    void movesLastCustomerDirectlyToFifthPositionAndReflectsInPdf() {
        List<String> ids = List.of("c1", "c2", "c3", "c4", "c5", "c6", "c7", "c8", "c9", "c10");
        List<String> reordered = TodayCollectionsService.reorderCustomerIdsToPosition(ids, "c10", 5);

        assertEquals(List.of("c1", "c2", "c3", "c4", "c10", "c5", "c6", "c7", "c8", "c9"), reordered);

        // Construir paradas en el nuevo orden y verificar posición #05 en el PDF
        List<RouteSheetStop> stops = new ArrayList<>();
        for (int i = 0; i < reordered.size(); i++) {
            String cid = reordered.get(i);
            stops.add(sampleStop(i + 1, "Cliente-" + cid, 300000, 360000));
        }
        String raw = new String(RouteSheetPdfGenerator.generatePdf(new RouteSheetSection(
                "INVERSIONES FBV", "Ruta Centro", "Juan", "Lunes 07/12/2026", "Toda la ruta", "07:30 a.m.", stops
        )), StandardCharsets.ISO_8859_1);

        int pos05 = raw.indexOf("(05)");
        int posC10 = raw.indexOf("(Cliente-c10)");
        int pos06 = raw.indexOf("(06)");
        assertTrue(pos05 > 0 && posC10 > pos05 && posC10 < pos06,
                "El cliente movido del último puesto al #5 debe renderizarse exactamente en la parada #05 del PDF");
    }

    @Test
    void todayCollectionsViewExposesPrintRouteSheetAndMoveToPositionButtons() throws Exception {
        Path viewPath = Path.of("src/main/java/com/cartera/ui/views/TodayCollectionsView.java");
        String src = Files.readString(viewPath, StandardCharsets.UTF_8);
        assertTrue(src.contains("new Button(\"Imprimir Hoja de Ruta\")"),
                "TodayCollectionsView debe incluir el botón Imprimir Hoja de Ruta en la barra superior");
        assertTrue(src.contains("new Button(\"Mover a #\")"),
                "TodayCollectionsView debe incluir el botón Mover a # para saltos directos de posición");
        assertTrue(src.contains("RouteSheetPdfGenerator.generatePdf"),
                "TodayCollectionsView debe generar la hoja de ruta usando RouteSheetPdfGenerator");
    }

    private static RouteSheetStop sampleStop(int order, String name, long principal, long total) {
        return new RouteSheetStop(
                order, name, "", "Cra 1 #2-3", "Centro", "310 000 0000",
                BigDecimal.valueOf(principal), BigDecimal.valueOf(total),
                5, 30, "DIARIO", new BigDecimal("12000"), BigDecimal.ZERO,
                new BigDecimal("240000"), false, BigDecimal.ZERO
        );
    }
}
