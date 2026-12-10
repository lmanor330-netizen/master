package com.fleetpro.gps.history;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fleetpro.common.Csv;
import com.fleetpro.common.PageResponse;
import com.fleetpro.gps.history.RouteHistoryService.RouteHistory;
import com.fleetpro.gps.history.RouteHistoryService.RoutePoint;

/** Route history and playback data (GPS_VIEW). */
@RestController
@RequestMapping("/api/history")
public class RouteHistoryController {

    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);
    private static final DateTimeFormatter INDIAN = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss");

    private final RouteHistoryService history;
    private final ZoneId zone;

    public RouteHistoryController(RouteHistoryService history,
            @Value("${fleetpro.timezone:Asia/Kolkata}") String zone) {
        this.history = history;
        this.zone = ZoneId.of(zone);
    }

    @GetMapping
    public RouteHistory route(@RequestParam(required = false) Long vehicleId,
            @RequestParam(required = false) Long gpsDeviceId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(required = false) Integer minStopMinutes) {
        return history.history(vehicleId, gpsDeviceId, from, to, minStopMinutes);
    }

    /** Every point, paged, for the point table. */
    @GetMapping("/points")
    public PageResponse<RoutePoint> points(@RequestParam(required = false) Long vehicleId,
            @RequestParam(required = false) Long gpsDeviceId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        List<RoutePoint> all = history.points(vehicleId, gpsDeviceId, from, to);
        int s = size == null ? 50 : Math.max(1, Math.min(PageResponse.MAX_SIZE, size));
        int p = page == null ? 0 : Math.max(0, page);
        int start = Math.min(all.size(), p * s);
        return new PageResponse<>(all.subList(start, Math.min(all.size(), start + s)), all.size(), p, s);
    }

    @GetMapping("/export.csv")
    public ResponseEntity<String> csv(@RequestParam(required = false) Long vehicleId,
            @RequestParam(required = false) Long gpsDeviceId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        List<RoutePoint> all = history.points(vehicleId, gpsDeviceId, from, to);
        Csv csv = new Csv().row("Time (" + zone + ")", "Latitude", "Longitude", "Speed (km/h)", "Course (deg)",
                "Ignition", "Accuracy (m)", "Address");
        for (RoutePoint p : all) {
            csv.row(INDIAN.format(p.time().atZoneSameInstant(zone)), p.latitude(), p.longitude(), p.speedKmh(),
                    p.course(), p.ignition() == null ? null : p.ignition() ? "On" : "Off", p.accuracy(), p.address());
        }
        String label = history.label(vehicleId, gpsDeviceId).replaceAll("[^A-Za-z0-9-]+", "-");
        String filename = "fleetpro-route-" + label + "-" + from.atZoneSameInstant(zone).toLocalDate() + ".csv";
        return ResponseEntity.ok().contentType(CSV)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(filename).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(csv.build());
    }
}
