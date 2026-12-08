package com.fleetpro.common;

import java.math.BigDecimal;
import java.time.temporal.TemporalAccessor;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Minimal RFC 4180 CSV writer. Cells that a spreadsheet would treat as a formula
 * ({@code = + - @}, tab, carriage return) are prefixed with an apostrophe to prevent CSV injection.
 */
public final class Csv {

    private final StringBuilder out = new StringBuilder();

    public Csv row(List<?> cells) {
        out.append(cells.stream().map(Csv::cell).collect(Collectors.joining(","))).append("\r\n");
        return this;
    }

    public Csv row(Object... cells) {
        return row(java.util.Arrays.asList(cells));
    }

    /** UTF-8 BOM so Excel opens non-ASCII text (for example the rupee sign) correctly. */
    public String build() {
        return "﻿" + out;
    }

    static String cell(Object value) {
        if (value == null) {
            return "";
        }
        String text;
        if (value instanceof BigDecimal bd) {
            text = bd.toPlainString();
        } else if (value instanceof Number || value instanceof Boolean || value instanceof TemporalAccessor
                || value instanceof Enum<?>) {
            // Numbers, dates and enum constants are produced by us, never formula-like user input.
            text = value.toString();
            return needsQuoting(text) ? quote(text) : text;
        } else {
            text = value.toString();
            if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
                text = "'" + text;
            }
        }
        return needsQuoting(text) ? quote(text) : text;
    }

    private static boolean needsQuoting(String text) {
        return text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r");
    }

    private static String quote(String text) {
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }
}
