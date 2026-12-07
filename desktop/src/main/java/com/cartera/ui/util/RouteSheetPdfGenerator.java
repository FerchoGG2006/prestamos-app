package com.cartera.ui.util;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Generador PDF 1.4 multipágina puro (cero dependencias externas, compatible con OTA ~1.6 MB)
 * para la Hoja de Ruta Operativa de Kredia Desktop.
 *
 * Diseño aprobado (Spec 024):
 * - Tamaño Carta vertical (612 x 792 pt), 2 columnas de clientes por hoja (27 x 2 = 54 clientes/página).
 * - Sin tarjetas KPI, sin columnas de lapicero (OK/ABONO/OBS), sin bloque de Cuadre de campo ni cédulas.
 * - 5 sub-columnas por columna: # | CLIENTE / DIRECCIÓN | CRÉDITO (ej. 300 x 360) | CUOTA | SALDO / EST.
 * - Soporta múltiples rutas (salto de página automático entre cada ruta).
 */
public final class RouteSheetPdfGenerator {

    public static final double PAGE_W = 612.0; // Letter Portrait
    public static final double PAGE_H = 792.0;
    public static final int ROWS_PER_COLUMN = 27;
    public static final int STOPS_PER_PAGE = ROWS_PER_COLUMN * 2; // 54 clientes por hoja

    private static final double MARGIN_X = 16.0;
    private static final double GUTTER = 10.0;
    private static final double USABLE_W = PAGE_W - MARGIN_X * 2.0; // 580 pt
    private static final double COL_W = (USABLE_W - GUTTER) / 2.0;  // 285 pt por columna
    private static final double LEFT_COL_X = MARGIN_X;              // 16 pt
    private static final double RIGHT_COL_X = MARGIN_X + COL_W + GUTTER; // 311 pt

    private static final double HEADER_TABLE_TOP = 58.0;
    private static final double TABLE_HEADER_H = 17.0;
    private static final double ROW_H = 24.5;
    private static final double FOOTER_LINE_Y = 764.0;

    private static final int LOGO_WIDTH = 320;
    private static final int LOGO_HEIGHT = 76;

    // Anchos internos dentro de cada columna de 285 pt (16 + 122 + 47 + 46 + 54 = 285)
    private static final double W_NUM = 16.0;
    private static final double W_CLIENT = 122.0;
    private static final double W_LOAN = 47.0;
    private static final double W_INSTALLMENT = 46.0;
    private static final double W_BALANCE = 54.0;

    private RouteSheetPdfGenerator() {}

    public record RouteSheetStop(
            int order,
            String fullName,
            String businessName,
            String address,
            String neighborhood,
            String phone,
            BigDecimal principalAmount,
            BigDecimal totalAgreed,
            int installmentNumber,
            int totalInstallments,
            String frequency,
            BigDecimal installmentAmount,
            BigDecimal overdueTotal,
            BigDecimal loanBalance,
            boolean hasPromiseToday,
            BigDecimal promiseAmount
    ) {}

    public record RouteSheetSection(
            String officeName,
            String routeName,
            String collectorName,
            String operatingDateLabel,
            String filterLabel,
            String generatedAtLabel,
            List<RouteSheetStop> stops
    ) {}

    /**
     * Genera un PDF para una sola ruta.
     */
    public static byte[] generatePdf(RouteSheetSection section) {
        return generatePdf(List.of(section));
    }

