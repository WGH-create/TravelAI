package com.travelai.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelai.db.Json;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class EmbeddingService {

    private static final Pattern WORD = Pattern.compile("[a-z0-9]+");
    private final Environment environment;
    private final HttpClient httpClient;
    private final ObjectMapper mapper = new ObjectMapper();
    private final boolean online;
    private final String apiKey;
    private final String baseUrl;
    private final String model;
    private final int dimension;
    private volatile boolean onlineFailed;

    public EmbeddingService(Environment environment) {
        this.environment = environment;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        String provider = environment.getProperty("EMBEDDING_PROVIDER", "auto").toLowerCase();
        String qwenKey = environment.getProperty("QWEN_API_KEY", "");
        String openaiKey = environment.getProperty("OPENAI_API_KEY", "");
        this.model = environment.getProperty("EMBEDDING_MODEL", "text-embedding-v4");
        this.dimension = Integer.parseInt(environment.getProperty("EMBEDDING_DIMENSION", "1024"));
        if ((provider.equals("qwen") || provider.equals("auto")) && qwenKey != null && !qwenKey.isBlank()) {
            this.apiKey = qwenKey;
            this.baseUrl = environment.getProperty("QWEN_BASE_URL", "https://dashscope.aliyuncs.com/compatible-mode/v1");
            this.online = true;
        } else if ((provider.equals("openai") || provider.equals("auto")) && openaiKey != null && !openaiKey.isBlank()) {
            this.apiKey = openaiKey;
            this.baseUrl = environment.getProperty("OPENAI_BASE_URL", "https://api.openai.com/v1");
            this.online = true;
        } else {
            this.apiKey = "";
            this.baseUrl = "";
            this.online = false;
        }
    }

    public String displayName() {
        return online && !onlineFailed ? "OpenAIEmbeddings" : "HashingEmbeddings";
    }

    public String displayModel() {
        return online && !onlineFailed ? model : "hashing-" + dimension;
    }

    public List<List<Double>> embed(List<String> texts) {
        if (texts.isEmpty()) {
            return List.of();
        }
        if (online && !onlineFailed) {
            try {
                return embedOnline(texts);
            } catch (Exception exception) {
                onlineFailed = true;
            }
        }
        List<List<Double>> vectors = new ArrayList<>();
        for (String text : texts) {
            vectors.add(hashEmbed(text));
        }
        return vectors;
    }

    public List<Double> embedOne(String text) {
        return embed(List.of(text)).get(0);
    }

    private List<List<Double>> embedOnline(List<String> texts) throws Exception {
        List<List<Double>> result = new ArrayList<>();
        for (int start = 0; start < texts.size(); start += 8) {
            List<String> batch = texts.subList(start, Math.min(start + 8, texts.size()));
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", model);
            payload.put("input", batch);
            String body = mapper.writeValueAsString(payload);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(trimSlash(baseUrl) + "/embeddings"))
                    .timeout(Duration.ofSeconds(30))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("embedding HTTP " + response.statusCode());
            }
            JsonNode data = mapper.readTree(response.body()).path("data");
            for (JsonNode item : data) {
                JsonNode embedding = item.path("embedding");
                List<Double> vector = new ArrayList<>();
                for (JsonNode value : embedding) {
                    vector.add(value.asDouble());
                }
                result.add(vector);
            }
        }
        if (result.size() != texts.size()) {
            throw new IllegalStateException("embedding response size mismatch");
        }
        return result;
    }

    private List<Double> hashEmbed(String text) {
        String lower = text == null ? "" : text.toLowerCase();
        List<String> tokens = new ArrayList<>();
        Matcher matcher = WORD.matcher(lower);
        while (matcher.find()) {
            tokens.add(matcher.group());
        }
        List<String> chinese = new ArrayList<>();
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if (ch >= '\u4e00' && ch <= '\u9fa5') {
                chinese.add(String.valueOf(ch));
            }
        }
        tokens.addAll(chinese);
        for (int i = 0; i + 1 < chinese.size(); i++) {
            tokens.add(chinese.get(i) + chinese.get(i + 1));
        }

        double[] vector = new double[dimension];
        for (String token : tokens) {
            byte[] digest = md5(token);
            int index = ((digest[0] & 0xff) | ((digest[1] & 0xff) << 8)
                    | ((digest[2] & 0xff) << 16) | ((digest[3] & 0xff) << 24));
            index = Math.floorMod(index, dimension);
            double sign = ((digest[4] & 1) == 0) ? 1.0 : -1.0;
            vector[index] += sign;
        }
        double norm = 0;
        for (double value : vector) {
            norm += value * value;
        }
        norm = Math.sqrt(norm);
        List<Double> result = new ArrayList<>();
        for (double value : vector) {
            result.add(norm == 0 ? 0.0 : value / norm);
        }
        return result;
    }

    private static byte[] md5(String text) {
        try {
            return MessageDigest.getInstance("MD5").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String trimSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
