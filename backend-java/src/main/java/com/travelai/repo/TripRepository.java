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
public class TripRepository {

    private final JdbcTemplate jdbc;
    private final SpotRepository spotRepository;

    public TripRepository(JdbcTemplate jdbc, SpotRepository spotRepository) {
        this.jdbc = jdbc;
        this.spotRepository = spotRepository;
    }

    private final RowMapper<Map<String, Object>> tripMapper = (rs, rowNum) -> {
        Map<String, Object> trip = new LinkedHashMap<>();
        trip.put("id", rs.getString("id"));
        trip.put("user_id", rs.getString("user_id"));
        trip.put("title", rs.getString("title"));
        trip.put("destination", rs.getString("destination"));
        trip.put("start_date", rs.getString("start_date"));
        trip.put("end_date", rs.getString("end_date"));
        trip.put("budget", intValue(rs.getObject("budget"), 0));
        trip.put("travelers", intValue(rs.getObject("travelers"), 1));
        trip.put("status", rs.getString("status"));
        trip.put("requirements", Json.map(rs.getString("requirements")));
        String generatedPlan = rs.getString("generated_plan");
        trip.put("generated_plan", generatedPlan == null || generatedPlan.isBlank() ? null : Json.map(generatedPlan));
        trip.put("created_at", TimeUtil.iso(rs.getString("created_at")));
        trip.put("updated_at", TimeUtil.iso(rs.getString("updated_at")));
        return trip;
    };

