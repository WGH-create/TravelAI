package com.travelai.service;

import com.travelai.db.Json;
import com.travelai.config.AppPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class VectorStore {

    public record DocScore(String content, Map<String, Object> metadata, double distance) {
    }

    private final String collectionName;
    private final Path filePath;
    private final EmbeddingService embeddings;
    private List<Map<String, Object>> items;

    public VectorStore(String collectionName, AppPaths paths, EmbeddingService embeddings) {
        this.collectionName = collectionName;
        this.embeddings = embeddings;
        this.filePath = paths.vectorDir().resolve(collectionName + ".json");
        this.items = load();
    }

    public synchronized int count() {
        return items.size();
    }

    public synchronized List<String> addDocuments(List<Map<String, Object>> documents) {
        if (documents.isEmpty()) {
            return List.of();
        }
        List<String> contents = documents.stream().map(doc -> String.valueOf(doc.getOrDefault("content", ""))).toList();
        List<List<Double>> vectors = embeddings.embed(contents);
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < documents.size(); i++) {
            Map<String, Object> document = documents.get(i);
            Map<String, Object> metadata = asMap(document.get("metadata"));
            String id = String.valueOf(metadata.getOrDefault("id", collectionName + "-" + items.size()));
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("id", id);
            payload.put("content", document.getOrDefault("content", ""));
            payload.put("metadata", metadata);
            payload.put("embedding", vectors.get(i));
            items.removeIf(item -> Objects.equals(String.valueOf(item.get("id")), id));
            items.add(payload);
            ids.add(id);
        }
        save();
        return ids;
    }

    public synchronized List<DocScore> similaritySearch(String query, int k, Map<String, Object> filter) {
        List<Double> queryVector = embeddings.embedOne(query);
        List<DocScore> scored = new ArrayList<>();
        for (Map<String, Object> item : items) {
            Map<String, Object> metadata = asMap(item.get("metadata"));
            if (!matches(metadata, filter)) {
                continue;
            }
            double similarity = cosine(queryVector, asDoubleList(item.get("embedding")));
            scored.add(new DocScore(
                    String.valueOf(item.getOrDefault("content", "")),
                    metadata,
                    1.0 - similarity));
        }
        scored.sort((left, right) -> Double.compare(left.distance(), right.distance()));
        return scored.size() > k ? scored.subList(0, k) : scored;
    }

    private boolean matches(Map<String, Object> metadata, Map<String, Object> filter) {
        if (filter == null || filter.isEmpty()) {
            return true;
        }
        for (Map.Entry<String, Object> entry : filter.entrySet()) {
            Object expected = entry.getValue();
            if (expected == null || String.valueOf(expected).isBlank()) {
                continue;
            }
            Object actual = metadata.get(entry.getKey());
            if (actual == null || !String.valueOf(actual).equals(String.valueOf(expected))) {
                return false;
            }
        }
        return true;
    }

    private static double cosine(List<Double> left, List<Double> right) {
        if (left.isEmpty() || right.isEmpty()) {
            return 0.0;
        }
        double dot = 0;
        double normLeft = 0;
        double normRight = 0;
        int size = Math.min(left.size(), right.size());
        for (int i = 0; i < size; i++) {
            dot += left.get(i) * right.get(i);
            normLeft += left.get(i) * left.get(i);
            normRight += right.get(i) * right.get(i);
        }
        if (normLeft == 0 || normRight == 0) {
            return 0.0;
        }
        return dot / (Math.sqrt(normLeft) * Math.sqrt(normRight));
    }

    private List<Map<String, Object>> load() {
        if (!Files.isRegularFile(filePath)) {
            return new ArrayList<>();
        }
        try {
            String text = Files.readString(filePath, StandardCharsets.UTF_8);
            List<Map<String, Object>> loaded = Json.mapList(text);
            return new ArrayList<>(loaded);
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    private void save() {
        try {
            Files.createDirectories(filePath.getParent());
            Files.writeString(filePath, Json.write(items), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> ? (Map<String, Object>) value : new LinkedHashMap<>();
    }

    private static List<Double> asDoubleList(Object value) {
        List<Double> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Number number) {
                    result.add(number.doubleValue());
                } else {
                    try {
                        result.add(Double.parseDouble(String.valueOf(item)));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        return result;
    }
}
