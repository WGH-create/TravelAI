package com.travelai.service;

import com.travelai.db.Json;
import com.travelai.db.TimeUtil;
import com.travelai.repo.SpotRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class AgentService {

    private static final Logger log = LoggerFactory.getLogger(AgentService.class);
    private static final Pattern DURATION = Pattern.compile("[一二三四五六七八九十两\\d]+\\s*[天日]");
    private static final Pattern DATE_RANGE = Pattern.compile("\\d{1,2}\\s*月\\s*\\d{1,2}\\s*[日号]?.{0,8}\\d{1,2}\\s*[日号]");
    private static final Pattern TRAVEL = Pattern.compile("(去|到|飞|在)[\\u4e00-\\u9fa5A-Za-z]{2,12}");
    private static final Pattern YEAR = Pattern.compile("(?:19|20)\\d{2}");
    private static final Pattern CITY_SEPARATOR = Pattern.compile("\\s*[、,，/|+]\\s*");

    private final RagService ragService;
    private final SpotRepository spotRepository;
    private final WeatherService weatherService;
    private final RouteService routeService;
    private final PlannerService plannerService;
    private final AmapService amapService;
    private final LlmService llmService;
    private final RecommendationService recommendationService;

    public AgentService(RagService ragService, SpotRepository spotRepository, WeatherService weatherService,
                        RouteService routeService, PlannerService plannerService, AmapService amapService,
                        LlmService llmService, RecommendationService recommendationService) {
        this.ragService = ragService;
        this.spotRepository = spotRepository;
        this.weatherService = weatherService;
        this.routeService = routeService;
        this.plannerService = plannerService;
        this.amapService = amapService;
        this.llmService = llmService;
        this.recommendationService = recommendationService;
    }

    public Map<String, Object> run(String userId, String message, Map<String, Object> context) {
        return run(userId, message, context, null, null);
    }

    public Map<String, Object> run(String userId, String message, Map<String, Object> context,
                                   Consumer<String> onToken) {
        return run(userId, message, context, onToken, null);
    }

    public Map<String, Object> run(String userId, String message, Map<String, Object> context,
                                   Consumer<String> onToken, Consumer<String> onStage) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("user_id", userId);
        state.put("user_message", message);
        state.put("retrieved_spots", new ArrayList<>());
        state.put("retrieved_guides", new ArrayList<>());
        state.put("retry_count", 0);
        if (context != null) {
            state.putAll(context);
        }
        state.put("_on_stage", onStage);

        parseRequirements(state);
        if (str(state.get("destination")).isBlank()) {
            if (recommendationService.hasSignals(state, message)) {
                emitStage(state, "生成目的地推荐");
                recommendationService.recommend(state);
            } else {
                generateResponse(state);
            }
        } else {
            searchSpots(state);
            fetchWeather(state);
            generateItinerary(state, onToken);
            optimizeRoute(state);
            generateResponse(state);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("response", state.get("response"));
        result.put("intent", state.get("intent"));
        result.put("intent_confidence", state.getOrDefault("intent_confidence", 0.0));
        result.put("suggested_actions", state.getOrDefault("suggested_actions", List.of()));
        result.put("weather_info", state.get("weather_info"));
        Map<String, Object> draft = asMap(state.get("draft_itinerary"));
        result.put("draft_itinerary", draft);
        result.put("plan", draft.get("plan"));
        result.put("optimized_itinerary", state.get("optimized_itinerary"));
        result.put("destination", state.get("destination"));
        result.put("start_date", state.get("start_date"));
        result.put("end_date", state.get("end_date"));
        result.put("budget", state.get("budget"));
        result.put("travelers", state.get("travelers"));
        result.put("mood", state.get("mood"));
        result.put("interests", state.getOrDefault("interests", List.of()));
        result.put("recommendation_mode", state.getOrDefault("recommendation_mode", false));
        result.put("travel_style", state.get("travel_style"));
        result.put("retrieved_spots", state.getOrDefault("retrieved_spots", List.of()));
        result.put("rag", state.get("rag_trace"));
        return result;
    }

    private void parseRequirements(Map<String, Object> state) {
        emitStage(state, "解析旅行需求");
        String message = str(state.get("user_message"));
        String intent = detectIntent(message);
        state.put("intent", intent);
        state.put("intent_confidence", confidence(intent));

        Map<String, Object> result;
        try {
            result = llmService.extractRequirements(message, asListOfMaps(state.get("conversation")));
        } catch (Exception exception) {
            result = llmService.extractRequirementsByRule(message);
        }

        String explicitCity = cleanCity(llmService.cityInMessage(message));
        List<String> currentInterests = llmService.interestsInMessage(message);
        String destination;
        if (explicitCity.isBlank() && !currentInterests.isEmpty()) {
            // 这轮明确提了新的“想看什么”，不要硬套上一轮城市，先重新推荐
            destination = "";
        } else {
            destination = cleanCity(result.get("destination"));
            if (destination.isBlank()) {
                destination = cleanCity(state.get("destination"));
            }
        }
        state.put("destination", destination);

        String mood = str(result.get("mood"));
        if (mood.contains("想看") || mood.contains("想玩")) {
            mood = "";
        }
        state.put("mood", "null".equalsIgnoreCase(mood) ? "" : mood);
        state.put("interests", stringList(result.get("interests")));
        state.put("recommendation_mode", false);

        LocalDate start = TimeUtil.toDate(result.get("start_date"));
        LocalDate end = TimeUtil.toDate(result.get("end_date"));
        if (start == null) start = TimeUtil.toDate(state.get("start_date"));
        if (end == null) end = TimeUtil.toDate(state.get("end_date"));
        state.put("start_date", start == null ? null : start.toString());
        state.put("end_date", end == null ? null : end.toString());

        Integer budget = result.get("budget") == null ? null : TimeUtil.toInt(result.get("budget"), 0);
        state.put("budget", budget != null ? budget : state.get("budget"));
        int travelers = result.get("travelers") == null ? 0 : TimeUtil.toInt(result.get("travelers"), 0);
        if (travelers <= 0) travelers = TimeUtil.toInt(state.get("travelers"), 1);
        state.put("travelers", travelers <= 0 ? 1 : travelers);

        String style = str(result.get("travel_style"));
        if (style.isBlank()) {
            style = str(state.get("travel_style"));
        }
        style = style.trim().toLowerCase();
        if (!Set.of("relaxed", "adventurous", "cultural", "family", "romantic", "business", "foodie", "photography").contains(style)) {
            style = "relaxed";
        }
        state.put("travel_style", style);

        if (start != null && end != null && end.isBefore(start)) {
            state.put("start_date", end.toString());
            state.put("end_date", start.toString());
        }

        if (!YEAR.matcher(message).find()) {
            LocalDate today = LocalDate.now();
            LocalDate newStart = TimeUtil.toDate(state.get("start_date"));
            LocalDate newEnd = TimeUtil.toDate(state.get("end_date"));
            int guard = 0;
            while (newStart != null && newStart.isBefore(today) && guard < 4) {
                newStart = newStart.plusYears(1);
                guard++;
            }
            guard = 0;
            while (newEnd != null && newEnd.isBefore(today) && guard < 4) {
                newEnd = newEnd.plusYears(1);
                guard++;
            }
            state.put("start_date", newStart == null ? null : newStart.toString());
            state.put("end_date", newEnd == null ? null : newEnd.toString());
        }
    }

    private void searchSpots(Map<String, Object> state) {
        emitStage(state, "检索景点知识库");
        String destination = str(state.get("destination"));
        if (destination.isBlank()) {
            return;
        }
        String style = str(state.get("travel_style"));
        String ragQuery = destination + " 热门景点 必去 " + style;
        List<String> cities = splitCities(destination);
        try {
            Map<String, Map<String, Object>> uniqueSpots = new LinkedHashMap<>();
            for (String city : cities) {
                List<Map<String, Object>> citySpots = findSpotsForCity(city, style);
                for (Map<String, Object> spot : citySpots) {
                    uniqueSpots.putIfAbsent(spotKey(spot), spot);
                }
            }
            List<Map<String, Object>> spots = new ArrayList<>(uniqueSpots.values());
            String poiSource = "none";
            if (!spots.isEmpty()) {
                boolean hasAmap = spots.stream().anyMatch(spot ->
                        "amap".equals(spot.get("source")) || stringList(spot.get("tags")).contains("高德POI"));
                poiSource = hasAmap ? "amap" : "knowledge_base";
            }
            if (spots.isEmpty()) {
                log.warn("no spots found for destination={} cities={}", destination, cities);
            }
            state.put("retrieved_spots", spots);

            Map<String, Map<String, Object>> uniqueGuides = new LinkedHashMap<>();
            for (String city : cities) {
                try {
                    for (Map<String, Object> guide : ragService.searchGuides(
                            city + " 攻略 注意事项", 3, city)) {
                        uniqueGuides.putIfAbsent(guideKey(guide), guide);
                    }
                } catch (Exception exception) {
                    log.warn("guide search failed for {}: {}", city, exception.getClass().getSimpleName());
                }
            }
            List<Map<String, Object>> guides = new ArrayList<>(uniqueGuides.values());
            state.put("retrieved_guides", guides);

            List<Map<String, Object>> traceSpots = new ArrayList<>();
            for (Map<String, Object> spot : spots.subList(0, Math.min(8, spots.size()))) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", String.valueOf(spot.get("id")));
                item.put("name", spot.get("name"));
                item.put("category", spot.get("category"));
                item.put("rating", spot.get("rating"));
                item.put("relevance_score", spot.get("relevance_score"));
                Object source = spot.get("source");
                if (source == null) {
                    source = stringList(spot.get("tags")).contains("高德POI") ? "amap" : "knowledge_base";
                }
                item.put("source", source);
                traceSpots.add(item);
            }
            List<Map<String, Object>> traceGuides = new ArrayList<>();
            for (Map<String, Object> guide : guides.subList(0, Math.min(3, guides.size()))) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("title", guide.get("title"));
                item.put("source", guide.get("source"));
                item.put("snippet", substring(str(guide.get("content")), 160));
                traceGuides.add(item);
            }
            Map<String, Object> trace = new LinkedHashMap<>();
            trace.put("query", ragQuery);
            trace.put("city", destination);
            trace.put("store", ragService.storeName());
            trace.put("embedding", ragService.embeddingName());
            trace.put("embedding_model", ragService.embeddingModel());
            trace.put("poi_source", poiSource);
            trace.put("spot_count", spots.size());
            trace.put("spots", traceSpots);
            trace.put("guide_count", guides.size());
            trace.put("guides", traceGuides);
            state.put("rag_trace", trace);
        } catch (Exception exception) {
            state.put("error", exception.getMessage());
        }
    }

    private List<Map<String, Object>> findSpotsForCity(String city, String style) {
        String ragQuery = city + " 热门景点 必去 " + style;
        List<Map<String, Object>> spots = List.of();
        try {
            spots = ragService.searchSpots(ragQuery, 20, city, null);
        } catch (Exception exception) {
            log.warn("vector search failed for {}: {}", city, exception.getClass().getSimpleName());
        }
        if (!spots.isEmpty()) {
            return spots;
        }

        List<Map<String, Object>> dbSpots = spotRepository.search(city, null, null, 50, 0);
        if (!dbSpots.isEmpty()) {
            try {
                ragService.addSpots(dbSpots);
                spots = ragService.searchSpots(ragQuery, 20, city, null);
            } catch (Exception exception) {
                log.warn("write-back to vector store failed for {}: {}", city,
                        exception.getClass().getSimpleName());
            }
            return spots.isEmpty() ? dbSpots : spots;
        }

        List<Map<String, Object>> external = amapService.search(city);
        if (external.isEmpty()) {
            return List.of();
        }
        spotRepository.upsert(external);
        List<Map<String, Object>> saved = spotRepository.search(city, null, null, 50, 0);
        if (saved.isEmpty()) {
            return external;
        }
        try {
            ragService.addSpots(saved);
            spots = ragService.searchSpots(ragQuery, 20, city, null);
        } catch (Exception exception) {
            log.warn("write-back of Amap spots failed for {}: {}", city,
                    exception.getClass().getSimpleName());
        }
        return spots.isEmpty() ? saved : spots;
    }

    private static List<String> splitCities(String destination) {
        List<String> cities = new ArrayList<>();
        for (String part : CITY_SEPARATOR.split(destination)) {
            String city = RagService.normalizeCity(part);
            if (city != null && !city.isBlank() && !cities.contains(city)) {
                cities.add(city);
            }
        }
        if (cities.isEmpty()) {
            String city = RagService.normalizeCity(destination);
            if (city != null && !city.isBlank()) {
                cities.add(city);
            }
        }
        return cities;
    }

    private static String spotKey(Map<String, Object> spot) {
        String id = str(spot.get("id"));
        return id.isBlank() ? str(spot.get("city")) + "|" + str(spot.get("name")) : id;
    }

    private static String guideKey(Map<String, Object> guide) {
        String id = str(guide.get("id"));
        return id.isBlank() ? str(guide.get("title")) : id;
    }

    private void fetchWeather(Map<String, Object> state) {
        emitStage(state, "查询目的地天气");
        String destination = str(state.get("destination"));
        if (destination.isBlank()) {
            return;
        }
        try {
            List<String> cities = splitCities(destination);
            String weatherCity = cities.isEmpty() ? destination : cities.get(0);
            Map<String, Object> weather = weatherService.getWeather(weatherCity,
                    str(state.get("start_date")), str(state.get("end_date")));
            if (weather != null) {
                weather.put("city", destination);
                if (cities.size() > 1) {
                    weather.put("weather_city", weatherCity);
                    String tips = str(weather.get("tips"));
                    weather.put("tips", (tips.isBlank() ? "" : tips + " ")
                            + "多城市行程，天气数据以" + weatherCity + "为准。");
                }
            }
            state.put("weather_info", weather);
        } catch (Exception exception) {
            state.put("weather_info", null);
        }
    }

    private void generateItinerary(Map<String, Object> state, Consumer<String> onToken) {
        emitStage(state, "生成每日行程");
        List<Map<String, Object>> spots = asListOfMaps(state.get("retrieved_spots"));
        if (spots.isEmpty()) {
            state.put("response", "抱歉，暂时没有找到 " + defaultIfBlank(str(state.get("destination")), "该目的地")
                    + " 的景点数据，可以换一个城市试试，例如东京、京都、大阪、三亚、丽江、大理、曼谷。");
            return;
        }
        String style = str(state.get("travel_style"));
        Map<String, Object> plan = plannerService.buildStructuredPlan(state, spots, asMap(state.get("weather_info")));
        String prompt = "你是一个专业的旅行规划师。根据以下信息，为用户规划最佳行程：\n\n"
                + "目的地: " + state.get("destination") + "\n"
                + "出发日期: " + state.get("start_date") + "\n"
                + "结束日期: " + state.get("end_date") + "\n"
                + "预算: " + state.get("budget") + " 元\n"
                + "人数: " + state.get("travelers") + " 人\n"
                + "旅行风格: " + style + "\n\n"
                + "热门景点（已按评分排序）:\n" + Json.write(spots.subList(0, Math.min(15, spots.size()))) + "\n\n"
                + "旅行攻略参考（来自 RAG 知识库）:\n" + Json.write(limit(asListOfMaps(state.get("retrieved_guides")), 3)) + "\n\n"
                + "天气预报:\n" + Json.write(state.get("weather_info")) + "\n\n"
                + "请生成一份详细的多日行程规划，包含：\n"
                + "1. 每日主题\n2. 具体景点安排（含时间建议）\n3. 交通方式推荐\n4. 餐饮建议\n5. 注意事项\n\n"
                + "行程应考虑：\n"
                + "- 景点之间的距离（同一区域集中安排）\n"
                + "- 合理的时间分配（避免过度紧凑）\n"
                + "- 开放时间限制\n"
                + "- 用户偏好（" + style + " 风格）\n"
                + "- 攻略中的交通、预约、注意事项；攻略未提及的信息不要编造\n\n"
                + "返回格式：Markdown 文档";

        String text = "";
        if (onToken == null) {
            try {
                text = llmService.generate(prompt);
            } catch (Exception exception) {
                log.warn("itinerary text generation failed: {}", exception.getClass().getSimpleName());
            }
        } else {
            StringBuilder streamed = new StringBuilder();
            AtomicBoolean gotToken = new AtomicBoolean(false);
            try {
                llmService.generateStream(prompt)
                        .doOnNext(chunk -> {
                            if (chunk != null && !chunk.isEmpty()) {
                                gotToken.set(true);
                                streamed.append(chunk);
                                emitStreamChunk(onToken, chunk);
                            }
                        })
                        .blockLast();
            } catch (Exception exception) {
                log.warn("itinerary streaming failed: {}", exception.getClass().getSimpleName());
            }
            text = streamed.toString();
            if (text.isBlank()) {
                try {
                    text = llmService.generate(prompt);
                    if (text != null && !text.isBlank()) {
                        emitStreamChunk(onToken, text);
                    }
                } catch (Exception exception) {
                    log.warn("itinerary text generation failed: {}", exception.getClass().getSimpleName());
                }
            }
        }
        if (text == null || text.isBlank()) {
            text = planToMarkdown(plan);
        }
        Map<String, Object> draft = new LinkedHashMap<>();
        draft.put("content", text);
        draft.put("spots_used", planDaysSpots(plan).stream().limit(10).map(spot -> str(spot.get("id"))).toList());
        draft.put("plan", plan);
        state.put("draft_itinerary", draft);
        state.put("response", text);
    }

    private void optimizeRoute(Map<String, Object> state) {
        emitStage(state, "优化游览路线");
        Map<String, Object> draft = asMap(state.get("draft_itinerary"));
        Map<String, Object> plan = asMap(draft.get("plan"));
        if (plan.isEmpty()) {
            return;
        }
        try {
            double totalDistance = 0;
            for (Object dayObject : asList(plan.get("days"))) {
                Map<String, Object> day = asMap(dayObject);
                List<Map<String, Object>> spots = asListOfMaps(day.get("spots"));
                if (spots.size() < 2) {
                    Map<String, Object> route = new LinkedHashMap<>();
                    route.put("total_distance_km", 0);
                    route.put("estimated_time_minutes", spots.stream()
                            .mapToInt(spot -> TimeUtil.toInt(spot.get("duration_minutes"), 120)).sum());
                    route.put("segments", List.of());
                    day.put("route", route);
                    continue;
                }
                List<Map<String, Object>> payload = new ArrayList<>();
                for (Map<String, Object> spot : spots) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", spot.get("id"));
                    item.put("lat", spot.get("latitude"));
                    item.put("lng", spot.get("longitude"));
                    item.put("duration", spot.getOrDefault("duration_minutes", 120));
                    payload.add(item);
                }
                Map<String, Object> optimized = routeService.optimize(payload, true);
                totalDistance += num(optimized.get("total_distance_km"));
                Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
                for (Map<String, Object> spot : spots) byId.put(str(spot.get("id")), spot);
                for (Object segmentObject : asList(optimized.get("segments"))) {
                    Map<String, Object> segment = asMap(segmentObject);
                    Map<String, Object> source = byId.get(str(segment.get("from")));
                    if (source != null && str(source.get("transport_to_next")).isBlank()) {
                        source.put("transport_to_next", "约 " + segment.get("distance_km") + " km / "
                                + segment.get("estimated_time_min") + " 分钟");
                    }
                }
                Map<String, Object> route = new LinkedHashMap<>();
                route.put("total_distance_km", optimized.get("total_distance_km"));
                route.put("estimated_time_minutes", optimized.get("estimated_time_minutes"));
                route.put("segments", optimized.get("segments"));
                day.put("route", route);
            }
            plan.put("total_distance_km", round(totalDistance, 2));
            state.put("optimized_itinerary", plan);
            state.put("draft_itinerary", draft);
        } catch (Exception exception) {
            log.warn("route optimization failed: {}", exception.getClass().getSimpleName());
        }
    }

    private void generateResponse(Map<String, Object> state) {
        emitStage(state, "整理最终回复");
        if (Boolean.TRUE.equals(state.get("recommendation_mode"))) {
            if (asList(state.get("suggested_actions")).isEmpty()) {
                state.put("suggested_actions", List.of("换个目的地看看", "补充预算和偏好", "直接排行程"));
            }
            return;
        }
        Object error = state.get("error");
        if (error != null && state.get("response") == null) {
            state.put("response", "抱歉，规划过程中遇到了一些问题：" + error + "。请稍后重试。");
            return;
        }
        if (str(state.get("destination")).isBlank() && state.get("response") == null) {
            state.put("response", "我还没确定你想去哪儿。可以先告诉我 **预算、人数、心情，或者想看海/古城/美食/自然风光**，"
                    + "我先给你推荐几个合适的方向，再排详细行程。");
            state.put("suggested_actions", List.of("1人 2000元 想放松", "想看海 3天", "古城慢生活"));
            return;
        }
        if ("chitchat".equals(state.get("intent")) && state.get("response") == null) {
            state.put("response", "你好，我是 TravelAI 旅行智脑 🧳\n\n"
                    + "告诉我目的地、日期、人数和预算，我就能帮你生成一份完整的行程，"
                    + "例如：「我想去日本东京，4 月份，5 天，2 人，预算 2 万」。");
            state.put("suggested_actions", List.of("东京 5 日游", "三亚亲子游", "丽江大理自由行"));
            return;
        }
        if (state.get("response") == null) {
            Map<String, Object> plan = asMap(asMap(state.get("draft_itinerary")).get("plan"));
            state.put("response", plan.isEmpty() ? "已经为您准备好了旅行规划，请查看！" : planToMarkdown(plan));
        }
        state.put("suggested_actions", List.of(
                "修改行程安排", "调整预算范围", "查看机票预订",
                "查看酒店推荐", "导出行程PDF", "分享给好友"));
    }

    private String detectIntent(String message) {
        Matcher travel = TRAVEL.matcher(message);
        Matcher duration = DURATION.matcher(message);
        Matcher dateRange = DATE_RANGE.matcher(message);
        if (travel.find() && (duration.find() || dateRange.find())) {
            return "trip_plan";
        }
        List<Object[]> keywords = List.of(
                new Object[]{"weather_query", List.of("天气", "下雨", "气温", "温度")},
                new Object[]{"booking_query", List.of("机票", "航班", "酒店", "预订", "订票")},
                new Object[]{"trip_plan", List.of("规划", "行程", "安排", "几天", "旅行", "旅游", "度假", "去", "玩")},
                new Object[]{"budget_query", List.of("预算", "花费", "多少钱", "费用")},
                new Object[]{"tips_query", List.of("攻略", "注意事项", "签证", "电话卡", "交通卡")},
                new Object[]{"modify_trip", List.of("修改", "调整", "换一个", "增加", "删除", "改成")},
                new Object[]{"spot_query", List.of("景点", "推荐", "好玩", "必去")}
        );
        for (Object[] item : keywords) {
            @SuppressWarnings("unchecked")
            List<String> words = (List<String>) item[1];
            int hits = 0;
            for (String word : words) if (message.contains(word)) hits++;
            if (hits > 0) {
                return (String) item[0];
            }
        }
        return "chitchat";
    }

    private double confidence(String intent) {
        return "trip_plan".equals(intent) ? 0.85 : ("chitchat".equals(intent) ? 0.5 : 0.65);
    }

    public String planToMarkdown(Map<String, Object> plan) {
        StringBuilder output = new StringBuilder();
        output.append("# ").append(plan.get("title")).append("\n\n")
                .append("📍 目的地：").append(plan.get("destination")).append("\n")
                .append("📅 日期：").append(plan.get("start_date")).append(" ~ ").append(plan.get("end_date")).append("\n")
                .append("👥 人数：").append(plan.get("travelers")).append(" 人 ｜ 💰 预算：")
                .append(plan.get("budget")).append(" 元\n\n");
        for (Object dayObject : asList(plan.get("days"))) {
            Map<String, Object> day = asMap(dayObject);
            Map<String, Object> weather = asMap(day.get("weather_info"));
            String weatherText = weather.isEmpty() ? "" : "（" + str(weather.get("icon")) + str(weather.get("weather"))
                    + " " + weather.get("temp_low") + "~" + weather.get("temp_high") + "°C）";
            output.append("## Day ").append(day.get("day_number")).append(" · ").append(day.get("date"))
                    .append(" ").append(weatherText).append("\n")
                    .append("**主题：** ").append(day.get("theme")).append("\n\n");
            List<Map<String, Object>> spots = asListOfMaps(day.get("spots"));
            if (spots.isEmpty()) {
                output.append("- 自由活动，推荐老城区漫步与当地美食\n");
            }
            for (Map<String, Object> spot : spots) {
                output.append("- **").append(spot.get("start_time")).append("-").append(spot.get("end_time"))
                        .append("** ").append(spot.get("name"))
                        .append("（").append(str(spot.get("category"))).append("，约 ")
                        .append(spot.get("duration_minutes")).append(" 分钟）\n");
                if (!str(spot.get("transport_to_next")).isBlank()) {
                    output.append("  - 🚕 前往下一站：").append(spot.get("transport_to_next")).append("\n");
                }
            }
            output.append("\n**今日小结：** ").append(day.get("summary")).append("\n\n");
        }
        List<Object> tips = asList(plan.get("tips"));
        if (!tips.isEmpty()) {
            output.append("## 温馨提示\n");
            for (Object tip : tips) output.append("- ").append(tip).append("\n");
        }
        return output.toString();
    }

    private static List<Map<String, Object>> planDaysSpots(Map<String, Object> plan) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object dayObject : asList(plan.get("days"))) {
            result.addAll(asListOfMaps(asMap(dayObject).get("spots")));
        }
        return result;
    }

    private static List<Map<String, Object>> limit(List<Map<String, Object>> list, int size) {
        return list.size() > size ? list.subList(0, size) : list;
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

    private static double round(double value, int scale) {
        double factor = Math.pow(10, scale);
        return Math.round(value * factor) / factor;
    }

    private static void emitStreamChunk(Consumer<String> onToken, String chunk) {
        if (onToken == null || chunk == null || chunk.isEmpty()) {
            return;
        }
        if (chunk.length() <= 24) {
            onToken.accept(chunk);
            return;
        }
        for (int start = 0; start < chunk.length(); start += 24) {
            onToken.accept(chunk.substring(start, Math.min(chunk.length(), start + 24)));
            try {
                Thread.sleep(12);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void emitStage(Map<String, Object> state, String stage) {
        Object callback = state.get("_on_stage");
        if (callback instanceof Consumer<?>) {
            ((Consumer<String>) callback).accept(stage);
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

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asListOfMaps(Object value) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    result.add((Map<String, Object>) map);
                }
            }
        }
        return result;
    }

    private static String cleanCity(Object value) {
        String text = str(value);
        if (text.isBlank() || "null".equalsIgnoreCase(text)) {
            return "";
        }
        String city = RagService.normalizeCity(text);
        return city == null ? "" : city;
    }

    private static List<String> stringList(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        if (value == null) return List.of();
        return List.of(String.valueOf(value));
    }
}