    public Map<String, Object> list(String userId, String status, int limit, int offset) {
        String where = "WHERE user_id = ?" + (status != null && !status.isBlank() ? " AND status = ?" : "");
        List<Object> args = new ArrayList<>();
        args.add(userId);
        if (status != null && !status.isBlank()) {
            args.add(status);
        }
        Integer total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM trips " + where, Integer.class, args.toArray());
        List<Map<String, Object>> rows = jdbc.query(
                "SELECT * FROM trips " + where + " ORDER BY created_at DESC LIMIT ? OFFSET ?",
                tripMapper, append(args, limit, offset).toArray());
        for (Map<String, Object> trip : rows) {
            attachDays(trip);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", rows);
        result.put("total", total == null ? 0 : total);
        return result;
    }

    public Map<String, Object> get(String userId, String tripId) {
        List<Map<String, Object>> rows = jdbc.query(
                "SELECT * FROM trips WHERE id = ? AND user_id = ? LIMIT 1",
                tripMapper, tripId, userId);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> trip = rows.get(0);
        attachDays(trip);
        return trip;
    }

    @Transactional
    public Map<String, Object> create(String userId, Map<String, Object> payload) {
        String id = UUID.randomUUID().toString();
        String now = TimeUtil.nowDb();
        jdbc.update("""
                INSERT INTO trips
                (id, user_id, title, destination, start_date, end_date, budget, travelers,
                 status, requirements, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'planning', ?, ?, ?)
                """,
                id, userId,
                str(payload.get("title")), str(payload.get("destination")),
                str(payload.get("start_date")), str(payload.get("end_date")),
                TimeUtil.toInt(payload.get("budget"), 0),
                TimeUtil.toInt(payload.get("travelers"), 1),
                Json.write(payload.getOrDefault("requirements", new LinkedHashMap<>())),
                now, now);
        return get(userId, id);
    }

    @Transactional
    public void update(String userId, String tripId, Map<String, Object> changes) {
        List<String> assignments = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        for (String column : List.of("title", "destination", "start_date", "end_date", "status")) {
            if (changes.containsKey(column)) {
                assignments.add(column + " = ?");
                args.add(changes.get(column));
            }
        }
        if (changes.containsKey("budget")) {
            assignments.add("budget = ?");
            args.add(TimeUtil.toInt(changes.get("budget"), 0));
        }
        if (changes.containsKey("travelers")) {
            assignments.add("travelers = ?");
            args.add(TimeUtil.toInt(changes.get("travelers"), 1));
        }
        if (changes.containsKey("requirements")) {
            assignments.add("requirements = ?");
            args.add(Json.write(changes.get("requirements")));
        }
        if (assignments.isEmpty()) {
            return;
        }
        assignments.add("updated_at = ?");
        args.add(TimeUtil.nowDb());
        args.add(tripId);
        args.add(userId);
        jdbc.update("UPDATE trips SET " + String.join(", ", assignments) + " WHERE id = ? AND user_id = ?",
                args.toArray());
    }

    @Transactional
    public void updateGeneratedPlan(String userId, String tripId, Map<String, Object> plan, String title) {
        String newTitle = title == null || title.isBlank() ? null : title;
        if (newTitle == null) {
            jdbc.update("UPDATE trips SET generated_plan = ?, status = 'planning', updated_at = ? WHERE id = ? AND user_id = ?",
                    Json.write(plan), TimeUtil.nowDb(), tripId, userId);
        } else {
            jdbc.update("UPDATE trips SET generated_plan = ?, title = ?, status = 'planning', updated_at = ? WHERE id = ? AND user_id = ?",
                    Json.write(plan), newTitle, TimeUtil.nowDb(), tripId, userId);
        }
    }

    @Transactional
    public boolean delete(String userId, String tripId) {
        List<String> dayIds = jdbc.queryForList(
                "SELECT id FROM itinerary_days WHERE trip_id = ?", String.class, tripId);
        if (!dayIds.isEmpty()) {
            jdbc.update("DELETE FROM itinerary_spots WHERE day_id IN (" + placeholders(dayIds.size()) + ")",
                    dayIds.toArray());
        }
        jdbc.update("DELETE FROM itinerary_days WHERE trip_id = ?", tripId);
        jdbc.update("DELETE FROM bookings WHERE trip_id = ?", tripId);
        return jdbc.update("DELETE FROM trips WHERE id = ? AND user_id = ?", tripId, userId) > 0;
    }

    @Transactional
    public void persistPlan(String tripId, Map<String, Object> plan) {
        jdbc.update("DELETE FROM itinerary_spots WHERE day_id IN (SELECT id FROM itinerary_days WHERE trip_id = ?)", tripId);
        jdbc.update("DELETE FROM itinerary_days WHERE trip_id = ?", tripId);

        List<Object> days = asList(plan.get("days"));
        for (Object dayObject : days) {
            Map<String, Object> day = asMap(dayObject);
            String dayId = UUID.randomUUID().toString();
            String now = TimeUtil.nowDb();
            jdbc.update("""
                    INSERT INTO itinerary_days
                    (id, trip_id, day_number, date, theme, summary, weather_info, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    dayId, tripId,
                    TimeUtil.toInt(day.get("day_number"), 1),
                    str(day.get("date")),
                    str(day.get("theme")),
                    str(day.get("summary")),
                    Json.write(day.get("weather_info")),
                    now);

            int index = 0;
            for (Object spotObject : asList(day.get("spots"))) {
                Map<String, Object> item = asMap(spotObject);
                String spotId = str(item.get("id"));
                if (spotId.isBlank() || spotRepository.findById(spotId) == null) {
                    continue;
                }
                jdbc.update("""
                        INSERT INTO itinerary_spots
                        (id, day_id, spot_id, order_index, start_time, end_time, duration_minutes,
                         transport_to_next, estimated_cost, notes, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                        UUID.randomUUID().toString(), dayId, spotId, index++,
                        str(item.get("start_time")), str(item.get("end_time")),
                        TimeUtil.toInt(item.get("duration_minutes"), 120),
                        str(item.get("transport_to_next")),
                        TimeUtil.toInt(item.get("estimated_cost"), 0),
                        str(item.get("notes")), now);
            }
        }
    }

    private void attachDays(Map<String, Object> trip) {
        String tripId = str(trip.get("id"));
        List<Map<String, Object>> days = jdbc.query("""
                SELECT * FROM itinerary_days WHERE trip_id = ? ORDER BY day_number ASC
                """, (rs, rowNum) -> {
            Map<String, Object> day = new LinkedHashMap<>();
            day.put("id", rs.getString("id"));
            day.put("day_number", rs.getInt("day_number"));
            day.put("date", rs.getString("date"));
            day.put("theme", rs.getString("theme"));
            day.put("summary", rs.getString("summary"));
            day.put("weather_info", Json.map(rs.getString("weather_info")));
            return day;
        }, tripId);

        for (Map<String, Object> day : days) {
            String dayId = str(day.get("id"));
            List<Map<String, Object>> spots = jdbc.query("""
                    SELECT i.*, s.name AS spot_name, s.category AS spot_category,
                           s.address AS spot_address, s.latitude AS spot_latitude,
                           s.longitude AS spot_longitude, s.rating AS spot_rating
                    FROM itinerary_spots i
                    LEFT JOIN spots s ON s.id = i.spot_id
                    WHERE i.day_id = ?
                    ORDER BY i.order_index ASC
                    """, (rs, rowNum) -> {
                Map<String, Object> spot = new LinkedHashMap<>();
                spot.put("id", rs.getString("id"));
                spot.put("spot_id", rs.getString("spot_id"));
                spot.put("order_index", rs.getInt("order_index"));
                spot.put("start_time", rs.getString("start_time"));
                spot.put("end_time", rs.getString("end_time"));
                spot.put("duration_minutes", rs.getInt("duration_minutes"));
                spot.put("transport_to_next", rs.getString("transport_to_next"));
                spot.put("estimated_cost", rs.getInt("estimated_cost"));
                spot.put("notes", rs.getString("notes"));
                spot.put("name", rs.getString("spot_name"));
                spot.put("category", rs.getString("spot_category"));
                spot.put("address", rs.getString("spot_address"));
                spot.put("latitude", nullableDouble(rs.getObject("spot_latitude")));
                spot.put("longitude", nullableDouble(rs.getObject("spot_longitude")));
                spot.put("rating", nullableDouble(rs.getObject("spot_rating")));
                return spot;
            }, dayId);
            day.put("spots", spots);
        }
        trip.put("days", days);
    }

    private static List<Object> append(List<Object> args, int limit, int offset) {
        List<Object> result = new ArrayList<>(args);
        result.add(limit);
        result.add(offset);
        return result;
    }

    private static String placeholders(int count) {
        return String.join(", ", java.util.Collections.nCopies(count, "?"));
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

    private static Double nullableDouble(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> ? (Map<String, Object>) value : new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object value) {
        return value instanceof List<?> ? (List<Object>) value : new ArrayList<>();
    }
}