    /**
     * Genera un PDF multipágina para una o varias rutas (cada ruta inicia en su propia página).
     */
    public static byte[] generatePdf(List<RouteSheetSection> sections) {
        if (sections == null || sections.isEmpty()) {
            throw new IllegalArgumentException("Se requiere al menos una sección de ruta para generar el PDF.");
        }

        record PlannedPage(
                RouteSheetSection section,
                List<RouteSheetStop> leftStops,
                List<RouteSheetStop> rightStops,
                boolean isFirstPageOfSection,
                int fromStopIdx,
                int toStopIdx,
                int totalStopsInSection
        ) {}

        List<PlannedPage> planned = new ArrayList<>();
        for (RouteSheetSection sec : sections) {
            List<RouteSheetStop> stops = sec.stops() != null ? sec.stops() : List.of();
            if (stops.isEmpty()) {
                planned.add(new PlannedPage(sec, List.of(), List.of(), true, 0, 0, 0));
                continue;
            }
            int secPages = Math.max(1, (int) Math.ceil((double) stops.size() / STOPS_PER_PAGE));
            for (int p = 0; p < secPages; p++) {
                int startIdx = p * STOPS_PER_PAGE;
                int endIdx = Math.min(stops.size(), startIdx + STOPS_PER_PAGE);
                List<RouteSheetStop> pageStops = stops.subList(startIdx, endIdx);
                int split = Math.min(ROWS_PER_COLUMN, pageStops.size());
                List<RouteSheetStop> left = pageStops.subList(0, split);
                List<RouteSheetStop> right = (split < pageStops.size())
                        ? pageStops.subList(split, pageStops.size())
                        : List.of();
                planned.add(new PlannedPage(sec, left, right, p == 0, startIdx + 1, endIdx, stops.size()));
            }
        }

        byte[] logoBytes = loadLogoJpegBytes();
        int totalPages = planned.size();
        List<byte[]> pageStreams = new ArrayList<>(totalPages);

        for (int i = 0; i < totalPages; i++) {
            PlannedPage page = planned.get(i);
            StringBuilder ops = new StringBuilder(8192);

            // Fondo blanco
            ops.append("1 1 1 rg\n");
            ops.append("0 0 ").append(fmt(PAGE_W)).append(" ").append(fmt(PAGE_H)).append(" re f\n");

            drawCompactHeader(ops, page.section(), page.isFirstPageOfSection(), logoBytes);

            // Columna Izquierda
            drawColumnTableHeader(ops, LEFT_COL_X, HEADER_TABLE_TOP);
            double yLeft = HEADER_TABLE_TOP + TABLE_HEADER_H;
            for (int r = 0; r < page.leftStops().size(); r++) {
                drawCompactStopRow(ops, LEFT_COL_X, page.leftStops().get(r), yLeft, r % 2 == 1);
                yLeft += ROW_H;
            }

            // Línea vertical punteada central (guía visual / doblez)
            double dividerX = MARGIN_X + COL_W + GUTTER / 2.0;
            ops.append("q 0.80 0.84 0.89 RG 0.5 w [2 3] 0 d\n")
                    .append(fmt(dividerX)).append(" ").append(fmt(PAGE_H - HEADER_TABLE_TOP)).append(" m ")
                    .append(fmt(dividerX)).append(" ").append(fmt(PAGE_H - (FOOTER_LINE_Y - 6.0))).append(" l S Q\n");

            // Columna Derecha
            if (!page.rightStops().isEmpty()) {
                drawColumnTableHeader(ops, RIGHT_COL_X, HEADER_TABLE_TOP);
                double yRight = HEADER_TABLE_TOP + TABLE_HEADER_H;
                for (int r = 0; r < page.rightStops().size(); r++) {
                    drawCompactStopRow(ops, RIGHT_COL_X, page.rightStops().get(r), yRight, r % 2 == 1);
                    yRight += ROW_H;
                }
            }

            drawFooter(ops, i + 1, totalPages, page.fromStopIdx(), page.toStopIdx(), page.totalStopsInSection());
            pageStreams.add(ops.toString().getBytes(StandardCharsets.ISO_8859_1));
        }

        return assembleMultiPagePdf(PAGE_W, PAGE_H, pageStreams, logoBytes);
    }

    /**
     * Formatea un monto en miles al estilo operativo colombiano con BigDecimal:
     * 300.000 -> "300", 360.000 -> "360", 1.000.000 -> "1.000", 1.200.000 -> "1.200", 350.500 -> "350,5".
     */
    public static String formatThousands(BigDecimal amount) {
        if (amount == null || amount.signum() == 0) {
            return "0";
        }
        BigDecimal k = amount.divide(BigDecimal.valueOf(1000), 2, RoundingMode.HALF_UP).stripTrailingZeros();
        DecimalFormatSymbols sym = new DecimalFormatSymbols(Locale.forLanguageTag("es-CO"));
        sym.setGroupingSeparator('.');
        sym.setDecimalSeparator(',');
        DecimalFormat df = (k.scale() <= 0) ? new DecimalFormat("#,##0", sym) : new DecimalFormat("#,##0.#", sym);
        return df.format(k);
    }

