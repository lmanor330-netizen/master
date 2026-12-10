package com.fleetpro.document;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

import com.fleetpro.common.BadRequestException;

/**
 * Accepts only PDF, JPEG, PNG and WebP, identified by the file's first bytes (the browser's content type and the
 * file name are not trusted). SVG, HTML and office files are refused: they can carry scripts.
 */
public final class FileValidator {

    public record Checked(String fileName, String contentType, String sha256) {
    }

    private FileValidator() {
    }

    public static Checked check(String originalName, byte[] data, long maxBytes) {
        if (data == null || data.length == 0) {
            throw new BadRequestException("The file is empty");
        }
        if (data.length > maxBytes) {
            throw new BadRequestException("The file is too large. The limit is " + (maxBytes / (1024 * 1024)) + " MB.");
        }
        String type = sniff(data);
        if (type == null) {
            throw new BadRequestException("Only PDF, JPEG, PNG and WebP files can be uploaded");
        }
        return new Checked(safeName(originalName, type), type, sha256(data));
    }

    static String sniff(byte[] d) {
        if (starts(d, 0x25, 0x50, 0x44, 0x46, 0x2D)) {
            return "application/pdf";
        }
        if (starts(d, 0xFF, 0xD8, 0xFF)) {
            return "image/jpeg";
        }
        if (starts(d, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) {
            return "image/png";
        }
        if (d.length >= 12 && starts(d, 0x52, 0x49, 0x46, 0x46) && d[8] == 'W' && d[9] == 'E' && d[10] == 'B'
                && d[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    /** Base name only, safe characters, and an extension matching the real type. */
    static String safeName(String original, String type) {
        String name = original == null ? "" : original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        name = name.replaceAll("[^A-Za-z0-9._ -]", "_").replaceAll("^[._ ]+", "").trim();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        if (base.isBlank()) {
            base = "document";
        }
        if (base.length() > 120) {
            base = base.substring(0, 120);
        }
        String ext = switch (type) {
            case "application/pdf" -> "pdf";
            case "image/jpeg" -> "jpg";
            case "image/png" -> "png";
            default -> "webp";
        };
        return base + "." + ext.toLowerCase(Locale.ROOT);
    }

    private static boolean starts(byte[] d, int... prefix) {
        if (d.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if ((d[i] & 0xFF) != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
