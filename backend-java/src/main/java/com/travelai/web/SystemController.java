package com.travelai.web;

import com.travelai.service.LlmService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class SystemController {

    private final LlmService llmService;

    public SystemController(LlmService llmService) {
        this.llmService = llmService;
    }

    @GetMapping("/")
    public Map<String, Object> root() {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("name", "TravelAI");
        response.put("version", "1.0.0");
        response.put("docs", "/docs");
        response.put("llm_mode", llmService.providerName());
        return response;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", "ok");
        response.put("llm_mode", llmService.providerName());
        response.put("database", "sqlite");
        return response;
    }
}
