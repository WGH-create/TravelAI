package com.travelai.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class AmapService {

    private static final String URL = "https://restapi.amap.com/v3/place/text";
    private static final List<String> EXCLUDED_TYPES = List.of(
            "餐饮服务", "购物服务", "住宿服务", "公司企业", "生活服务", "医疗保健",
            "政府机构", "汽车服务", "金融保险", "教育培训", "商务住宅", "道路附属");
    private static final List<String> SIGHT_TYPES = List.of(
            "风景名胜", "公园", "博物馆", "寺庙", "道观", "教堂", "游乐", "景点",
            "观景", "古镇", "温泉", "动物园", "水族馆");
    private static final List<String> EXCLUDED_NAMES = List.of(
            "市民公园", "市民广场", "社区公园", "小区", "停车场", "游客中心", "游客服务中心", "售票处");

    private final Environment environment;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public AmapService(Environment environment) {
        this.environment = environment;
    }

    public List<Map<String, Object>> search(String city) {
        String key = environment.getProperty("AMAP_API_KEY", "");
        boolean enabled = Boolean.parseBoolean(environment.getProperty("AMAP_POI_ENABLED", "true"))
                && key != null && !key.isBlank();
        if (!enabled) {
            return List.of();
        }
        String targetCity = RagService.normalizeCity(city);
        if (targetCity == null || targetCity.isBlank()) {
            targetCity = city;
        }
        int limit = Integer.parseInt(environment.getProperty("AMAP_POI_LIMIT", "12"));
        int pageSize = Math.max(1, Math.min(limit, 25));
        String query = "key=" + encode(key)
                + "&keywords=" + encode("景点")
                + "&city=" + encode(targetCity)
                + "&citylimit=true&offset=" + pageSize
                + "&page=1&extensions=all";
        try {
            HttpRequest request = HttpRequest.newBuilder().uri(URI.create(URL + "?" + query))
                    .timeout(Duration.ofSeconds(20)).GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return List.of();
            }
            JsonNode payload = mapper.readTree(response.body());
            if (!"1".equals(payload.path("status").asText())) {
                return List.of();
            }
            List<Map<String, Object>> spots = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();
            for (JsonNode poi : payload.path("pois")) {
                if (!belongsToCity(poi, targetCity) || !isAttraction(poi)) {
                    continue;
                }
                Map<String, Object> normalized = normalize(poi, targetCity);
                if (normalized == null) {
                    continue;
                }
                String keyName = String.valueOf(normalized.get("name")).replaceAll("\\s+", "");
                if (keyName.length() > 40) {
                    keyName = keyName.substring(0, 40);
                }
                if (!seen.add(keyName)) {
                    continue;
                }
                spots.add(normalized);
            }
            spots.sort((left, right) -> Double.compare(num(right.get("rating")), num(left.get("rating"))));
            return spots.size() > pageSize ? spots.subList(0, pageSize) : spots;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private boolean belongsToCity(JsonNode poi, String city) {
        String cityname = poi.path("cityname").asText("");
        if (cityname.isBlank()) {
            return false;
        }
        String target = cleanCityName(city);
        String actual = cleanCityName(cityname);
        return !target.isBlank() && !actual.isBlank() && (actual.contains(target) || target.contains(actual));
    }

    private boolean isAttraction(JsonNode poi) {
        String type = poi.path("type").asText("");
        String name = poi.path("name").asText("");
        if (EXCLUDED_NAMES.stream().anyMatch(name::contains)) {
            return false;
        }
        if (EXCLUDED_TYPES.stream().anyMatch(type::contains)) {
            return false;
        }
        return SIGHT_TYPES.stream().anyMatch(keyword -> type.contains(keyword) || name.contains(keyword));
    }

    private Map<String, Object> normalize(JsonNode poi, String city) {
        String rawName = poi.path("name").asText("").replaceAll("<[^>]+>", "").trim();
        if (rawName.isBlank()) {
            return null;
        }
        String location = poi.path("location").asText("");
        String[] parts = location.split(",");
        if (parts.length != 2) {
            return null;
        }
        double longitude;
        double latitude;
        try {
            longitude = Double.parseDouble(parts[0]);
            latitude = Double.parseDouble(parts[1]);
        } catch (NumberFormatException ignored) {
            return null;
        }

        String poiType = poi.path("type").asText("");
        JsonNode bizExt = poi.path("biz_ext");
        Double rating = toDouble(bizExt.path("rating"));
        Double price = toDouble(bizExt.path("cost"));
        String openTime = bizExt.path("open_time").asText("");
        if (openTime.isBlank()) {
            openTime = bizExt.path("opentime2").asText("");
        }
        String category = guessCategory(poiType, rawName);
        String address = poi.path("address").isArray() ? "" : poi.path("address").asText("");
        List<String> photos = new ArrayList<>();
        for (JsonNode photo : poi.path("photos")) {
            String url = photo.path("url").asText("");
            if (!url.isBlank() && photos.size() < 3) {
                photos.add(url);
            }
        }
        List<String> tags = new ArrayList<>();
        tags.add(category);
        tags.add("高德POI");
        int added = 0;
        for (String part : poiType.split(";")) {
            if (!part.trim().isBlank() && added < 4) {
                tags.add(part.trim());
                added++;
            }
        }
        String description = rawName + "是" + city + "的" + category + "，高德分类为“"
                + (poiType.isBlank() ? "景点" : poiType) + "”，地址位于" + (address.isBlank() ? city : address) + "。"
                + (rating != null && rating > 0 ? "高德评分 " + rating + "。" : "")
                + (!openTime.isBlank() ? "开放时间：" + openTime + "。" : "")
                + "该条目由高德 POI 检索补入本地知识库，具体开放信息与门票以景区现场公告为准。";

        Map<String, Object> ticket = new LinkedHashMap<>();
        ticket.put("price", price == null ? 0 : price);
        ticket.put("currency", "CNY");
        ticket.put("note", "高德 POI 未提供完整票价，以景区现场为准");

        Map<String, Object> opening = new LinkedHashMap<>();
        if (!openTime.isBlank()) {
            opening.put("open", openTime);
            opening.put("close", "");
        }

        Map<String, Object> spot = new LinkedHashMap<>();
        spot.put("name", rawName);
        spot.put("name_en", "");
        spot.put("city", city);
        spot.put("country", "中国");
        spot.put("category", category);
        spot.put("latitude", latitude);
        spot.put("longitude", longitude);
        spot.put("address", address);
        spot.put("description", description);
        spot.put("ticket_info", ticket);
        spot.put("rating", rating == null ? 0 : rating);
        spot.put("review_count", 0);
        spot.put("recommend_duration", recommendDuration(category, poiType));
        spot.put("tags", tags);
        spot.put("images", photos);
        spot.put("opening_hours", opening);
        spot.put("best_season", List.of());
        return spot;
    }

    private static String guessCategory(String poiType, String name) {
        String text = poiType + " " + name;
        if (text.contains("博物馆")) return "博物馆";
        if (text.contains("寺庙") || text.contains("道观") || text.contains("教堂")) return "寺庙";
        if (text.contains("温泉")) return "温泉";
        if (text.contains("古镇")) return "古镇";
        if (text.contains("游乐") || text.contains("主题乐园")) return "主题乐园";
        if (text.contains("观景")) return "观景台";
        if (text.contains("公园")) return "公园";
        if (text.contains("国家级景点") || text.contains("风景名胜")) return "自然风光";
        return "地标";
    }

    private static int recommendDuration(String category, String poiType) {
        if ("博物馆".equals(category)) return 180;
        if ("主题乐园".equals(category)) return 240;
        if ("寺庙".equals(category)) return 90;
        if (List.of("自然风光", "公园", "古镇", "温泉").contains(category)) return 150;
        if (poiType.contains("国家级景点")) return 180;
        return 120;
    }

    private static Double toDouble(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull() || node.isArray() || node.isObject()) {
            return null;
        }
        try {
            String text = node.asText("").trim();
            return text.isEmpty() ? null : Double.parseDouble(text);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String cleanCityName(String name) {
        String text = name == null ? "" : name.replaceAll("\\s+", "");
        for (String suffix : List.of("特别行政区", "自治州", "自治区", "地区", "城市", "市", "盟", "县", "区")) {
            if (text.endsWith(suffix)) {
                text = text.substring(0, text.length() - suffix.length());
            }
        }
        return text;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static double num(Object value) {
        if (value == null) return 0.0;
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return 0.0;
        }
    }
}
