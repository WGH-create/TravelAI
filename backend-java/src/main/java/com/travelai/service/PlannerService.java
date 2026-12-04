package com.travelai.service;

import com.travelai.db.TimeUtil;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Service
public class PlannerService {

    private static final int MAX_SPOTS_PER_DAY = 4;
    private static final int DAY_START_MINUTES = 9 * 60;
    private static final int LUNCH_START = 12 * 60;
    private static final int LUNCH_END = 13 * 60 + 30;
    private static final int DAY_END_MINUTES = 20 * 60;
    private static final Map<String, String> CATEGORY_THEME = Map.ofEntries(
            Map.entry("寺庙", "历史人文"), Map.entry("历史遗迹", "历史人文"),
            Map.entry("博物馆", "文博探索"), Map.entry("公园", "城市绿意"),
            Map.entry("自然风光", "自然风光"), Map.entry("海岛", "海岛度假"),
            Map.entry("地标", "城市地标"), Map.entry("街区", "街区漫步"),
            Map.entry("购物", "逛街购物"), Map.entry("美食", "美食之旅"),
            Map.entry("主题乐园", "亲子乐园")
    );

    private final RouteService routeService;

    public PlannerService(RouteService routeService) {
        this.routeService = routeService;
    }

    public Map<String, Object> buildStructuredPlan(Map<String, Object> state, List<Map<String, Object>> spots,
                                                  Map<String, Object> weather) {
        LocalDate startDate = TimeUtil.toDate(state.get("start_date"));
        LocalDate endDate = TimeUtil.toDate(state.get("end_date"));
        if (startDate == null) startDate = LocalDate.now().plusDays(7);
        if (endDate == null) endDate = startDate.plusDays(2);
        int totalDays = Math.max(1, Math.min((int) (endDate.toEpochDay() - startDate.toEpochDay()) + 1, 15));
        int travelers = Math.max(1, TimeUtil.toInt(state.get("travelers"), 1));
        int budget = TimeUtil.toInt(state.get("budget"), 0);
        String destination = defaultIfBlank(String.valueOf(state.getOrDefault("destination", "")), "目的地");
        String style = defaultIfBlank(String.valueOf(state.getOrDefault("travel_style", "")), "relaxed");

        List<Map<String, Object>> cleaned = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Map<String, Object> spot : spots) {
            String spotId = str(spot.get("id"));
            String name = str(spot.get("name"));
            if (name.isBlank() || seen.contains(spotId)) {
                continue;
            }
            seen.add(spotId);
            cleaned.add(spot);
        }
        cleaned.sort((left, right) -> Double.compare(num(right.get("rating")), num(left.get("rating"))));
        List<Map<String, Object>> limited = new ArrayList<>(
                cleaned.subList(0, Math.min(cleaned.size(), totalDays * MAX_SPOTS_PER_DAY)));

        if (limited.size() > 2) {
            Map<String, Object> order = routeService.optimize(
                    limited.stream().map(spot -> {
                        Map<String, Object> payload = new LinkedHashMap<>();
                        payload.put("id", spot.get("id"));
                        payload.put("lat", num(spot.get("latitude")));
                        payload.put("lng", num(spot.get("longitude")));
                        payload.put("duration", TimeUtil.toInt(spot.get("recommend_duration"), 120));
                        return payload;
                    }).toList(), false);
            List<Map<String, Object>> ordered = new ArrayList<>();
            Map<String, Map<String, Object>> index = new LinkedHashMap<>();
            for (Map<String, Object> spot : limited) {
                index.put(str(spot.get("id")), spot);
            }
            for (Object id : asList(order.get("optimized_order"))) {
                Map<String, Object> spot = index.get(str(id));
                if (spot != null) ordered.add(spot);
            }
            limited = ordered;
        }

        List<Map<String, Object>> anchors = limited.stream()
                .filter(spot -> TimeUtil.toInt(spot.get("recommend_duration"), 120) >= 300)
                .limit(totalDays).toList();
        List<Map<String, Object>> normalSpots = limited.stream()
                .filter(spot -> !anchors.contains(spot)).toList();

