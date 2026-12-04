package com.travelai.service;

import com.travelai.db.TimeUtil;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class RecommendationService {

    private static final Pattern TRAVELER_SIGNAL = Pattern.compile("\\d+\\s*[人位]|一个人|两个人|情侣|亲子");
    private static final Pattern DAY_SIGNAL = Pattern.compile("[一二三四五六七八九十两\\d]+\\s*[天日]");
    private static final Set<String> RECOMMEND_INTENTS = Set.of(
            "trip_plan", "spot_query", "budget_query", "tips_query", "recommendation");

    private final RagService ragService;

    public RecommendationService(RagService ragService) {
        this.ragService = ragService;
    }

    private record CityMeta(int daily, Set<String> tags, Set<String> moods, String why) {
    }

    private static final Map<String, CityMeta> CITIES = Map.ofEntries(
            Map.entry("大理", new CityMeta(430, Set.of("古城", "自然风光", "慢生活", "拍照"),
                    Set.of("放松", "治愈", "安静"), "洱海骑行、古城慢逛、看日落，适合放空")),
            Map.entry("丽江", new CityMeta(470, Set.of("古城", "自然风光", "夜景", "慢生活"),
                    Set.of("放松", "治愈", "安静"), "丽江古城夜景 + 束河安静散步，节奏慢")),
            Map.entry("三亚", new CityMeta(850, Set.of("海景", "亲子", "户外"),
                    Set.of("放松", "仪式感"), "海岛度假、沙滩和潜水，适合彻底躺平")),
            Map.entry("厦门", new CityMeta(620, Set.of("海景", "慢生活", "拍照", "美食"),
                    Set.of("放松", "治愈", "浪漫"), "海边散步、老街小吃，城市节奏轻")),
            Map.entry("青岛", new CityMeta(620, Set.of("海景", "拍照", "慢生活"),
                    Set.of("放松", "治愈"), "看海、老城区散步，夏秋很舒服")),
            Map.entry("成都", new CityMeta(500, Set.of("美食", "慢生活", "人文历史"),
                    Set.of("放松", "治愈"), "美食密度高，茶馆和街区适合慢逛")),
            Map.entry("西安", new CityMeta(450, Set.of("人文历史", "美食", "夜景"),
                    Set.of("仪式感"), "历史景点集中，碳水美食多，性价比高")),
            Map.entry("桂林", new CityMeta(500, Set.of("自然风光", "慢生活", "拍照"),
                    Set.of("放松", "治愈"), "山水和漓江，适合安静看风景")),
            Map.entry("昆明", new CityMeta(480, Set.of("自然风光", "慢生活"),
                    Set.of("放松", "治愈"), "气候温和，适合作为云南慢游起点")),
            Map.entry("杭州", new CityMeta(600, Set.of("自然风光", "人文历史", "慢生活"),
                    Set.of("放松", "浪漫"), "西湖和茶山，适合短途放松")),
            Map.entry("北京", new CityMeta(700, Set.of("人文历史", "夜景"),
                    Set.of("仪式感"), "博物馆和历史遗迹密集，适合人文向")),
            Map.entry("上海", new CityMeta(750, Set.of("夜景", "购物", "拍照"),
                    Set.of("仪式感", "浪漫"), "城市夜景、展馆和街区，适合都市短游")),
            Map.entry("东京", new CityMeta(1800, Set.of("购物", "拍照", "乐园", "夜景"),
                    Set.of("仪式感"), "城市体验密集，适合第一次出境")),
            Map.entry("京都", new CityMeta(1700, Set.of("人文历史", "拍照", "慢生活"),
                    Set.of("治愈", "安静"), "寺庙、庭园和老街，适合慢节奏人文游")),
            Map.entry("大阪", new CityMeta(1650, Set.of("美食", "乐园", "购物"),
                    Set.of("仪式感"), "美食和乐园集中，适合轻松玩")),
            Map.entry("曼谷", new CityMeta(1100, Set.of("美食", "人文历史", "夜景"),
                    Set.of("仪式感"), "美食、夜市和寺庙，性价比高"))
    );

    public boolean hasSignals(Map<String, Object> state, String message) {
        if (toInt(state.get("budget")) > 0 || !str(state.get("mood")).isBlank()
                || !stringList(state.get("interests")).isEmpty()) {
            return true;
        }
        if (TRAVELER_SIGNAL.matcher(message).find() || DAY_SIGNAL.matcher(message).find()) {
            return true;
        }
        return RECOMMEND_INTENTS.contains(str(state.get("intent")));
    }

    public void recommend(Map<String, Object> state) {
        state.put("intent", "recommendation");
        state.put("recommendation_mode", true);
        state.put("draft_itinerary", null);
        state.put("weather_info", null);
        state.put("rag_trace", null);

        int budget = toInt(state.get("budget"));
        int travelers = Math.max(1, toInt(state.get("travelers")));
        int days = recommendDays(state);
        String mood = str(state.get("mood"));
        List<String> interests = stringList(state.get("interests"));
        String styleText = styleText(str(state.get("travel_style")));

        Map<String, List<Map<String, Object>>> byCity = new LinkedHashMap<>();
        try {
            String query = (mood + " " + String.join(" ", interests) + " " + styleText + " 旅行 景点").trim();
            List<Map<String, Object>> spots = ragService.searchSpots(query, 30, null, null);
            for (Map<String, Object> spot : spots) {
                String city = RagService.normalizeCity(str(spot.get("city")));
                if (city != null && !city.isBlank()) {
                    byCity.computeIfAbsent(city, key -> new ArrayList<>()).add(spot);
                }
            }
        } catch (Exception ignored) {
        }

        Set<String> cityNames = new LinkedHashSet<>(CITIES.keySet());
        cityNames.addAll(byCity.keySet());
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (String city : cityNames) {
            CityMeta meta = CITIES.getOrDefault(city,
                    new CityMeta(600, Set.of(), Set.of(), "知识库里的热门城市"));
            List<Map<String, Object>> citySpots = byCity.getOrDefault(city, List.of());
            int overlap = 0;
            for (String interest : interests) {
                if (meta.tags().contains(interest)) overlap++;
            }
            boolean moodMatch = !mood.isBlank() && meta.moods().stream().anyMatch(mood::contains);
            double rating = citySpots.stream().mapToDouble(spot -> toDouble(spot.get("rating"))).average().orElse(0);
            double score = overlap * 5 + (moodMatch ? 2 : 0) + Math.min(citySpots.size(), 5) * 0.4 + rating * 0.2;
            int estimated = meta.daily() * days * travelers;
            boolean feasible = budget <= 0 || estimated <= budget;
            if (feasible) score += 3;
            String why = meta.why();
            if (!citySpots.isEmpty() && !CITIES.containsKey(city)) {
                why = "知识库热门景点：" + citySpots.stream().limit(3)
                        .map(spot -> str(spot.get("name"))).filter(name -> !name.isBlank())
                        .reduce((left, right) -> left + "、" + right).orElse("城市热门景点");
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("city", city);
            item.put("score", score);
            item.put("estimated", estimated);
            item.put("feasible", feasible);
            item.put("why", why);
            candidates.add(item);
        }

        candidates.sort(Comparator.comparingDouble((Map<String, Object> item) -> toDouble(item.get("score"))).reversed());
        List<Map<String, Object>> feasibleItems = candidates.stream()
                .filter(item -> Boolean.TRUE.equals(item.get("feasible"))).toList();
        List<Map<String, Object>> picks = new ArrayList<>(candidates.subList(0, Math.min(3, candidates.size())));

        List<String> conditions = new ArrayList<>();
        conditions.add(travelers + " 人");
        if (budget > 0) conditions.add(String.format("%,d 元", budget));
        if (!mood.isBlank()) conditions.add(mood);
        if (!interests.isEmpty()) conditions.add("想看" + String.join("、", interests));
        String condition = conditions.isEmpty() ? "还没给太多条件" : String.join(" · ", conditions);

        StringBuilder text = new StringBuilder();
        text.append("先按你说的「").append(condition).append("」给你 ")
                .append(picks.size()).append(" 个方向。\n")
                .append("下面按 **").append(days).append(" 天 ").append(Math.max(0, days - 1))
                .append(" 晚、不含出发地往返大交通** 估算：\n\n");
        for (int index = 0; index < picks.size(); index++) {
            Map<String, Object> item = picks.get(index);
            int estimated = toInt(item.get("estimated"));
            text.append(index + 1).append(". **").append(item.get("city")).append("**｜预计总花费约 ¥")
                    .append(String.format("%,d", estimated));
            if (travelers > 1) {
                text.append("（人均约 ¥").append(String.format("%,d", estimated / travelers)).append("）");
            }
            if (budget > 0 && !Boolean.TRUE.equals(item.get("feasible"))) {
                text.append("，比你 ").append(String.format("%,d", budget)).append(" 元的预算略高");
            }
            text.append("\n   ").append(item.get("why")).append("。\n");
        }
        if (budget > 0 && feasibleItems.isEmpty()) {
            text.append("\n坦白说，").append(travelers).append(" 人 ").append(String.format("%,d", budget))
                    .append(" 元按 ").append(days).append(" 天会偏紧。\n")
                    .append("建议把天数缩到 2 天、选近一点的城市，或者把预算优先留给住宿和门票；我也可以按“交通先省、住得简单”帮你重算。");
        } else {
            text.append("\n你更偏向 **看海 / 古城 / 美食 / 自然风光** 哪一种？\n")
                    .append("或者告诉我从哪个城市出发、想玩几天，我再把预算拆到交通、住宿、门票，直接排详细行程。");
        }
        state.put("response", text.toString());
        List<String> actions = new ArrayList<>();
        for (Map<String, Object> item : picks) {
            actions.add(item.get("city") + " " + days + " 日游");
        }
        state.put("suggested_actions", actions);
    }

    private int recommendDays(Map<String, Object> state) {
        LocalDate start = TimeUtil.toDate(state.get("start_date"));
        LocalDate end = TimeUtil.toDate(state.get("end_date"));
        if (start != null && end != null) {
            return Math.max(1, Math.min((int) (end.toEpochDay() - start.toEpochDay()) + 1, 10));
        }
        return 3;
    }

    private static String styleText(String style) {
        return switch (style) {
            case "cultural" -> "人文";
            case "foodie" -> "美食";
            case "photography" -> "拍照";
            case "family" -> "亲子";
            case "romantic" -> "浪漫";
            case "adventurous" -> "户外";
            default -> "休闲";
        };
    }

    private static List<String> stringList(Object value) {
        if (value instanceof List<?> list) {
            List<String> result = new ArrayList<>();
            for (Object item : list) {
                String text = str(item);
                if (!text.isBlank()) result.add(text);
            }
            return result;
        }
        return List.of();
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static int toInt(Object value) {
        if (value instanceof Number number) return number.intValue();
        try {
            return Integer.parseInt(str(value));
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static double toDouble(Object value) {
        if (value instanceof Number number) return number.doubleValue();
        try {
            return Double.parseDouble(str(value));
        } catch (Exception ignored) {
            return 0.0;
        }
    }
}