    /**
     * Formatea el par capital prestado x total pactado en miles (ej. "300 x 360").
     */
    public static String formatLoanPair(BigDecimal principalAmount, BigDecimal totalAgreed) {
        return formatThousands(principalAmount) + " x " + formatThousands(totalAgreed);
    }

    public static String formatFrequencyLabel(String rawFrequency) {
        if (rawFrequency == null || rawFrequency.isBlank()) {
            return "Diario";
        }
        String f = rawFrequency.trim().toUpperCase(Locale.ROOT);
        if (f.startsWith("DAI") || f.startsWith("DIA")) return "Diario";
        if (f.startsWith("WEE") || f.startsWith("SEM")) return "Semanal";
        if (f.startsWith("BIW") || f.startsWith("QUI")) return "Quincenal";
        if (f.startsWith("MON") || f.startsWith("MEN")) return "Mensual";
        if (f.startsWith("FIX") || f.startsWith("FEC")) return "Fecha Fija";
        return rawFrequency.trim();
    }

    private static void drawCompactHeader(StringBuilder ops, RouteSheetSection sec, boolean isFirstPageOfSection, byte[] logoBytes) {
        ops.append("0.020 0.588 0.412 rg\n");
        ops.append(fmt(MARGIN_X)).append(" ").append(fmt(PAGE_H - 18.0)).append(" ")
                .append(fmt(USABLE_W)).append(" 2.5 re f\n");

        String office = (sec.officeName() != null && !sec.officeName().isBlank())
                ? sec.officeName().trim().toUpperCase(Locale.ROOT)
                : "KREDIA";
        String titleSuffix = isFirstPageOfSection ? "HOJA DE RUTA" : "HOJA DE RUTA (CONT.)";
        drawText(ops, truncate(office + "  ·  " + titleSuffix, 430.0, 11.2, true),
                MARGIN_X, PAGE_H - 33.5, 11.2, true, 0.06, 0.09, 0.16);

        String route = (sec.routeName() != null && !sec.routeName().isBlank()) ? sec.routeName().trim() : "Ruta General";
        String collector = (sec.collectorName() != null && !sec.collectorName().isBlank()) ? sec.collectorName().trim() : "Sin asignar";
        String dateLbl = (sec.operatingDateLabel() != null && !sec.operatingDateLabel().isBlank()) ? sec.operatingDateLabel().trim() : "";

        StringBuilder meta = new StringBuilder();
        meta.append("Ruta: ").append(route).append("   ·   Cobrador: ").append(collector);
        if (!dateLbl.isEmpty()) {
            meta.append("   ·   Jornada: ").append(dateLbl);
        }
        drawText(ops, truncate(meta.toString(), 420.0, 7.8, false), MARGIN_X, PAGE_H - 46.0, 7.8, false, 0.24, 0.30, 0.38);

        double rightEdge = MARGIN_X + USABLE_W;
        if (logoBytes != null && logoBytes.length > 0) {
            double logoW = 66.0;
            double logoH = logoW * ((double) LOGO_HEIGHT / (double) LOGO_WIDTH);
            double logoX = rightEdge - logoW;
            double logoTopY = 22.0;
            ops.append("q\n")
                    .append(fmt(logoW)).append(" 0 0 ").append(fmt(logoH)).append(" ")
                    .append(fmt(logoX)).append(" ").append(fmt(PAGE_H - (logoTopY + logoH))).append(" cm\n")
                    .append("/Im1 Do\nQ\n");
        } else {
            drawRightText(ops, "Kredia", rightEdge, PAGE_H - 34.0, 12.0, true, 0.06, 0.09, 0.16);
        }

        String rightMeta = joinNonBlank("  ·  ", sec.filterLabel(), sec.generatedAtLabel());
        if (!rightMeta.isEmpty()) {
            drawRightText(ops, truncate(rightMeta, 155.0, 6.7, false), rightEdge, PAGE_H - 46.0, 6.7, false, 0.42, 0.47, 0.54);
        }

        ops.append("0.78 0.82 0.87 RG 0.6 w\n")
                .append(fmt(MARGIN_X)).append(" ").append(fmt(PAGE_H - 52.0)).append(" m ")
                .append(fmt(rightEdge)).append(" ").append(fmt(PAGE_H - 52.0)).append(" l S\n");
    }

