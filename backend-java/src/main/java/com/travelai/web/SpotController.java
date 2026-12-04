package com.travelai.web;

import com.travelai.repo.SpotRepository;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/spots")
public class SpotController {

    private final SpotRepository spotRepository;

    public SpotController(SpotRepository spotRepository) {
        this.spotRepository = spotRepository;
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(required = false) String city,
                                          @RequestParam(required = false) String category,
                                          @RequestParam(required = false) String keyword,
                                          @RequestParam(defaultValue = "20") int limit,
                                          @RequestParam(defaultValue = "0") int offset) {
        return spotRepository.search(city, category, keyword,
                Math.max(1, Math.min(limit, 100)), Math.max(0, offset));
    }

    @GetMapping("/cities")
    public List<Map<String, Object>> cities() {
        return spotRepository.getCities();
    }

    @GetMapping("/recommend")
    public List<Map<String, Object>> recommend(@RequestParam String city,
                                               @RequestParam(defaultValue = "relaxed") String style,
                                               @RequestParam(defaultValue = "10") int limit) {
        return spotRepository.getRecommendations(city, style, Math.max(1, Math.min(limit, 50)));
    }

    @GetMapping("/{spotId}")
    public Map<String, Object> detail(@PathVariable String spotId) {
        Map<String, Object> spot = spotRepository.findById(spotId);
        if (spot == null) {
            throw new ApiException(404, "景点不存在");
        }
        return spot;
    }
}
