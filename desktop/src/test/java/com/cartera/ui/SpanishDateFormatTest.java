package com.cartera.ui;

import com.cartera.ui.util.SpanishDateFormat;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SpanishDateFormatTest {

    @Test
    void formatsDatesInSpanishRegardlessOfJvmDefaultLocale() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.ENGLISH);
            assertEquals("Lunes, 28 de diciembre de 2026",
                    SpanishDateFormat.formatFullDate(LocalDate.of(2026, 12, 28)));
            assertEquals("Miércoles, 4 de marzo de 2026",
                    SpanishDateFormat.formatFullDate(LocalDate.of(2026, 3, 4)));
            assertEquals("Sábado, 15 de agosto de 2026",
                    SpanishDateFormat.formatFullDate(LocalDate.of(2026, 8, 15)));
            assertEquals("Domingo, 27 de diciembre de 2026",
                    SpanishDateFormat.formatFullDate(LocalDate.of(2026, 12, 27)));
            assertEquals("Lunes 28/12/2026",
                    SpanishDateFormat.formatDayAndShortDate(LocalDate.of(2026, 12, 28)));
            assertEquals("", SpanishDateFormat.formatFullDate(null));
            assertEquals("", SpanishDateFormat.formatDayAndShortDate(null));
        } finally {
            Locale.setDefault(previous);
        }
    }
}