    private static void drawColumnTableHeader(StringBuilder ops, double colX, double topY) {
        double bottomPdfY = PAGE_H - (topY + TABLE_HEADER_H);
        double colRight = colX + COL_W;
        double x1 = colX + W_NUM;
        double x2 = x1 + W_CLIENT;
        double x3 = x2 + W_LOAN;
        double x4 = x3 + W_INSTALLMENT;

        ops.append("0.929 0.949 0.969 rg\n0.20 0.25 0.33 RG 0.7 w\n");
        ops.append(fmt(colX)).append(" ").append(fmt(bottomPdfY)).append(" ")
                .append(fmt(COL_W)).append(" ").append(fmt(TABLE_HEADER_H)).append(" re B\n");

        ops.append("0.06 0.09 0.16 RG 1.2 w\n")
                .append(fmt(colX)).append(" ").append(fmt(PAGE_H - topY)).append(" m ")
                .append(fmt(colRight)).append(" ").append(fmt(PAGE_H - topY)).append(" l S\n");

        ops.append("0.75 0.80 0.86 RG 0.4 w\n");
        for (double cx : new double[]{x1, x2, x3, x4}) {
            ops.append(fmt(cx)).append(" ").append(fmt(PAGE_H - topY)).append(" m ")
                    .append(fmt(cx)).append(" ").append(fmt(bottomPdfY)).append(" l S\n");
        }

        double ty = PAGE_H - (topY + 11.4);
        drawCenteredInBox(ops, "#", colX, W_NUM, ty, 6.3, true, 0.06, 0.09, 0.16);
        drawText(ops, "CLIENTE / DIRECCIÓN", x1 + 3.0, ty, 6.3, true, 0.06, 0.09, 0.16);
        drawCenteredInBox(ops, "CRÉDITO", x2, W_LOAN, ty, 6.3, true, 0.06, 0.09, 0.16);
        drawRightText(ops, "CUOTA", x4 - 2.5, ty, 6.3, true, 0.06, 0.09, 0.16);
        drawRightText(ops, "SALDO / EST.", colRight - 2.5, ty, 6.3, true, 0.06, 0.09, 0.16);
    }

