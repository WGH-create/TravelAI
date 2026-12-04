package com.travelai.service;

import com.travelai.db.TimeUtil;
import com.travelai.repo.TripRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class TripService {

    private static final Map<String, String> STYLE_LABELS = Map.ofEntries(
            Map.entry("relaxed", "休闲度假"),
            Map.entry("adventurous", "探险挑战"),
            Map.entry("cultural", "文化探索"),
            Map.entry("family", "亲子游"),
            Map.entry("romantic", "蜜月情侣"),
            Map.entry("business", "商务旅行"),
            Map.entry("foodie", "美食之旅"),
            Map.entry("photography", "摄影采风")
    );

    private final TripRepository tripRepository;
    private final AgentService agentService;

    public TripService(TripRepository tripRepository, AgentService agentService) {
        this.tripRepository = tripRepository;
        this.agentService = agentService;
    }

    public Map<String, Object> list(String userId, String status, int limit, int offset) {
        return tripRepository.list(userId, status, limit, offset);
    }

    public Map<String, Object> get(String userId, String tripId) {
        return tripRepository.get(userId, tripId);
    }

    public Map<String, Object> create(String userId, Map<String, Object> payload) {
        LocalDate start = TimeUtil.toDate(payload.get("start_date"));
        LocalDate end = TimeUtil.toDate(payload.get("end_date"));
        if (start != null && end != null && end.isBefore(start)) {
            LocalDate swap = start;
            start = end;
            end = swap;
        }
        payload.put("start_date", start == null ? null : start.toString());
        payload.put("end_date", end == null ? null : end.toString());
        return tripRepository.create(userId, payload);
    }

    public Map<String, Object> update(String userId, String tripId, Map<String, Object> changes) {
        Map<String, Object> trip = tripRepository.get(userId, tripId);
        if (trip == null) {
            return null;
        }
        if (changes.containsKey("start_date") && changes.containsKey("end_date")) {
            LocalDate start = TimeUtil.toDate(changes.get("start_date"));
            LocalDate end = TimeUtil.toDate(changes.get("end_date"));
            if (start != null && end != null && end.isBefore(start)) {
                changes.put("start_date", end.toString());
                changes.put("end_date", start.toString());
            }
        }
        tripRepository.update(userId, tripId, changes);
        return tripRepository.get(userId, tripId);
    }

    public boolean delete(String userId, String tripId) {
        return tripRepository.delete(userId, tripId);
    }

    public Map<String, Object> generatePlan(String userId, String tripId, String extraRequirements) {
        Map<String, Object> trip = tripRepository.get(userId, tripId);
        if (trip == null) {
            return null;
        }
        String style = String.valueOf(asMap(trip.get("requirements")).getOrDefault("travel_style", "relaxed"));
        String styleLabel = STYLE_LABELS.getOrDefault(style, style);
        String message = "我想去" + trip.get("destination") + "，" + trip.get("start_date") + " 到 "
                + trip.get("end_date") + "，" + trip.get("travelers") + " 人，预算 " + trip.get("budget")
                + " 元，" + styleLabel + "风格。";
        if (extraRequirements != null && !extraRequirements.isBlank()) {
            message += " 补充要求：" + extraRequirements;
        }
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("destination", trip.get("destination"));
        context.put("start_date", trip.get("start_date"));
        context.put("end_date", trip.get("end_date"));
        context.put("budget", trip.get("budget"));
        context.put("travelers", trip.get("travelers"));

        Map<String, Object> result = agentService.run(userId, message, context);
        Map<String, Object> plan = asMap(result.get("plan"));
        if (!plan.isEmpty()) {
            tripRepository.updateGeneratedPlan(userId, tripId, plan, String.valueOf(plan.getOrDefault("title", "")));
            tripRepository.persistPlan(tripId, plan);
        }
        Map<String, Object> outcome = new LinkedHashMap<>();
        outcome.put("trip", tripRepository.get(userId, tripId));
        outcome.put("result", result);
        return outcome;
    }

    public Map<String, Object> importPlan(String userId, Map<String, Object> plan) {
        if (plan == null || plan.isEmpty()) {
            return null;
        }
        LocalDate start = TimeUtil.toDate(plan.get("start_date"));
        LocalDate end = TimeUtil.toDate(plan.get("end_date"));
        if (start == null) start = LocalDate.now();
        if (end == null) end = start;

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", plan.getOrDefault("title", plan.getOrDefault("destination", "我的") + " 行程"));
        payload.put("destination", plan.getOrDefault("destination", "目的地"));
        payload.put("start_date", start.toString());
        payload.put("end_date", end.toString());
        payload.put("budget", plan.getOrDefault("budget", 0));
        payload.put("travelers", plan.getOrDefault("travelers", 1));
        Map<String, Object> requirements = new LinkedHashMap<>();
        requirements.put("source", "agent");
        requirements.put("travel_style", plan.getOrDefault("travel_style", "relaxed"));
        payload.put("requirements", requirements);
        Map<String, Object> trip = tripRepository.create(userId, payload);
        String tripId = String.valueOf(trip.get("id"));
        tripRepository.updateGeneratedPlan(userId, tripId, plan, String.valueOf(plan.getOrDefault("title", "")));
        tripRepository.persistPlan(tripId, plan);
        return tripRepository.get(userId, tripId);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> ? (Map<String, Object>) value : new LinkedHashMap<>();
    }
}
