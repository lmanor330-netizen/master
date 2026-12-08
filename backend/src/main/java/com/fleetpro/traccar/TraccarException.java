package com.fleetpro.traccar;

/**
 * Base type for failures talking to Traccar. Messages are written for API clients
 * and never contain credentials, URLs or raw upstream response bodies. The original
 * low-level exception is deliberately not attached as a cause, because its message
 * can echo request URLs or response content.
 */
public class TraccarException extends RuntimeException {

    public TraccarException(String message) {
        super(message);
    }

    public TraccarException(String message, Throwable cause) {
        super(message, cause);
    }

    /** Traccar URL or credentials are missing from the environment. */
    public static class NotConfigured extends TraccarException {
        public NotConfigured() {
            super("GPS tracking service is not configured");
        }
    }

    /** Traccar did not respond within the configured timeout. */
    public static class Timeout extends TraccarException {
        public Timeout() {
            super("GPS tracking service timed out");
        }
    }

    /** Traccar could not be reached (DNS, connection refused, TLS, ...). */
    public static class Unavailable extends TraccarException {
        public Unavailable() {
            super("GPS tracking service is unavailable");
        }
    }

    /** Traccar rejected the configured credentials (HTTP 401/403). */
    public static class AuthenticationFailed extends TraccarException {
        public AuthenticationFailed() {
            super("GPS tracking service rejected the configured credentials");
        }
    }

    /** Traccar returned an unexpected status or an unreadable body. */
    public static class BadResponse extends TraccarException {
        public BadResponse(String message) {
            super(message);
        }
    }
}