    private static void drawCompactStopRow(StringBuilder ops, double colX, RouteSheetStop st, double topY, boolean zebra) {
        double bottomPdfY = PAGE_H - (topY + ROW_H);
        double colRight = colX + COL_W;
        double x1 = colX + W_NUM;
        double x2 = x1 + W_CLIENT;
        double x3 = x2 + W_LOAN;
        double x4 = x3 + W_INSTALLMENT;

        boolean hasOverdue = st.overdueTotal() != null && st.overdueTotal().signum() > 0;
        if (hasOverdue) {
            ops.append("0.996 0.965 0.965 rg\n");
            ops.append(fmt(colX)).append(" ").append(fmt(bottomPdfY)).append(" ")
                    .append(fmt(COL_W)).append(" ").append(fmt(ROW_H)).append(" re f\n");
        } else if (zebra) {
            ops.append("0.976 0.984 0.992 rg\n");
            ops.append(fmt(colX)).append(" ").append(fmt(bottomPdfY)).append(" ")
                    .append(fmt(COL_W)).append(" ").append(fmt(ROW_H)).append(" re f\n");
        }

        ops.append("0.78 0.82 0.87 RG 0.45 w\n")
                .append(fmt(colX)).append(" ").append(fmt(bottomPdfY)).append(" m ")
                .append(fmt(colRight)).append(" ").append(fmt(bottomPdfY)).append(" l S\n");
        ops.append("0.72 0.77 0.83 RG 0.45 w\n")
                .append(fmt(colX)).append(" ").append(fmt(PAGE_H - topY)).append(" m ")
                .append(fmt(colX)).append(" ").append(fmt(bottomPdfY)).append(" l S\n")
                .append(fmt(colRight)).append(" ").append(fmt(PAGE_H - topY)).append(" m ")
                .append(fmt(colRight)).append(" ").append(fmt(bottomPdfY)).append(" l S\n");

        ops.append("0.88 0.91 0.94 RG 0.35 w\n");
        for (double cx : new double[]{x1, x2, x3, x4}) {
            ops.append(fmt(cx)).append(" ").append(fmt(PAGE_H - topY)).append(" m ")
                    .append(fmt(cx)).append(" ").append(fmt(bottomPdfY)).append(" l S\n");
        }

        if (hasOverdue) {
            ops.append("0.725 0.110 0.110 rg\n");
            ops.append(fmt(colX)).append(" ").append(fmt(bottomPdfY)).append(" 2.0 ").append(fmt(ROW_H)).append(" re f\n");
        }

        double line1Y = PAGE_H - (topY + 9.8);
        double line2Y = PAGE_H - (topY + 19.6);

        // 1) # Orden secuencial
        String ordLabel = st.order() >= 100
                ? String.valueOf(st.order())
                : String.format(Locale.US, "%02d", Math.max(1, st.order()));
        double ordSize = st.order() >= 100 ? 6.0 : 6.8;
        drawCenteredInBox(ops, ordLabel, colX + 1.0, W_NUM - 1.0,
                PAGE_H - (topY + 14.8), ordSize, true, 0.15, 0.21, 0.30);

        // 2) Cliente + Negocio / Dirección + Barrio + Tel (sin cédula)
        String title = joinNonBlank(" · ", st.fullName(), st.businessName());
        drawText(ops, truncate(title, W_CLIENT - 5.0, 6.9, true), x1 + 3.0, line1Y, 6.9, true, 0.06, 0.09, 0.16);

        String sub = joinNonBlank(" · ", st.address(), st.neighborhood(), st.phone());
        if (!sub.isEmpty()) {
            drawText(ops, truncate(sub, W_CLIENT - 5.0, 5.7, false), x1 + 3.0, line2Y, 5.7, false, 0.35, 0.41, 0.50);
        }

        // 3) CRÉDITO: monto prestado x total pactado (ej. "300 x 360") + frecuencia
        String loanPair = formatLoanPair(st.principalAmount(), st.totalAgreed());
        double loanFontSize = approxTextWidth(loanPair, 6.5, true) <= (W_LOAN - 3.0) ? 6.5 : 5.8;
        drawCenteredInBox(ops, loanPair, x2, W_LOAN, line1Y, loanFontSize, true, 0.12, 0.16, 0.24);
        drawCenteredInBox(ops, formatFrequencyLabel(st.frequency()), x2, W_LOAN, line2Y, 5.6, false, 0.42, 0.47, 0.54);

        // 4) CUOTA + progreso
        drawRightText(ops, formatCop(st.installmentAmount()), x4 - 2.5, line1Y, 6.9, true, 0.06, 0.09, 0.16);
        String ctaInfo = st.totalInstallments() > 0
                ? "Cta " + st.installmentNumber() + "/" + st.totalInstallments()
                : "Cta #" + st.installmentNumber();
        drawRightText(ops, truncate(ctaInfo, W_INSTALLMENT - 4.0, 5.6, false), x4 - 2.5, line2Y, 5.6, false, 0.40, 0.46, 0.54);

        // 5) SALDO + Estado (Mora / Promesa / Al día)
        drawRightText(ops, formatCop(st.loanBalance()), colRight - 2.5, line1Y, 6.9, true, 0.06, 0.09, 0.16);
        if (hasOverdue) {
            String moraTag = "MORA " + formatCopCompact(st.overdueTotal());
            double moraSize = approxTextWidth(moraTag, 5.6, true) <= (W_BALANCE - 4.0) ? 5.6 : 5.1;
            drawRightText(ops, moraTag, colRight - 2.5, line2Y, moraSize, true, 0.725, 0.110, 0.110);
        } else if (st.hasPromiseToday()) {
            BigDecimal promAmt = (st.promiseAmount() != null && st.promiseAmount().signum() > 0)
                    ? st.promiseAmount()
                    : st.installmentAmount();
            String promTag = "PROM " + formatCopCompact(promAmt);
            double promSize = approxTextWidth(promTag, 5.6, true) <= (W_BALANCE - 4.0) ? 5.6 : 5.1;
            drawRightText(ops, promTag, colRight - 2.5, line2Y, promSize, true, 0.573, 0.251, 0.055);
        } else {
            drawRightText(ops, "Al día", colRight - 2.5, line2Y, 5.7, false, 0.016, 0.471, 0.341);
        }
    }

