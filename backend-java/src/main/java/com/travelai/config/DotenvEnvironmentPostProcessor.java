package com.travelai.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Loads the existing Python backend .env file so both backends use the same
 * Qwen / Amap / JWT settings. Secrets stay on disk and are never logged.
 */
public class DotenvEnvironmentPostProcessor implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Path path : candidateFiles()) {
            if (Files.isRegularFile(path)) {
                values.putAll(read(path));
                break;
            }
        }
        if (values.isEmpty()) {
            return;
        }

        String provider = String.valueOf(values.getOrDefault("LLM_PROVIDER", "deepseek")).toLowerCase(Locale.ROOT);
        String apiKey = "";
        String baseUrl = "";
        String model = "";
        String embeddingKey = "";

        String qwenKey = str(values.get("QWEN_API_KEY"));
        String openaiKey = str(values.get("OPENAI_API_KEY"));
        String deepseekKey = str(values.get("DEEPSEEK_API_KEY"));

        if (qwenKey.isBlank() && openaiKey.isBlank() && deepseekKey.isBlank()) {
            apiKey = "not-configured";
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1";
            model = "qwen4-max";
        } else {
            switch (provider) {
                case "qwen" -> {
                    apiKey = qwenKey;
                    baseUrl = defaultIfBlank(str(values.get("QWEN_BASE_URL")), "https://dashscope.aliyuncs.com/compatible-mode/v1");
                    model = defaultIfBlank(str(values.get("QWEN_MODEL")), "qwen-max");
                }
                case "openai" -> {
                    apiKey = openaiKey;
                    baseUrl = defaultIfBlank(str(values.get("OPENAI_BASE_URL")), "https://api.openai.com/v1");
                    model = defaultIfBlank(str(values.get("OPENAI_MODEL")), "gpt-4");
                }
                case "deepseek" -> {
                    apiKey = deepseekKey;
                    baseUrl = defaultIfBlank(str(values.get("DEEPSEEK_BASE_URL")), "https://api.deepseek.com/v1");
                    model = defaultIfBlank(str(values.get("DEEPSEEK_MODEL")), "deepseek-chat");
                }
                default -> {
                    apiKey = qwenKey;
                    baseUrl = defaultIfBlank(str(values.get("QWEN_BASE_URL")), "https://dashscope.aliyuncs.com/compatible-mode/v1");
                    model = defaultIfBlank(str(values.get("QWEN_MODEL")), "qwen-max");
                }
            }
            if (apiKey.isBlank()) {
                apiKey = !qwenKey.isBlank() ? qwenKey : (!openaiKey.isBlank() ? openaiKey : deepseekKey);
                baseUrl = !qwenKey.isBlank()
                        ? defaultIfBlank(str(values.get("QWEN_BASE_URL")), "https://dashscope.aliyuncs.com/compatible-mode/v1")
                        : defaultIfBlank(str(values.get("OPENAI_BASE_URL")), "https://api.openai.com/v1");
                model = !qwenKey.isBlank()
                        ? defaultIfBlank(str(values.get("QWEN_MODEL")), "qwen-max")
                        : defaultIfBlank(str(values.get("OPENAI_MODEL")), "gpt-4");
            }
        }

        // Spring AI uses one OpenAI-compatible client for chat. Embeddings are
        // called separately by EmbeddingService, so this key only affects chat.
        values.put("AI_API_KEY", apiKey);
        values.put("AI_BASE_URL", springAiBaseUrl(baseUrl));
        values.put("AI_MODEL", model);
        values.put("AI_MOCK", String.valueOf(isMock(values)));
        // Keep .env values as defaults: command-line flags and real environment
        // variables must be able to override them (for example --AI_MOCK=true).
        environment.getPropertySources().addLast(new MapPropertySource("travelai-dotenv", values));
    }

    private static boolean isMock(Map<String, Object> values) {
        String forced = str(values.get("MOCK_LLM")).trim();
        if (!forced.isEmpty()) {
            return Boolean.parseBoolean(forced);
        }
        return str(values.get("QWEN_API_KEY")).isBlank()
                && str(values.get("OPENAI_API_KEY")).isBlank()
                && str(values.get("DEEPSEEK_API_KEY")).isBlank();
    }

    private static List<Path> candidateFiles() {
        Path cwd = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        return List.of(
                cwd.resolve("../backend/.env").normalize(),
                cwd.resolve(".env").normalize(),
                Paths.get("D:/doubao/code/demo7/travelai/backend/.env")
        );
    }

    private static Map<String, Object> read(Path path) {
        Map<String, Object> values = new LinkedHashMap<>();
        try {
            for (String raw : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                int split = line.indexOf('=');
                if (split <= 0) {
                    continue;
                }
                String key = line.substring(0, split).trim();
                String value = line.substring(split + 1).trim();
                if ((value.startsWith("\"") && value.endsWith("\""))
                        || (value.startsWith("'") && value.endsWith("'"))) {
                    value = value.substring(1, value.length() - 1);
                }
                values.put(key, value);
            }
        } catch (IOException ignored) {
            // Missing or unreadable .env is a valid local-only setup.
        }
        return values;
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /**
     * Spring AI's OpenAI client appends /v1/chat/completions itself. OpenAI-compatible
     * endpoints are commonly configured with /v1 already included, so strip one
     * trailing /v1 here to avoid /v1/v1/chat/completions (HTTP 404).
     */
    private static String springAiBaseUrl(String value) {
        String cleaned = value == null ? "" : value.trim();
        while (cleaned.endsWith("/")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        if (cleaned.endsWith("/v1")) {
            cleaned = cleaned.substring(0, cleaned.length() - 3);
        }
        return cleaned;
    }

    private static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