        List<List<Map<String, Object>>> dayGroups = new ArrayList<>();
        for (int i = 0; i < totalDays; i++) dayGroups.add(new ArrayList<>());
        for (int i = 0; i < anchors.size(); i++) dayGroups.get(i).add(anchors.get(i));

        List<Integer> freeDays = new ArrayList<>();
        for (int i = 0; i < totalDays; i++) if (dayGroups.get(i).isEmpty()) freeDays.add(i);
        if (freeDays.isEmpty()) {
            freeDays = new ArrayList<>();
            for (int i = 0; i < totalDays; i++) freeDays.add(i);
        }

        if (!normalSpots.isEmpty()) {
            int base = normalSpots.size() / freeDays.size();
            int extra = normalSpots.size() % freeDays.size();
            int cursor = 0;
            for (int position = 0; position < freeDays.size(); position++) {
                int count = base + (position < extra ? 1 : 0);
                int end = Math.min(cursor + count, normalSpots.size());
                List<Map<String, Object>> chunk = normalSpots.subList(cursor, end);
                cursor = end;
                int dayIndex = freeDays.get(position);
                if (dayGroups.get(dayIndex).size() < MAX_SPOTS_PER_DAY) {
                    int capacity = MAX_SPOTS_PER_DAY - dayGroups.get(dayIndex).size();
                    dayGroups.get(dayIndex).addAll(chunk.subList(0, Math.min(capacity, chunk.size())));
                }
            }
        }

        Map<String, Map<String, Object>> weatherMap = new LinkedHashMap<>();
        if (weather != null) {
            for (Object forecastObject : asList(weather.get("forecasts"))) {
                Map<String, Object> forecast = asMap(forecastObject);
                Object date = forecast.get("date");
                if (date != null) weatherMap.put(String.valueOf(date), forecast);
            }
        }

        List<Map<String, Object>> days = new ArrayList<>();
        int totalCost = 0;
        for (int dayIndex = 0; dayIndex < totalDays; dayIndex++) {
            LocalDate dayDate = startDate.plusDays(dayIndex);
            List<Map<String, Object>> daySpots = dayGroups.get(dayIndex);
            List<Map<String, Object>> outSpots = new ArrayList<>();
            int cursor = DAY_START_MINUTES;
            int dayCost = 0;
            int travelTotal = 0;

            for (int position = 0; position < daySpots.size(); position++) {
                Map<String, Object> spot = daySpots.get(position);
                int duration = Math.max(60, Math.min(TimeUtil.toInt(spot.get("recommend_duration"), 120), 300));
                if (duration <= 180 && cursor <= LUNCH_START && cursor + duration > LUNCH_START + 60) {
                    cursor = LUNCH_END;
                }
                if (cursor + duration > DAY_END_MINUTES) {
                    break;
                }
                String startTime = minutesToHhmm(cursor);
                String endTime = minutesToHhmm(cursor + duration);
                int price = ticketPrice(spot) * travelers;

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("id", str(spot.get("id")));
                out.put("name", spot.get("name"));
                out.put("category", spot.get("category"));
                out.put("address", spot.get("address"));
                out.put("latitude", num(spot.get("latitude")));
                out.put("longitude", num(spot.get("longitude")));
                out.put("rating", num(spot.get("rating")));
                out.put("start_time", startTime);
                out.put("end_time", endTime);
                out.put("duration_minutes", duration);
                out.put("estimated_cost", price);
                out.put("notes", substring(str(spot.get("description")), 80));
                out.put("transport_to_next", "");
                outSpots.add(out);
                dayCost += price;
                cursor += duration;

                if (position + 1 < daySpots.size()) {
                    Map<String, Object> next = daySpots.get(position + 1);
                    Map<String, Object> leg = routeService.getLeg(spot, next);
                    out.put("transport_to_next", routeService.describeLeg(leg));
                    int moveMinutes = (int) Math.round(num(leg.get("duration_minutes")));
                    travelTotal += moveMinutes;
                    cursor += moveMinutes;
                }
            }

            int spotCount = outSpots.size();
            String theme = dayTheme(daySpots);
            String names = String.join("、", outSpots.stream().limit(3).map(item -> str(item.get("name"))).toList());
            String summary;
            if (!outSpots.isEmpty()) {
                summary = "今日以「" + theme + "」为主，依次游览 " + names
                        + (spotCount > 3 ? "等" : "")
                        + "；景点间交通约 " + travelTotal + " 分钟，含餐食与市内交通的日均花费约 "
                        + (dayCost + 150 * travelers + 60 * travelers) + " 元。";
            } else {
                summary = "今日为自由活动，可按状态灵活安排，推荐到老城区散步或体验当地美食。";
            }
            int itineraryCost = dayCost + 150 * travelers + 60 * travelers;
            totalCost += itineraryCost;

            Map<String, Object> day = new LinkedHashMap<>();
            day.put("day_number", dayIndex + 1);
            day.put("date", dayDate.toString());
            day.put("theme", theme);
            day.put("summary", summary);
            day.put("weather_info", weatherMap.get(dayDate.toString()));
            day.put("spots", outSpots);
            day.put("estimated_cost", itineraryCost);
            day.put("travel_minutes", travelTotal);
            days.add(day);
        }