    private static void drawFooter(StringBuilder ops, int pageNum, int totalPages, int fromOrder, int toOrder, int totalStops) {
        double rightEdge = MARGIN_X + USABLE_W;
        ops.append("0.82 0.85 0.89 RG 0.5 w\n")
                .append(fmt(MARGIN_X)).append(" ").append(fmt(PAGE_H - FOOTER_LINE_Y)).append(" m ")
                .append(fmt(rightEdge)).append(" ").append(fmt(PAGE_H - FOOTER_LINE_Y)).append(" l S\n");

        double fy = PAGE_H - (FOOTER_LINE_Y + 11.0);
        String rangeText = totalStops > 0
                ? "Paradas #" + fromOrder + " a #" + toOrder + " de " + totalStops
                : "Sin paradas";
        drawText(ops, "Kredia · Hoja de Ruta · " + rangeText
                        + " · Crédito en miles (ej. 300 x 360 = $300k para $360k)",
                MARGIN_X, fy, 6.4, false, 0.45, 0.50, 0.58);
        drawRightText(ops, "Página " + pageNum + " de " + totalPages,
                rightEdge, fy, 7.1, true, 0.20, 0.25, 0.33);
    }

    private static byte[] assembleMultiPagePdf(double pageW, double pageH, List<byte[]> pageStreams, byte[] logoBytes) {
        boolean hasLogo = logoBytes != null && logoBytes.length > 0;
        int firstPageObjId = hasLogo ? 6 : 5;

        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < pageStreams.size(); i++) {
            if (i > 0) kids.append(" ");
            kids.append(firstPageObjId + i * 2).append(" 0 R");
        }

        List<byte[]> objects = new ArrayList<>();
        objects.add(ascii("<< /Type /Catalog /Pages 2 0 R >>"));
        objects.add(ascii("<< /Type /Pages /Kids [" + kids + "] /Count " + pageStreams.size() + " >>"));
        objects.add(ascii("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"));
        objects.add(ascii("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>"));

        if (hasLogo) {
            ByteArrayOutputStream imgObj = new ByteArrayOutputStream();
            imgObj.writeBytes(ascii(String.format(Locale.US,
                    "<< /Type /XObject /Subtype /Image /Width %d /Height %d /ColorSpace /DeviceRGB "
                            + "/BitsPerComponent 8 /Filter /DCTDecode /Length %d >>\nstream\n",
                    LOGO_WIDTH, LOGO_HEIGHT, logoBytes.length)));
            imgObj.writeBytes(logoBytes);
            imgObj.writeBytes(ascii("\nendstream"));
            objects.add(imgObj.toByteArray());
        }

        for (int i = 0; i < pageStreams.size(); i++) {
            int contentObjId = firstPageObjId + i * 2 + 1;
            String res = hasLogo
                    ? "/Font << /F1 3 0 R /F2 4 0 R >> /XObject << /Im1 5 0 R >>"
                    : "/Font << /F1 3 0 R /F2 4 0 R >>";
            objects.add(ascii(String.format(Locale.US,
                    "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 %.2f %.2f] /Resources << %s >> /Contents %d 0 R >>",
                    pageW, pageH, res, contentObjId)));

            byte[] stream = pageStreams.get(i);
            ByteArrayOutputStream contentObj = new ByteArrayOutputStream();
            contentObj.writeBytes(ascii("<< /Length " + stream.length + " >>\nstream\n"));
            contentObj.writeBytes(stream);
            contentObj.writeBytes(ascii("endstream"));
            objects.add(contentObj.toByteArray());
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{'%', 'P', 'D', 'F', '-', '1', '.', '4', '\n', '%', (byte) 0xE2, (byte) 0xE3, (byte) 0xCF, (byte) 0xD3, '\n'});

        List<Integer> offsets = new ArrayList<>();
        for (int i = 0; i < objects.size(); i++) {
            offsets.add(out.size());
            out.writeBytes(ascii((i + 1) + " 0 obj\n"));
            out.writeBytes(objects.get(i));
            out.writeBytes(ascii("\nendobj\n"));
        }

