package com.fleetpro.config;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * Where GPS devices send their data, kept separate from the Traccar REST API URL ({@link TraccarProperties}).
 * Values set on the Settings page take precedence over these environment values.
 *
 * @param deviceHost     hostname or IP address trackers connect to ({@code GPS_DEVICE_HOST})
 * @param clientUrl      server URL for the Traccar Client phone app, e.g. {@code http://gps.example.com:5055}
 *                       ({@code GPS_CLIENT_URL})
 * @param protocolPorts  port overrides as {@code protocol=port,...} for servers that changed the defaults
 *                       ({@code GPS_PROTOCOL_PORTS})
 * @param shareUserIds   Traccar user ids that are given access to each newly registered device
 *                       ({@code GPS_SHARE_USER_IDS}), for example a separate read-only account
 * @param syncInterval   how often devices are synchronized with Traccar in the background
 * @param autoSync       whether background synchronization runs at all
 * @param staleAfter     a GPS fix older than this is shown as stale
 */
@ConfigurationProperties(prefix = "fleetpro.gps")
public record GpsProperties(String deviceHost, String clientUrl, String protocolPorts, List<Long> shareUserIds,
        Duration syncInterval, Boolean autoSync, Duration staleAfter) {

    public GpsProperties {
        deviceHost = StringUtils.hasText(deviceHost) ? deviceHost.trim() : null;
        clientUrl = StringUtils.hasText(clientUrl) ? clientUrl.trim() : null;
        protocolPorts = StringUtils.hasText(protocolPorts) ? protocolPorts.trim() : null;
        shareUserIds = shareUserIds == null ? List.of() : List.copyOf(shareUserIds);
        syncInterval = syncInterval == null ? Duration.ofMinutes(2) : syncInterval;
        autoSync = autoSync == null || autoSync;
        staleAfter = staleAfter == null ? Duration.ofMinutes(30) : staleAfter;
    }
}
