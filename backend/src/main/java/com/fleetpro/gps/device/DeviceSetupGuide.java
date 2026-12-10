package com.fleetpro.gps.device;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.fleetpro.gps.device.GpsServerConfigService.ServerInfo;

/**
 * Configuration instructions for a device. Values come from FleetPro's GPS server settings and the
 * Traccar protocol table; app names, links and setting labels are those of the official Traccar Client app
 * (github.com/traccar/traccar-client). No SMS commands are shown: they differ between models and firmware,
 * so users are pointed to their device's manual instead of a guess.
 */
@Component
public class DeviceSetupGuide {

    public static final String ANDROID_APP = "https://play.google.com/store/apps/details?id=org.traccar.client";
    public static final String IOS_APP = "https://itunes.apple.com/app/traccar-client/id843156974";

    public record Field(String label, String value, boolean copy) {
    }

    public record Guide(String kind, List<Field> fields, List<String> steps, List<String> notes, String appLink,
            boolean modelVerified, boolean ready, String problem) {
    }

    private final GpsServerConfigService server;
    private final DeviceCatalog catalog;

    public DeviceSetupGuide(GpsServerConfigService server, DeviceCatalog catalog) {
        this.server = server;
        this.catalog = catalog;
    }

    public Guide forDevice(GpsDevice d) {
        ServerInfo info = server.info();
        DeviceType type = d.getDeviceType() == null ? DeviceType.TRACKER : d.getDeviceType();
        return type.isPhone() ? phone(d, type, info) : tracker(d, info);
    }

    private Guide phone(GpsDevice d, DeviceType type, ServerInfo info) {
        boolean ios = type == DeviceType.IPHONE;
        List<Field> fields = List.of(
                new Field("Device identifier", d.getUniqueId(), true),
                new Field("Server URL", info.clientUrl() == null ? "Not configured" : info.clientUrl(),
                        info.clientUrl() != null),
                new Field("Location accuracy", "High", false));
        List<String> steps = new ArrayList<>();
        steps.add("Install Traccar Client from the " + (ios ? "App Store" : "Google Play Store")
                + " (free, by Traccar).");
        steps.add("Open the app and its settings. Set Device identifier to " + d.getUniqueId()
                + " exactly, and Server URL to the address above. Tap Save.");
        steps.add("Set Location accuracy to High.");
        steps.add(ios ? "When iOS asks for location access, choose Allow While Using App, then in Settings → "
                + "Traccar Client → Location choose Always and keep Precise Location on."
                : "When Android asks for location access, choose Allow all the time and keep precise location on.");
        steps.add(ios ? "Keep Background App Refresh on for Traccar Client (Settings → General)."
                : "If the app asks, turn off battery optimization for Traccar Client so it keeps running in the "
                        + "background.");
        steps.add("Turn on Continuous tracking (or tap Start service). Then come back here and verify the connection.");
        List<String> notes = List.of(
                "The Server URL is where the phone sends GPS data. It is not the FleetPro website address and not "
                        + "the GPS server's web page.",
                "The phone needs mobile data or Wi-Fi. Positions are sent while the app is tracking, also in the "
                        + "background.",
                "Drivers do not need a FleetPro or GPS server account.");
        String problem = info.clientUrl() == null
                ? "The phone app server URL is not configured. An administrator can set it in Settings → Traccar GPS."
                : null;
        return new Guide(type.name(), fields, steps, notes, ios ? IOS_APP : ANDROID_APP, true, problem == null,
                problem);
    }

    private Guide tracker(GpsDevice d, ServerInfo info) {
        String protocol = d.getProtocol();
        Integer port = server.portFor(protocol);
        var manufacturer = catalog.manufacturerByName(d.getManufacturer());
        boolean modelVerified = manufacturer.isPresent() && d.getModel() != null
                && manufacturer.get().models().stream().anyMatch(m -> m.equalsIgnoreCase(d.getModel()));
        List<Field> fields = new ArrayList<>();
        fields.add(new Field("Server (host)", info.deviceHost() == null ? "Not configured" : info.deviceHost(),
                info.deviceHost() != null));
        fields.add(new Field("Port", port == null ? "Choose the protocol first" : port.toString(), port != null));
        fields.add(new Field("Protocol", protocol == null ? "Not set" : protocol, false));
        fields.add(new Field("Transport", "TCP or UDP (the GPS server accepts both on this port)", false));
        fields.add(new Field("Device identifier", d.getUniqueId(), true));
        List<String> steps = new ArrayList<>();
        steps.add("Insert a SIM card with an active mobile data plan. Remove the SIM PIN and make sure the plan "
                + "has credit (and roaming, if the vehicle crosses borders).");
        steps.add("Set the APN of your mobile operator in the tracker. The operator gives you the APN name, and a "
                + "user name and password if required.");
        String tool = manufacturer.map(DeviceCatalog.Manufacturer::configTool).orElse(null);
        steps.add("Set the server address to " + (info.deviceHost() == null ? "the device server host" : info.deviceHost())
                + " and the port to " + (port == null ? "the port of its protocol" : port) + ". "
                + (tool != null ? "Use " + tool + " (the manufacturer's configuration software) for this."
                        : "Use the manufacturer's configuration software or the SMS commands in your tracker's manual."));
        steps.add("Make sure the tracker reports identifier " + d.getUniqueId()
                + " (normally its IMEI, printed on the label).");
        steps.add("Install the tracker with the GPS antenna facing the sky (not under metal), connect power and "
                + "switch it on. Then verify the connection here.");
        List<String> notes = new ArrayList<>();
        notes.add("FleetPro does not show SMS commands because they differ between models and firmware versions. "
                + "Use the commands from your tracker's manual or ask the seller.");
        if (protocol == null) {
            notes.add("The protocol is not set, so the port cannot be shown. Choose the protocol with Edit device "
                    + "(your tracker's manual or seller can tell you which one it uses).");
        } else if (!modelVerified) {
            notes.add("This model is not in FleetPro's verified list. The " + protocol + " protocol and port were "
                    + "chosen by you; check them against your tracker's manual.");
        }
        if (info.deviceHostSource() == GpsServerConfigService.Source.DERIVED) {
            notes.add("The server host is taken from the GPS server's web address. If your trackers use a different "
                    + "address, an administrator can set it in Settings → Traccar GPS.");
        }
        String problem = info.deviceHost() == null
                ? "The device server is not configured. An administrator can set it in Settings → Traccar GPS."
                : protocol == null ? "Choose the tracker's protocol to see the port." : null;
        return new Guide("TRACKER", fields, steps, notes, null, modelVerified, problem == null, problem);
    }
}
