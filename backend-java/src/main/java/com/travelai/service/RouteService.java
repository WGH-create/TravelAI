package com.travelai.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class RouteService {

    private static final double WALK_THRESHOLD_KM = 1.5;
    private static final double WALK_SPEED_KMH = 5.0;
    private static final double FALLBACK_SPEED_KMH = 30.0;
    private static final String OSRM_BASE = "https://router.project-osrm.org";

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final Map<String, Object[]> cache = new ConcurrentHashMap<>();

    public Map<String, Object> getLeg(Map<String, Object> spotA, Map<String, Object> spotB) {
        double[] pointA = point(spotA);
        double[] pointB = point(spotB);
        double straight = pointA != null && pointB != null
                ? haversine(pointA[0], pointA[1], pointB[0], pointB[1]) : 0;
        if (pointA == null || pointB == null) {
            return leg(0.0, 10.0, "unknown");
        }
        if (straight < WALK_THRESHOLD_KM) {
            return leg(round(straight, 2), Math.max(5.0, straight / WALK_SPEED_KMH * 60), "walk");
        }
        String key = round(pointA[0], 4) + "|" + round(pointA[1], 4) + "|"
                + round(pointB[0], 4) + "|" + round(pointB[1], 4);
        Object[] cached = cache.get(key);
        if (cached != null && (System.currentTimeMillis() - (long) cached[0]) < 30 * 60 * 1000) {
            @SuppressWarnings("unchecked")
            Map<String, Object> value = (Map<String, Object>) cached[1];
            return value;
        }
        String url = OSRM_BASE + "/route/v1/driving/"
                + String.format(java.util.Locale.ROOT, "%.5f,%.5f;%.5f,%.5f",
                pointA[1], pointA[0], pointB[1], pointB[0]) + "?overview=false";
        try {
            HttpRequest request = HttpRequest.newBuilder().uri(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .header("User-Agent", "TravelAI/1.0")
                    .GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                JsonNode routes = mapper.readTree(response.body()).path("routes");
                if (routes.isArray() && !routes.isEmpty()) {
                    double distance = routes.get(0).path("distance").asDouble(0) / 1000;
                    double duration = routes.get(0).path("duration").asDouble(0) / 60;
                    if (distance > 0 && duration > 0) {
                        Map<String, Object> result = leg(round(distance, 2), round(duration, 1), "osrm");
                        cache.put(key, new Object[]{System.currentTimeMillis(), result});
                        return result;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        Map<String, Object> fallback = leg(
                round(straight * 1.15, 2),
                round(straight * 1.15 / FALLBACK_SPEED_KMH * 60 + 10, 1),
                "haversine");
        cache.put(key, new Object[]{System.currentTimeMillis(), fallback});
        return fallback;
    }

    public String describeLeg(Map<String, Object> leg) {
        double distance = num(leg.get("distance_km"));
        double duration = num(leg.get("duration_minutes"));
        if ("walk".equals(leg.get("source")) || distance < WALK_THRESHOLD_KM) {
            return "步行约 " + Math.max(5, (int) Math.round(distance / WALK_SPEED_KMH * 60)) + " 分钟";
        }
        return String.format(java.util.Locale.ROOT, "打车约 %d 分钟（%.1f km）",
                Math.max(5, (int) Math.round(duration)), distance);
    }

    public Map<String, Object> optimize(List<Map<String, Object>> spots, boolean realRoads) {
        if (spots.size() <= 2) {
            List<Map<String, Object>> segments = new ArrayList<>();
            double distance = 0;
            double time = 0;
            List<String> order = spots.stream().map(spot -> str(spot.get("id"))).toList();
            if (spots.size() == 2 && realRoads) {
                Map<String, Object> leg = getLeg(spots.get(0), spots.get(1));
                segments.add(segment(spots.get(0), spots.get(1), leg));
                distance = num(leg.get("distance_km"));
                time = num(leg.get("duration_minutes"));
            }
            double duration = spots.stream().mapToDouble(spot -> numDefault(spot.get("duration"), 120)).sum();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("optimized_order", order);
            result.put("total_distance_km", round(distance, 2));
            result.put("estimated_time_minutes", (int) (duration + time));
            result.put("segments", segments);
            return result;
        }

        int n = spots.size();
        double[][] matrix = new double[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                if (i != j) {
                    matrix[i][j] = distance(spots.get(i), spots.get(j));
                }
            }
        }
        boolean[] visited = new boolean[n];
        List<Integer> route = new ArrayList<>();
        route.add(0);
        visited[0] = true;
        int current = 0;
        for (int step = 0; step < n - 1; step++) {
            int nearest = -1;
            double min = Double.POSITIVE_INFINITY;
            for (int j = 0; j < n; j++) {
                if (!visited[j] && matrix[current][j] < min) {
                    nearest = j;
                    min = matrix[current][j];
                }
            }
            if (nearest != -1) {
                route.add(nearest);
                visited[nearest] = true;
                current = nearest;
            }
        }

        List<Map<String, Object>> segments = new ArrayList<>();
        for (int i = 0; i + 1 < route.size(); i++) {
            Map<String, Object> a = spots.get(route.get(i));
            Map<String, Object> b = spots.get(route.get(i + 1));
            Map<String, Object> leg;
            if (realRoads) {
                leg = getLeg(a, b);
            } else {
                leg = leg(round(matrix[route.get(i)][route.get(i + 1)], 2),
                        round(matrix[route.get(i)][route.get(i + 1)] / FALLBACK_SPEED_KMH * 60 + 10, 1),
                        "haversine");
            }
            segments.add(segment(a, b, leg));
        }
        double totalDistance = segments.stream().mapToDouble(item -> num(item.get("distance_km"))).sum();
        double totalTime = spots.stream().mapToDouble(spot -> numDefault(spot.get("duration"), 120)).sum();
        double travelTime = segments.stream().mapToDouble(item -> num(item.get("duration_minutes"))).sum();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("optimized_order", route.stream().map(index -> str(spots.get(index).get("id"))).toList());
        result.put("total_distance_km", round(totalDistance, 2));
        result.put("estimated_time_minutes", (int) (totalTime + travelTime));
        result.put("segments", segments);
        return result;
    }

    public double haversine(double lat1, double lng1, double lat2, double lng2) {
        double radius = 6371;
        double lat1Rad = Math.toRadians(lat1);
        double lat2Rad = Math.toRadians(lat2);
        double deltaLat = Math.toRadians(lat2 - lat1);
        double deltaLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(deltaLat / 2) * Math.sin(deltaLat / 2)
                + Math.cos(lat1Rad) * Math.cos(lat2Rad)
                * Math.sin(deltaLng / 2) * Math.sin(deltaLng / 2);
        return radius * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private double distance(Map<String, Object> a, Map<String, Object> b) {
        double[] pointA = point(a);
        double[] pointB = point(b);
        if (pointA == null || pointB == null) {
            return 0.0;
        }
        return haversine(pointA[0], pointA[1], pointB[0], pointB[1]);
    }

    private Map<String, Object> segment(Map<String, Object> a, Map<String, Object> b, Map<String, Object> leg) {
        Map<String, Object> segment = new LinkedHashMap<>();
        segment.put("from", a.get("id"));
        segment.put("to", b.get("id"));
        segment.put("distance_km", round(num(leg.get("distance_km")), 2));
        segment.put("estimated_time_min", (int) Math.round(num(leg.get("duration_minutes"))));
        segment.put("duration_minutes", leg.get("duration_minutes"));
        segment.put("source", leg.get("source"));
        return segment;
    }

    private static Map<String, Object> leg(double distance, double duration, String source) {
        Map<String, Object> leg = new LinkedHashMap<>();
        leg.put("distance_km", distance);
        leg.put("duration_minutes", duration);
        leg.put("source", source);
        return leg;
    }

    private static double[] point(Map<String, Object> spot) {
        Object lat = spot.containsKey("latitude") ? spot.get("latitude") : spot.get("lat");
        Object lng = spot.containsKey("longitude") ? spot.get("longitude") : spot.get("lng");
        if (lat == null || lng == null || String.valueOf(lat).isBlank() || String.valueOf(lng).isBlank()) {
            return null;
        }
        try {
            return new double[]{Double.parseDouble(String.valueOf(lat)), Double.parseDouble(String.valueOf(lng))};
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static double round(double value, int scale) {
        double factor = Math.pow(10, scale);
        return Math.round(value * factor) / factor;
    }

    private static double num(Object value) {
        if (value == null) {
            return 0.0;
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return 0.0;
        }
    }

    private static double numDefault(Object value, double fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
