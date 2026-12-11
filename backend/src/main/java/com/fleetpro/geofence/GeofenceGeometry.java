package com.fleetpro.geofence;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Point-in-geofence tests and the polygon text format. Distances in metres. */
public final class GeofenceGeometry {

    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?(?:[eE][-+]?\\d+)?");

    private GeofenceGeometry() {
    }

    public static boolean contains(Geofence g, double lat, double lon) {
        if (g.getShape() == Geofence.Shape.CIRCLE) {
            return g.getCenterLatitude() != null && g.getCenterLongitude() != null && g.getRadiusMeters() != null
                    && distanceMeters(g.getCenterLatitude(), g.getCenterLongitude(), lat, lon) <= g.getRadiusMeters();
        }
        return inside(parse(g.getPolygon()), lat, lon);
    }

    /** Ray casting on latitude/longitude, accurate for geofence-sized areas. */
    static boolean inside(List<double[]> polygon, double lat, double lon) {
        boolean in = false;
        int n = polygon.size();
        if (n < 3) {
            return false;
        }
        for (int i = 0, j = n - 1; i < n; j = i++) {
            double yi = polygon.get(i)[0], xi = polygon.get(i)[1];
            double yj = polygon.get(j)[0], xj = polygon.get(j)[1];
            if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) {
                in = !in;
            }
        }
        return in;
    }

    public static List<double[]> parse(String text) {
        List<double[]> points = new ArrayList<>();
        if (text == null) {
            return points;
        }
        Matcher m = NUMBER.matcher(text);
        List<Double> numbers = new ArrayList<>();
        while (m.find()) {
            numbers.add(Double.parseDouble(m.group()));
        }
        for (int i = 0; i + 1 < numbers.size(); i += 2) {
            points.add(new double[] {numbers.get(i), numbers.get(i + 1)});
        }
        return points;
    }

    public static String format(List<List<Double>> points) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < points.size(); i++) {
            List<Double> p = points.get(i);
            sb.append(i == 0 ? "" : ",").append(String.format(Locale.ROOT, "[%.7f,%.7f]", p.get(0), p.get(1)));
        }
        return sb.append(']').toString();
    }

    public static double distanceMeters(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371008.8;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(lat1))
                * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
    }
}
