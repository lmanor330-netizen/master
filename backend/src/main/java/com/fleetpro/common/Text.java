package com.fleetpro.common;

import java.util.Locale;

/** Input normalisation helpers. */
public final class Text {

    private Text() {
    }

    /** Trims; blank becomes {@code null}. */
    public static String clean(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** Upper-case registration/licence style identifiers with single spaces. */
    public static String identifier(String value) {
        String cleaned = clean(value);
        return cleaned == null ? null : cleaned.replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }
}
