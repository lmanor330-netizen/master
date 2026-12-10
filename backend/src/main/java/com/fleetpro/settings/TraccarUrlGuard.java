package com.fleetpro.settings;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Protects against server-side request forgery through the GPS server URL that organization administrators can
 * enter. FleetPro calls that URL from the server, so without this check an administrator could make the server
 * reach internal services (cloud metadata endpoints, the database host, localhost).
 *
 * <p>Only http/https URLs without embedded credentials are accepted, and every address the host name resolves to
 * must be public. Self-hosted GPS servers on a private network can be allowed by the platform operator with
 * {@code FLEETPRO_TRACCAR_ALLOW_PRIVATE_HOSTS=true}. URLs set through environment variables are trusted and not
 * checked here.
 */
@Component
public class TraccarUrlGuard {

    private final boolean allowPrivateHosts;

    public TraccarUrlGuard(@Value("${fleetpro.traccar.allow-private-hosts:false}") boolean allowPrivateHosts) {
        this.allowPrivateHosts = allowPrivateHosts;
    }

    /** Throws {@link IllegalArgumentException} (with a message that is safe to show) when the URL is not allowed. */
    public void check(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("The GPS server URL is not valid");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new IllegalArgumentException("The GPS server URL must start with https:// or http://");
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("Do not put a user name or password in the GPS server URL");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("The GPS server URL needs a host name");
        }
        if (allowPrivateHosts) {
            return;
        }
        String lower = host.toLowerCase(Locale.ROOT);
        if (lower.equals("localhost") || lower.endsWith(".localhost") || lower.endsWith(".internal")
                || lower.endsWith(".local")) {
            throw new IllegalArgumentException(privateMessage());
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("The GPS server host name could not be found");
        }
        for (InetAddress address : addresses) {
            if (!isPublic(address)) {
                throw new IllegalArgumentException(privateMessage());
            }
        }
    }

    static boolean isPublic(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
                || a.isMulticastAddress()) {
            return false;
        }
        byte[] b = a.getAddress();
        if (b.length == 4) {
            int first = b[0] & 0xff;
            int second = b[1] & 0xff;
            if (first == 0 || first >= 224) {
                return false;                                  // "this network", multicast, reserved
            }
            if (first == 100 && second >= 64 && second <= 127) {
                return false;                                  // carrier-grade NAT 100.64.0.0/10
            }
            if (first == 198 && (second == 18 || second == 19)) {
                return false;                                  // benchmarking 198.18.0.0/15
            }
            if (first == 192 && second == 0 && (b[2] & 0xff) == 0) {
                return false;                                  // IETF protocol assignments
            }
        } else if (b.length == 16) {
            int first = b[0] & 0xff;
            if ((first & 0xfe) == 0xfc) {
                return false;                                  // unique local fc00::/7
            }
            boolean mapped = true;                             // IPv4-mapped ::ffff:a.b.c.d
            for (int i = 0; i < 10; i++) {
                mapped &= b[i] == 0;
            }
            if (mapped && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) {
                try {
                    return isPublic(InetAddress.getByAddress(new byte[] {b[12], b[13], b[14], b[15]}));
                } catch (UnknownHostException e) {
                    return false;
                }
            }
        }
        return true;
    }

    private static String privateMessage() {
        return "The GPS server must be reachable on the public internet. Private, local and internal addresses "
                + "are not allowed for security reasons; ask the FleetPro operator if your GPS server is on a "
                + "private network.";
    }
}
