package com.travelai.repo;

import com.travelai.db.Json;
import com.travelai.db.TimeUtil;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class SpotRepository {

    private final JdbcTemplate jdbc;

    public SpotRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<Map<String, Object>> mapper = (rs, rowNum) -> {
        Map<String, Object> spot = new LinkedHashMap<>();
        spot.put("id", rs.getString("id"));
        spot.put("name", rs.getString("name"));
        spot.put("name_en", rs.getString("name_en"));
        spot.put("city", rs.getString("city"));
        spot.put("country", rs.getString("country"));
        spot.put("category", rs.getString("category"));
        spot.put("latitude", number(rs.getObject("latitude")));
        spot.put("longitude", number(rs.getObject("longitude")));
        spot.put("address", rs.getString("address"));
        spot.put("description", rs.getString("description"));
        spot.put("ticket_info", Json.map(rs.getString("ticket_info")));
        spot.put("rating", number(rs.getObject("rating")));
        spot.put("review_count", intValue(rs.getObject("review_count"), 0));
        spot.put("recommend_duration", intValue(rs.getObject("recommend_duration"), 120));
        spot.put("tags", Json.list(rs.getString("tags")));
        spot.put("images", Json.list(rs.getString("images")));
        spot.put("opening_hours", Json.map(rs.getString("opening_hours")));
        spot.put("best_season", Json.list(rs.getString("best_season")));
        return spot;
    };

    public List<Map<String, Object>> search(String city, String category, String keyword, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT * FROM spots");
        List<Object> args = new ArrayList<>();
        List<String> conditions = new ArrayList<>();
        if (city != null && !city.isBlank()) {
            conditions.add("city = ?");
            args.add(city);
        }
        if (category != null && !category.isBlank()) {
            conditions.add("category = ?");
            args.add(category);
        }
        if (keyword != null && !keyword.isBlank()) {
            conditions.add("(name LIKE ? OR description LIKE ?)");
            args.add("%" + keyword + "%");
            args.add("%" + keyword + "%");
        }
        if (!conditions.isEmpty()) {
            sql.append(" WHERE ").append(String.join(" AND ", conditions));
        }
        sql.append(" ORDER BY rating DESC, review_count DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql.toString(), mapper, args.toArray());
    }

    public List<Map<String, Object>> all(int limit) {
        return jdbc.query("SELECT * FROM spots ORDER BY rating DESC LIMIT ?", mapper, limit);
    }

    public Map<String, Object> findById(String id) {
        List<Map<String, Object>> rows = jdbc.query(
                "SELECT * FROM spots WHERE id = ? LIMIT 1", mapper, id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Map<String, Object> findByNameAndCity(String name, String city) {
        List<Map<String, Object>> rows = jdbc.query(
                "SELECT * FROM spots WHERE name = ? AND city = ? LIMIT 1", mapper, name, city);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public int count() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM spots", Integer.class);
        return count == null ? 0 : count;
    }

    public List<Map<String, Object>> getCities() {
        return jdbc.query("""
                SELECT city, country, COUNT(id) AS spot_count
                FROM spots
                GROUP BY city, country
                ORDER BY COUNT(id) DESC
                """, (rs, rowNum) -> {
            Map<String, Object> city = new LinkedHashMap<>();
            city.put("city", rs.getString("city"));
            city.put("country", rs.getString("country"));
            city.put("spot_count", rs.getInt("spot_count"));
            return city;
        });
    }

    public List<Map<String, Object>> getRecommendations(String city, String style, int limit) {
        List<Map<String, Object>> spots = search(city, null, null, limit * 2, 0);
        Map<String, List<String>> styleKeywords = Map.of(
                "relaxed", List.of("休闲", "度假", "公园"),
                "adventurous", List.of("徒步", "探险", "自然"),
                "cultural", List.of("历史", "文化", "寺庙", "博物馆"),
                "family", List.of("亲子", "乐园", "公园"),
                "romantic", List.of("浪漫", "夜景", "海岛"),
                "foodie", List.of("美食", "小吃", "市场"),
                "photography", List.of("拍照", "风景", "夜景"),
                "business", List.of("市中心", "地标", "便捷")
        );
        List<String> tags = styleKeywords.getOrDefault(style, List.of());
        spots.sort((left, right) -> Double.compare(score(right, tags), score(left, tags)));
        return spots.size() > limit ? spots.subList(0, limit) : spots;
    }

    private static double score(Map<String, Object> spot, List<String> keywords) {
        String tags = String.join(" ", stringList(spot.get("tags")));
        long boost = keywords.stream().filter(tags::contains).count();
        return num(spot.get("rating")) + boost * 0.3;
    }

    @Transactional
    public int upsert(List<Map<String, Object>> spots) {
        int inserted = 0;
        String now = TimeUtil.nowDb();
        for (Map<String, Object> payload : spots) {
            String name = str(payload.get("name"));
            String city = str(payload.get("city"));
            if (name.isBlank() || city.isBlank() || findByNameAndCity(name, city) != null) {
                continue;
            }
            jdbc.update("""
                    INSERT INTO spots
                    (id, name, name_en, city, country, category, latitude, longitude, address, description,
                     ticket_info, rating, review_count, recommend_duration, tags, images, opening_hours, best_season,
                     created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    UUID.randomUUID().toString(), name, str(payload.get("name_en")), city,
                    defaultIfBlank(str(payload.get("country")), "中国"),
                    defaultIfBlank(str(payload.get("category")), "地标"),
                    numOrNull(payload.get("latitude")), numOrNull(payload.get("longitude")),
                    str(payload.get("address")), str(payload.get("description")),
                    Json.write(payload.getOrDefault("ticket_info", new LinkedHashMap<>())),
                    num(payload.get("rating")),
                    TimeUtil.toInt(payload.get("review_count"), 0),
                    TimeUtil.toInt(payload.get("recommend_duration"), 120),
                    Json.write(payload.getOrDefault("tags", new ArrayList<>())),
                    Json.write(payload.getOrDefault("images", new ArrayList<>())),
                    Json.write(payload.getOrDefault("opening_hours", new LinkedHashMap<>())),
                    Json.write(payload.getOrDefault("best_season", new ArrayList<>())),
                    now, now);
            inserted++;
        }
        return inserted;
    }

    public void clear() {
        jdbc.update("DELETE FROM spots");
    }

    private static Object numOrNull(Object value) {
        if (value == null || String.valueOf(value).isBlank()) {
            return null;
        }
        return num(value);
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

    private static Double number(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return null;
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

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    @SuppressWarnings("unchecked")
    private static List<String> stringList(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        return List.of();
    }
}