        List<String> tips = new ArrayList<>();
        if (weather != null && weather.get("tips") != null) {
            tips.add(String.valueOf(weather.get("tips")));
        }
        if (budget > 0 && totalCost > budget) {
            tips.add("当前预估总花费约 " + totalCost + " 元，已超出预算 " + budget
                    + " 元，可减少付费景点或选择更高性价比的住宿。");
        } else if (budget > 0) {
            tips.add("预估总花费约 " + totalCost + " 元，在预算 " + budget + " 元以内。");
        }
        tips.add("热门景点建议提前 1-3 天在官方渠道预约，避免现场排队。");
        tips.add("机票与酒店提前 3-4 周预订通常更划算。");

        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("title", destination + totalDays + "日行程");
        plan.put("destination", destination);
        plan.put("start_date", startDate.toString());
        plan.put("end_date", endDate.toString());
        plan.put("travelers", travelers);
        plan.put("budget", budget);
        plan.put("travel_style", style);
        plan.put("days", days);
        plan.put("total_estimated_cost", totalCost);
        plan.put("tips", tips);
        plan.put("generated_by", "TravelAI");
        return plan;
    }

    private String dayTheme(List<Map<String, Object>> spots) {
        if (spots.isEmpty()) return "自由活动";
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Map<String, Object> spot : spots) {
            String category = str(spot.get("category"));
            if (!category.isBlank()) counts.merge(category, 1, Integer::sum);
        }
        if (counts.isEmpty()) return "自由活动";
        String most = counts.entrySet().stream()
                .max((left, right) -> Integer.compare(left.getValue(), right.getValue()))
                .map(Map.Entry::getKey).orElse("城市漫游");
        return CATEGORY_THEME.getOrDefault(most, most.isBlank() ? "城市漫游" : most);
    }

    private int ticketPrice(Map<String, Object> spot) {
        Object info = spot.get("ticket_info");
        if (info instanceof Map<?, ?> map) {
            for (String key : List.of("price", "adult", "ticket")) {
                Object value = map.get(key);
                if (value instanceof Number number) return number.intValue();
                if (value instanceof String text && !text.isBlank()) {
                    String digits = text.replaceAll("\\D", "");
                    if (!digits.isEmpty()) return Integer.parseInt(digits);
                }
            }
        }
        if (info instanceof String text) {
            String digits = text.replaceAll("\\D", "");
            if (!digits.isEmpty()) return Integer.parseInt(digits);
        }
        return 0;
    }

    private static String minutesToHhmm(int minutes) {
        int value = Math.max(0, minutes);
        return String.format("%02d:%02d", value / 60, value % 60);
    }

    private static String substring(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static double num(Object value) {
        if (value == null) return 0.0;
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return 0.0;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> ? (Map<String, Object>) value : new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object value) {
        return value instanceof List<?> ? (List<Object>) value : List.of();
    }
}
