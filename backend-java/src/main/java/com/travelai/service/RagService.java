package com.travelai.service;

import com.travelai.config.AppPaths;
import com.travelai.db.Json;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class RagService {

    public static final Map<String, String> CITY_ALIASES = Map.ofEntries(
            Map.entry("日本东京", "东京"),
            Map.entry("东京", "东京"),
            Map.entry("tokyo", "东京"),
            Map.entry("京都", "京都"),
            Map.entry("大阪", "大阪"),
            Map.entry("三亚", "三亚"),
            Map.entry("丽江", "丽江"),
            Map.entry("大理", "大理"),
            Map.entry("曼谷", "曼谷"),
            Map.entry("泰国曼谷", "曼谷"),
            Map.entry("北京", "北京"),
            Map.entry("上海", "上海"),
            Map.entry("成都", "成都"),
            Map.entry("西安", "西安"),
            Map.entry("杭州", "杭州"),
            Map.entry("重庆", "重庆"),
            Map.entry("厦门", "厦门"),
            Map.entry("青岛", "青岛"),
            Map.entry("桂林", "桂林"),
            Map.entry("昆明", "昆明"),
            Map.entry("新加坡", "新加坡"),
            Map.entry("巴黎", "巴黎")
    );

    private static final List<String> KNOWN_CATEGORIES = List.of(
            "寺庙", "博物馆", "公园", "自然风光", "地标", "购物", "美食",
            "主题乐园", "历史遗迹", "街区", "海岛", "温泉", "古镇", "观景台"
    );

    private final AppPaths paths;
    private final EmbeddingService embeddings;
    private VectorStore spotStore;
    private VectorStore guideStore;

    public RagService(AppPaths paths, EmbeddingService embeddings) {
        this.paths = paths;
        this.embeddings = embeddings;
    }

    @PostConstruct
    public void init() {
        this.spotStore = new VectorStore("travel_spots", paths, embeddings);
        this.guideStore = new VectorStore("travel_guides", paths, embeddings);
    }

    public static String normalizeCity(String city) {
        if (city == null) {
            return null;
        }
        String cleaned = city.trim();
        String alias = CITY_ALIASES.get(cleaned);
        if (alias != null) {
            return alias;
        }
        return CITY_ALIASES.getOrDefault(cleaned.toLowerCase(Locale.ROOT), cleaned);
    }

    public List<Map<String, Object>> searchSpots(String query, int topK, String city, String category) {
        Map<String, Object> filter = new LinkedHashMap<>();
        String cleanCity = normalizeCity(city);
        if (cleanCity != null && !cleanCity.isBlank()) {
            filter.put("city", cleanCity);
        }
        if (category != null && KNOWN_CATEGORIES.contains(category)) {
            filter.put("category", category);
        }
        List<VectorStore.DocScore> results = spotStore.similaritySearch(query, topK, filter);
        List<Map<String, Object>> spots = new ArrayList<>();
        for (VectorStore.DocScore result : results) {
            Map<String, Object> metadata = result.metadata();
            Map<String, Object> spot = new LinkedHashMap<>();
            spot.put("id", metadata.get("id"));
            spot.put("name", metadata.get("name"));
            spot.put("name_en", metadata.get("name_en"));
            spot.put("city", metadata.get("city"));
            spot.put("country", metadata.get("country"));
            spot.put("category", metadata.get("category"));
            spot.put("address", metadata.get("address"));
            spot.put("latitude", metadata.get("latitude"));
            spot.put("longitude", metadata.get("longitude"));
            spot.put("rating", metadata.getOrDefault("rating", 0));
            spot.put("ticket_info", parseTicket(metadata.get("ticket_info")));
            spot.put("description", result.content() == null ? "" : result.content().substring(0, Math.min(500, result.content().length())));
            spot.put("recommend_duration", metadata.getOrDefault("recommend_duration", 120));
            List<String> tags = parseTags(metadata.get("tags"));
            spot.put("tags", tags);
            spot.put("source", tags.contains("高德POI") ? "amap" : "knowledge_base");
            double relevance = Math.max(0.0, 1.0 - result.distance());
            spot.put("relevance_score", Math.round(relevance * 10000.0) / 10000.0);
            spots.add(spot);
        }
        spots.sort((left, right) -> {
            int byScore = Double.compare(num(right.get("relevance_score")), num(left.get("relevance_score")));
            return byScore != 0 ? byScore : Double.compare(num(right.get("rating")), num(left.get("rating")));
        });
        return spots;
    }

    public List<Map<String, Object>> searchGuides(String query, int topK, String city) {
        Map<String, Object> filter = new LinkedHashMap<>();
        String cleanCity = normalizeCity(city);
        if (cleanCity != null && !cleanCity.isBlank()) {
            filter.put("city", cleanCity);
        }
        List<VectorStore.DocScore> results = guideStore.similaritySearch(query, topK, filter);
        List<Map<String, Object>> guides = new ArrayList<>();
        for (VectorStore.DocScore result : results) {
            Map<String, Object> guide = new LinkedHashMap<>();
            guide.put("id", result.metadata().get("id"));
            guide.put("title", result.metadata().get("title"));
            guide.put("source", result.metadata().get("source"));
            guide.put("content", result.content());
            guide.put("url", result.metadata().get("url"));
            guides.add(guide);
        }
        return guides;
    }

    public int addSpots(List<Map<String, Object>> spots) {
        List<Map<String, Object>> docs = new ArrayList<>();
        for (Map<String, Object> spot : spots) {
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("id", String.valueOf(spot.getOrDefault("id", "")));
            metadata.put("name", str(spot.get("name")));
            metadata.put("name_en", str(spot.get("name_en")));
            metadata.put("city", str(spot.get("city")));
            metadata.put("country", str(spot.get("country")));
            metadata.put("category", str(spot.get("category")));
            metadata.put("address", str(spot.get("address")));
            metadata.put("latitude", num(spot.get("latitude")));
            metadata.put("longitude", num(spot.get("longitude")));
            metadata.put("rating", num(spot.get("rating")));
            metadata.put("ticket_info", Json.write(spot.getOrDefault("ticket_info", new LinkedHashMap<>())));
            metadata.put("recommend_duration", intValue(spot.get("recommend_duration"), 120));
            metadata.put("tags", String.join(",", stringList(spot.get("tags"))));
            metadata.put("type", "spot");
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("content", defaultIfBlank(str(spot.get("description")), str(spot.get("name"))));
            doc.put("metadata", metadata);
            docs.add(doc);
        }
        for (int i = 0; i < docs.size(); i += 8) {
            spotStore.addDocuments(docs.subList(i, Math.min(i + 8, docs.size())));
        }
        return docs.size();
    }

    public int addGuides(List<Map<String, Object>> guides) {
        List<Map<String, Object>> docs = new ArrayList<>();
        for (Map<String, Object> guide : guides) {
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("id", defaultIfBlank(str(guide.get("id")), str(guide.get("title"))));
            metadata.put("title", str(guide.get("title")));
            metadata.put("city", defaultIfBlank(normalizeCity(str(guide.get("city"))), ""));
            metadata.put("source", defaultIfBlank(str(guide.get("source")), "TravelAI 攻略库"));
            metadata.put("url", str(guide.get("url")));
            metadata.put("type", "guide");
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("content", str(guide.get("content")));
            doc.put("metadata", metadata);
            docs.add(doc);
        }
        for (int i = 0; i < docs.size(); i += 8) {
            guideStore.addDocuments(docs.subList(i, Math.min(i + 8, docs.size())));
        }
        return docs.size();
    }

    public int spotCount() {
        return spotStore.count();
    }

    public int guideCount() {
        return guideStore.count();
    }

    public String storeName() {
        return "SimpleVectorStore";
    }

    public String embeddingName() {
        return embeddings.displayName();
    }

    public String embeddingModel() {
        return embeddings.displayModel();
    }

    private static List<String> parseTags(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        String text = str(value);
        if (text.isBlank()) {
            return List.of();
        }
        List<String> tags = new ArrayList<>();
        for (String tag : text.split(",")) {
            if (!tag.trim().isEmpty()) {
                tags.add(tag.trim());
            }
        }
        return tags;
    }

    private static Map<String, Object> parseTicket(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((key, item) -> result.put(String.valueOf(key), item));
            return result;
        }
        return Json.map(str(value));
    }

    private static List<String> stringList(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        return List.of();
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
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

    private static int intValue(Object value, int fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return (int) Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
