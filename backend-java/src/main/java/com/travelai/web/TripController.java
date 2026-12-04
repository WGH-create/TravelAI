package com.travelai.web;

import com.travelai.service.TripService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/trips")
public class TripController {

    private final TripService tripService;

    public TripController(TripService tripService) {
        this.tripService = tripService;
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam(required = false) String status,
                                    @RequestParam(defaultValue = "20") int limit,
                                    @RequestParam(defaultValue = "0") int offset,
                                    Authentication authentication) {
        return tripService.list(authentication.getName(), status,
                Math.max(1, Math.min(limit, 100)), Math.max(0, offset));
    }

    @PostMapping(consumes = "application/json")
    public ResponseEntity<Map<String, Object>> create(@RequestBody Map<String, Object> payload,
                                                      Authentication authentication) {
        validateTrip(payload);
        return ResponseEntity.status(HttpStatus.CREATED).body(tripService.create(authentication.getName(), payload));
    }

    @PostMapping(value = "/import", consumes = "application/json")
    public ResponseEntity<Map<String, Object>> importPlan(@RequestBody Map<String, Object> payload,
                                                          Authentication authentication) {
        Map<String, Object> plan = payload.get("plan") instanceof Map<?, ?> map
                ? castMap(map) : new LinkedHashMap<>();
        Map<String, Object> trip = tripService.importPlan(authentication.getName(), plan);
        if (trip == null) {
            throw new ApiException(400, "计划内容为空，无法导入");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(trip);
    }

    @GetMapping("/{tripId}")
    public Map<String, Object> get(@PathVariable String tripId, Authentication authentication) {
        Map<String, Object> trip = tripService.get(authentication.getName(), tripId);
        if (trip == null) {
            throw new ApiException(404, "行程不存在");
        }
        return trip;
    }

    @PatchMapping("/{tripId}")
    public Map<String, Object> update(@PathVariable String tripId, @RequestBody Map<String, Object> payload,
                                      Authentication authentication) {
        Map<String, Object> trip = tripService.update(authentication.getName(), tripId, payload);
        if (trip == null) {
            throw new ApiException(404, "行程不存在");
        }
        return trip;
    }

    @DeleteMapping("/{tripId}")
    public Map<String, Object> delete(@PathVariable String tripId, Authentication authentication) {
        if (!tripService.delete(authentication.getName(), tripId)) {
            throw new ApiException(404, "行程不存在");
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("message", "行程已删除");
        return response;
    }

    @PostMapping("/{tripId}/generate")
    public Map<String, Object> generate(@PathVariable String tripId,
                                        @RequestBody(required = false) Map<String, Object> payload,
                                        Authentication authentication) {
        String extra = payload == null ? null : str(payload.get("extra_requirements"));
        Map<String, Object> outcome = tripService.generatePlan(authentication.getName(), tripId, extra);
        if (outcome == null) {
            throw new ApiException(404, "行程不存在");
        }
        Map<String, Object> result = castMap(outcome.get("result"));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("trip", outcome.get("trip"));
        response.put("message", result.getOrDefault("response", "行程已生成"));
        response.put("suggested_actions", result.getOrDefault("suggested_actions", List.of()));
        return response;
    }

    @GetMapping("/{tripId}/days")
    public Object days(@PathVariable String tripId, Authentication authentication) {
        Map<String, Object> trip = tripService.get(authentication.getName(), tripId);
        if (trip == null) {
            throw new ApiException(404, "行程不存在");
        }
        return trip.getOrDefault("days", List.of());
    }

    private static void validateTrip(Map<String, Object> payload) {
        String title = str(payload.get("title"));
        String destination = str(payload.get("destination"));
        if (title.isBlank() || destination.isBlank()) {
            throw new ApiException(400, "标题和目的地不能为空");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) {
        return value instanceof Map<?, ?> ? (Map<String, Object>) value : new LinkedHashMap<>();
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