        int xrefOffset = out.size();
        StringBuilder xref = new StringBuilder();
        xref.append("xref\n0 ").append(objects.size() + 1).append("\n0000000000 65535 f \n");
        for (int off : offsets) {
            xref.append(String.format(Locale.US, "%010d 00000 n \n", off));
        }
        xref.append("trailer\n<< /Size ").append(objects.size() + 1)
                .append(" /Root 1 0 R >>\nstartxref\n").append(xrefOffset).append("\n%%EOF\n");
        out.writeBytes(ascii(xref.toString()));
        return out.toByteArray();
    }

    private static byte[] loadLogoJpegBytes() {
        try (InputStream is = RouteSheetPdfGenerator.class.getResourceAsStream("/ui/kredia-logo.jpg")) {
            if (is != null) {
                return is.readAllBytes();
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static String joinNonBlank(String delimiter, String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p != null && !p.isBlank()) {
                if (sb.length() > 0) sb.append(delimiter);
                sb.append(p.trim());
            }
        }
        return sb.toString();
    }

    private static String formatCop(BigDecimal amount) {
        DecimalFormatSymbols sym = new DecimalFormatSymbols(Locale.forLanguageTag("es-CO"));
        sym.setGroupingSeparator('.');
        sym.setDecimalSeparator(',');
        DecimalFormat df = new DecimalFormat("#,##0", sym);
        return "$ " + df.format(amount != null ? amount : BigDecimal.ZERO);
    }

    private static String formatCopCompact(BigDecimal amount) {
        DecimalFormatSymbols sym = new DecimalFormatSymbols(Locale.forLanguageTag("es-CO"));
        sym.setGroupingSeparator('.');
        DecimalFormat df = new DecimalFormat("#,##0", sym);
        return "$" + df.format(amount != null ? amount : BigDecimal.ZERO);
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String fmt(double v) {
        return String.format(Locale.US, "%.2f", v);
    }

    private static void drawText(StringBuilder ops, String text, double x, double pdfY, double size, boolean bold, double r, double g, double b) {
        ops.append("BT\n/")
                .append(bold ? "F2" : "F1").append(" ").append(String.format(Locale.US, "%.1f", size)).append(" Tf\n")
                .append(String.format(Locale.US, "%.3f %.3f %.3f rg\n", r, g, b))
                .append("1 0 0 1 ").append(fmt(x)).append(" ").append(fmt(pdfY)).append(" Tm\n(")
                .append(encodePdfText(text)).append(") Tj\nET\n");
    }

    private static void drawRightText(StringBuilder ops, String text, double rightX, double pdfY, double size, boolean bold, double r, double g, double b) {
        double w = approxTextWidth(text, size, bold);
        drawText(ops, text, rightX - w, pdfY, size, bold, r, g, b);
    }

    private static void drawCenteredInBox(StringBuilder ops, String text, double boxX, double boxW, double pdfY, double size, boolean bold, double r, double g, double b) {
        double w = approxTextWidth(text, size, bold);
        double x = boxX + Math.max(0.0, (boxW - w) / 2.0);
        drawText(ops, text, x, pdfY, size, bold, r, g, b);
    }

    private static String truncate(String text, double maxW, double size, boolean bold) {
        if (text == null) return "";
        if (approxTextWidth(text, size, bold) <= maxW) return text;
        String ellipsis = "...";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            sb.append(text.charAt(i));
            if (approxTextWidth(sb + ellipsis, size, bold) > maxW) {
                if (sb.length() > 0) sb.deleteCharAt(sb.length() - 1);
                break;
            }
        }
        return sb.toString().trim() + ellipsis;
    }

    private static String encodePdfText(String raw) {
        if (raw == null) return "";
        String normalized = raw
                .replace('\u2013', '-')
                .replace('\u2014', '-')
                .replace('\u2018', '\'')
                .replace('\u2019', '\'')
                .replace('\u201C', '"')
                .replace('\u201D', '"')
                .replace('\u00A0', ' ')
                .replace('\u202F', ' ')
                .replace('\u2022', '\u00B7');
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (c == '(' || c == ')' || c == '\\') {
                sb.append('\\').append(c);
            } else if (c >= 0x20 && c <= 0x7E) {
                sb.append(c);
            } else if (c >= 0xA0 && c <= 0xFF) {
                sb.append(String.format(Locale.US, "\\%03o", (int) c));
            } else {
                sb.append(' ');
            }
        }
        return sb.toString();
    }

    private static double approxTextWidth(String text, double fontSize, boolean bold) {
        if (text == null) return 0.0;
        double units = 0.0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if ("ilI1.,:;|!· '".indexOf(ch) >= 0) units += 0.28;
            else if ("mwMW@%".indexOf(ch) >= 0) units += 0.85;
            else if (ch >= 'A' && ch <= 'Z') units += 0.68;
            else if (ch >= '0' && ch <= '9') units += 0.56;
            else units += 0.53;
        }
        return units * fontSize * (bold ? 1.04 : 1.0);
    }
}
