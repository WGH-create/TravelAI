package com.travelai.db;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Json {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<Object>> LIST_TYPE = new TypeReference<>() {};

    private Json() {
    }

    public static Map<String, Object> map(String text) {
        if (text == null || text.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return MAPPER.readValue(text, MAP_TYPE);
        } catch (Exception ignored) {
            return new LinkedHashMap<>();
        }
    }

    public static List<Object> list(String text) {
        if (text == null || text.isBlank()) {
            return new ArrayList<>();
        }
        try {
            return MAPPER.readValue(text, LIST_TYPE);
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    public static List<Map<String, Object>> mapList(String text) {
        if (text == null || text.isBlank()) {
            return new ArrayList<>();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        try {
            JsonNode root = MAPPER.readTree(text);
            if (root.isArray()) {
                for (JsonNode node : root) {
                    result.add(MAPPER.convertValue(node, MAP_TYPE));
                }
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    public static String write(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception ignored) {
            return "{}";
        }
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }
}
