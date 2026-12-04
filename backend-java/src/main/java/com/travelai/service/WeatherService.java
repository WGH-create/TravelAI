package com.travelai.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelai.config.AppPaths;
import com.travelai.db.Json;
import com.travelai.db.TimeUtil;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class WeatherService {

    private static final String[] WEEKDAYS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};
    private static final Map<Integer, String[]> WEATHER_CODES = Map.ofEntries(
            Map.entry(0, new String[]{"晴", "☀️"}),
            Map.entry(1, new String[]{"大部晴朗", "🌤️"}),
            Map.entry(2, new String[]{"多云", "⛅"}),
            Map.entry(3, new String[]{"阴", "☁️"}),
            Map.entry(45, new String[]{"雾", "🌫️"}),
            Map.entry(48, new String[]{"雾凇", "🌫️"}),
            Map.entry(51, new String[]{"毛毛雨", "🌦️"}),
            Map.entry(53, new String[]{"毛毛雨", "🌦️"}),
            Map.entry(55, new String[]{"毛毛雨", "🌦️"}),
            Map.entry(56, new String[]{"冻雨", "🌧️"}),
            Map.entry(57, new String[]{"冻雨", "🌧️"}),
            Map.entry(61, new String[]{"小雨", "🌧️"}),
            Map.entry(63, new String[]{"中雨", "🌧️"}),
            Map.entry(65, new String[]{"大雨", "🌧️"}),
            Map.entry(66, new String[]{"冻雨", "🌧️"}),
            Map.entry(67, new String[]{"冻雨", "🌧️"}),
            Map.entry(71, new String[]{"小雪", "🌨️"}),
            Map.entry(73, new String[]{"中雪", "🌨️"}),
            Map.entry(75, new String[]{"大雪", "🌨️"}),
            Map.entry(77, new String[]{"雪粒", "🌨️"}),
            Map.entry(80, new String[]{"阵雨", "🌦️"}),
            Map.entry(81, new String[]{"阵雨", "🌦️"}),
            Map.entry(82, new String[]{"强阵雨", "🌧️"}),
            Map.entry(85, new String[]{"阵雪", "🌨️"}),
            Map.entry(86, new String[]{"阵雪", "🌨️"}),
            Map.entry(95, new String[]{"雷阵雨", "⛈️"}),
            Map.entry(96, new String[]{"雷暴冰雹", "⛈️"}),
            Map.entry(99, new String[]{"雷暴冰雹", "⛈️"})
    );
    private static final Map<String, double[]> CITY_COORDS = Map.ofEntries(
            Map.entry("东京", new double[]{35.6762, 139.6503}),
            Map.entry("京都", new double[]{35.0116, 135.7681}),
            Map.entry("大阪", new double[]{34.6937, 135.5023}),
            Map.entry("三亚", new double[]{18.2528, 109.5119}),
            Map.entry("丽江", new double[]{26.8721, 100.2299}),
            Map.entry("大理", new double[]{25.6065, 100.2676}),
            Map.entry("曼谷", new double[]{13.7563, 100.5018}),
            Map.entry("北京", new double[]{39.9042, 116.4074}),
            Map.entry("上海", new double[]{31.2304, 121.4737}),
            Map.entry("成都", new double[]{30.5728, 104.0668}),
            Map.entry("西安", new double[]{34.3416, 108.9398}),
            Map.entry("杭州", new double[]{30.2741, 120.1551}),
            Map.entry("厦门", new double[]{24.4798, 118.0894}),
            Map.entry("青岛", new double[]{36.0671, 120.3826}),
            Map.entry("桂林", new double[]{25.2736, 110.2900}),
            Map.entry("昆明", new double[]{25.0389, 102.7183})
    );

    private final AppPaths paths;
    private final Environment environment;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final Map<String, Object[]> cache = new ConcurrentHashMap<>();
    private volatile Map<String, double[]> coords;

    public WeatherService(AppPaths paths, Environment environment) {
        this.paths = paths;
        this.environment = environment;
    }

    public Map<String, Object> getWeather(String city, String startDate, String endDate) {
        String provider = environment.getProperty("WEATHER_PROVIDER", "open-meteo").toLowerCase();
        if (!provider.equals("mock") && !provider.equals("demo")) {
            Map<String, Object> real = fetchOpenMeteo(city, TimeUtil.toDate(startDate), TimeUtil.toDate(endDate));
            if (real != null) {
                return real;
            }
        }
        Map<String, Object> mock = mockWeather(city, TimeUtil.toDate(startDate), TimeUtil.toDate(endDate));
        mock.put("source", "mock");
        return mock;
    }

    private Map<String, Object> fetchOpenMeteo(String city, LocalDate start, LocalDate end) {
        Map<String, double[]> cityCoords = cityCoords();
        double[] point = cityCoords.get(city);
        if (point == null) {
            return null;
        }
        LocalDate base = start == null ? LocalDate.now() : start;
        LocalDate finish = end == null ? base.plusDays(6) : end;
        LocalDate today = LocalDate.now();
        if (finish.isBefore(today) || finish.isAfter(today.plusDays(16))) {
            return null;
        }
        String cacheKey = city + ":" + base + ":" + finish;
        Object[] cached = cache.get(cacheKey);
        if (cached != null && (System.currentTimeMillis() - (long) cached[0]) < 30 * 60 * 1000) {
            @SuppressWarnings("unchecked")
            Map<String, Object> value = (Map<String, Object>) cached[1];
            return value;
        }

        String url = "https://api.open-meteo.com/v1/forecast?latitude=" + round(point[0], 4)
                + "&longitude=" + round(point[1], 4)
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,wind_speed_10m_max"
                + "&timezone=auto&start_date=" + base + "&end_date=" + finish;
        try {
            HttpRequest request = HttpRequest.newBuilder().uri(URI.create(url))
                    .timeout(Duration.ofSeconds(15)).GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return null;
            }
            JsonNode daily = mapper.readTree(response.body()).path("daily");
            JsonNode dates = daily.path("time");
            if (!dates.isArray() || dates.isEmpty()) {
                return null;
            }
            List<Map<String, Object>> forecasts = new ArrayList<>();
            for (int index = 0; index < dates.size(); index++) {
                LocalDate day = LocalDate.parse(dates.get(index).asText());
                int code = intNode(daily.path("weather_code"), index, 0);
                String[] weather = WEATHER_CODES.getOrDefault(code, new String[]{"多云", "⛅"});
                Double high = doubleNode(daily.path("temperature_2m_max"), index);
                Double low = doubleNode(daily.path("temperature_2m_min"), index);
                Object rain = nullableNode(daily.path("precipitation_probability_max"), index);
                Double wind = doubleNode(daily.path("wind_speed_10m_max"), index);
                Map<String, Object> forecast = new LinkedHashMap<>();
                forecast.put("date", day.toString());
                forecast.put("weekday", WEEKDAYS[day.getDayOfWeek().getValue() - 1]);
                forecast.put("weather", weather[0]);
                forecast.put("icon", weather[1]);
                forecast.put("temp_high", high == null ? null : round(high, 1));
                forecast.put("temp_low", low == null ? null : round(low, 1));
                forecast.put("rain_probability", rain);
                forecast.put("wind", wind == null ? null : Math.round(wind) + " km/h");
                forecast.put("weather_code", code);
                forecasts.add(forecast);
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("city", city);
            result.put("forecasts", forecasts);
            result.put("tips", weatherTips(forecasts));
            result.put("source", "open-meteo");
            result.put("provider", "Open-Meteo 真实预报");
            cache.put(cacheKey, new Object[]{System.currentTimeMillis(), result});
            return result;
        } catch (Exception ignored) {
            return null;
        }
    }

    private Map<String, Object> mockWeather(String city, LocalDate start, LocalDate end) {
        String[][] types = {{"晴", "☀️"}, {"多云", "⛅"}, {"阴", "☁️"}, {"小雨", "🌧️"}};
        LocalDate base = start == null ? LocalDate.now() : start;
        int days = end == null ? 7 : (int) (end.toEpochDay() - base.toEpochDay()) + 1;
        days = Math.max(1, Math.min(days, 14));
        double[] point = cityCoords().get(city);
        double highBase;
        double lowBase;
        if (point != null) {
            highBase = 30 - Math.abs(point[0] - 25) * 0.45;
            lowBase = highBase - 7;
        } else {
            lowBase = 18;
            highBase = 29;
        }
        Random random = new Random((city + "-" + base).hashCode());
        List<Map<String, Object>> forecasts = new ArrayList<>();
        for (int offset = 0; offset < days; offset++) {
            String[] weather = types[random.nextInt(types.length)];
            LocalDate day = base.plusDays(offset);
            int high = random.nextInt(Math.max(1, (int) highBase + 3 - ((int) highBase - 2))) + (int) highBase - 2;
            int low = random.nextInt(Math.max(1, (int) lowBase + 2 - ((int) lowBase - 3))) + (int) lowBase - 3;
            Map<String, Object> forecast = new LinkedHashMap<>();
            forecast.put("date", day.toString());
            forecast.put("weekday", WEEKDAYS[day.getDayOfWeek().getValue() - 1]);
            forecast.put("weather", weather[0]);
            forecast.put("icon", weather[1]);
            forecast.put("temp_high", Math.max(high, low + 3));
            forecast.put("temp_low", Math.min(low, high - 3));
            forecast.put("wind", random.nextInt(3) + 1 + "级");
            forecast.put("pm25", random.nextInt(61) + 20);
            forecasts.add(forecast);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("city", city);
        result.put("forecasts", forecasts);
        result.put("tips", weatherTips(forecasts));
        result.put("source", "mock");
        result.put("provider", "演示数据");
        return result;
    }

    private String weatherTips(List<Map<String, Object>> forecasts) {
        List<String> tips = new ArrayList<>();
        int rainy = 0;
        for (Map<String, Object> item : forecasts) {
            if (String.valueOf(item.getOrDefault("weather", "")).contains("雨")) {
                rainy++;
            }
        }
        if (rainy > 0) {
            tips.add("行程中有 " + rainy + " 天可能有雨，建议携带雨具。");
        }
        double sum = 0;
        int count = 0;
        for (Map<String, Object> item : forecasts) {
            Object high = item.get("temp_high");
            if (high instanceof Number number) {
                sum += number.doubleValue();
                count++;
            }
        }
        double avg = count == 0 ? 0 : sum / count;
        if (avg > 30) {
            tips.add("气温较高，注意防暑防晒，多补充水分。");
        } else if (avg < 15) {
            tips.add("气温较低，建议携带外套和保暖衣物。");
        }
        return tips.isEmpty() ? "天气总体良好，适合出行。" : String.join(" ", tips);
    }

    @SuppressWarnings("unchecked")
    private Map<String, double[]> cityCoords() {
        if (coords != null) {
            return coords;
        }
        Map<String, double[]> result = new LinkedHashMap<>(CITY_COORDS);
        try {
            var seed = paths.seedFile("spots_seed.json");
            if (seed != null) {
                Map<String, Object> payload = Json.map(Files.readString(seed, StandardCharsets.UTF_8));
                List<Map<String, Object>> spots = listOfMaps(payload.get("spots"));
                Map<String, List<double[]>> grouped = new LinkedHashMap<>();
                for (Map<String, Object> spot : spots) {
                    String city = String.valueOf(spot.get("city"));
                    if (spot.get("latitude") == null || spot.get("longitude") == null) {
                        continue;
                    }
                    grouped.computeIfAbsent(city, key -> new ArrayList<>())
                            .add(new double[]{num(spot.get("latitude")), num(spot.get("longitude"))});
                }
                for (Map.Entry<String, List<double[]>> entry : grouped.entrySet()) {
                    double lat = entry.getValue().stream().mapToDouble(item -> item[0]).average().orElse(0);
                    double lng = entry.getValue().stream().mapToDouble(item -> item[1]).average().orElse(0);
                    result.put(entry.getKey(), new double[]{lat, lng});
                }
            }
        } catch (Exception ignored) {
            // Built-in coordinates remain available.
        }
        coords = result;
        return coords;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOfMaps(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                result.add((Map<String, Object>) map);
            }
        }
        return result;
    }

    private static int intNode(JsonNode node, int index, int fallback) {
        return node.isArray() && index < node.size() && !node.get(index).isNull() ? node.get(index).asInt() : fallback;
    }

    private static Double doubleNode(JsonNode node, int index) {
        return node.isArray() && index < node.size() && !node.get(index).isNull() ? node.get(index).asDouble() : null;
    }

    private static Object nullableNode(JsonNode node, int index) {
        if (!node.isArray() || index >= node.size() || node.get(index).isNull()) {
            return null;
        }
        return node.get(index).isNumber() ? node.get(index).asDouble() : node.get(index).asText();
    }

    private static double round(double value, int scale) {
        double factor = Math.pow(10, scale);
        return Math.round(value * factor) / factor;
    }

    private static double num(Object value) {
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (Exception ignored) {
            return 0.0;
        }
    }
}
