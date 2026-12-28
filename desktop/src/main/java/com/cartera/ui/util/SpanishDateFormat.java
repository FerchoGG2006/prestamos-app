package com.cartera.ui.util;

import java.time.LocalDate;

/**
 * Formateador de fechas en español 100% independiente de {@code jdk.localedata}.
 * Evita caídas a abreviaturas en inglés (ej. {@code Mon, 28 de Dec}) en imágenes
 * Windows empaquetadas con {@code jpackage}/{@code jlink}.
 */
public final class SpanishDateFormat {

    private static final String[] DAYS_OF_WEEK = {
            "Lunes",
            "Martes",
            "Miércoles",
            "Jueves",
            "Viernes",
            "Sábado",
            "Domingo"
    };

    private static final String[] MONTHS = {
            "enero",
            "febrero",
            "marzo",
            "abril",
            "mayo",
            "junio",
            "julio",
            "agosto",
            "septiembre",
            "octubre",
            "noviembre",
            "diciembre"
    };

    private SpanishDateFormat() {}

    /** Ej.: {@code "Lunes, 28 de diciembre de 2026"} */
    public static String formatFullDate(LocalDate date) {
        if (date == null) return "";
        String dayName = DAYS_OF_WEEK[date.getDayOfWeek().getValue() - 1];
        String monthName = MONTHS[date.getMonthValue() - 1];
        return dayName + ", " + date.getDayOfMonth() + " de " + monthName + " de " + date.getYear();
    }

    /** Ej.: {@code "Lunes 28/12/2026"} */
    public static String formatDayAndShortDate(LocalDate date) {
        if (date == null) return "";
        String dayName = DAYS_OF_WEEK[date.getDayOfWeek().getValue() - 1];
        return String.format("%s %02d/%02d/%04d", dayName, date.getDayOfMonth(), date.getMonthValue(), date.getYear());
    }
}
