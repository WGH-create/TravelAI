package com.travelai.web;

import com.travelai.db.Json;
import com.travelai.repo.ConversationStore;
import com.travelai.service.AgentService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
@RequestMapping("/api/v1/agent")
public class AgentController {

    private final AgentService agentService;
    private final ConversationStore conversationStore;

    public AgentController(AgentService agentService, ConversationStore conversationStore) {
        this.agentService = agentService;
        this.conversationStore = conversationStore;
    }

    @PostMapping("/chat")
    public Map<String, Object> chat(@RequestBody Map<String, Object> request, Authentication authentication) {
        String message = str(request.get("message")).trim();
        if (message.isEmpty() || message.length() > 2000) {
            throw new ApiException(400, "消息长度需为 1-2000 个字符");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> context = request.get("context") instanceof Map<?, ?>
                ? (Map<String, Object>) request.get("context") : new LinkedHashMap<>();
        context.putIfAbsent("conversation", conversationStore.history(authentication.getName(), 8, 0));
        conversationStore.save(authentication.getName(), "user", message, null);
        try {
            Map<String, Object> result = agentService.run(authentication.getName(), message, context);
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("intent", result.get("intent"));
            metadata.put("destination", result.get("destination"));
            metadata.put("mood", result.get("mood"));
            metadata.put("interests", result.getOrDefault("interests", List.of()));
            metadata.put("itinerary", result.get("draft_itinerary"));
            metadata.put("weather_info", result.get("weather_info"));
            metadata.put("rag", result.get("rag"));
            metadata.put("suggested_actions", result.getOrDefault("suggested_actions", List.of()));
            conversationStore.save(authentication.getName(), "assistant",
                    str(result.get("response")), metadata);

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("message", result.getOrDefault("response", ""));
            response.put("intent", result.get("intent"));
            response.put("suggested_actions", result.getOrDefault("suggested_actions", List.of()));
            response.put("itinerary", result.get("draft_itinerary"));
            response.put("weather_info", result.get("weather_info"));
            response.put("rag", result.get("rag"));
            return response;
        } catch (Exception exception) {
            throw new ApiException(500, "Agent 处理失败: " + exception.getMessage());
        }
    }

    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> chatStream(@RequestBody Map<String, Object> request,
                                                            Authentication authentication) {
        String message = str(request.get("message")).trim();
        if (message.isEmpty() || message.length() > 2000) {
            throw new ApiException(400, "消息长度需为 1-2000 个字符");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> context = request.get("context") instanceof Map<?, ?>
                ? (Map<String, Object>) request.get("context") : new LinkedHashMap<>();
        String username = authentication.getName();
        context.putIfAbsent("conversation", conversationStore.history(username, 8, 0));
        conversationStore.save(username, "user", message, null);

        StreamingResponseBody body = outputStream -> {
            OutputStreamWriter writer = new OutputStreamWriter(outputStream, StandardCharsets.UTF_8);
            AtomicBoolean streamed = new AtomicBoolean(false);
            AtomicBoolean clientClosed = new AtomicBoolean(false);
            try {
                sendEvent(writer, "status", Map.of("stage", "解析旅行需求"));
                Map<String, Object> result = agentService.run(username, message, context, chunk -> {
                    streamed.set(true);
                    if (clientClosed.get()) return;
                    try {
                        sendEvent(writer, "delta", Map.of("text", chunk));
                    } catch (IOException exception) {
                        clientClosed.set(true);
                    }
                }, stage -> {
                    if (clientClosed.get()) return;
                    try {
                        sendEvent(writer, "status", Map.of("stage", stage));
                    } catch (IOException exception) {
                        clientClosed.set(true);
                    }
                });

                Map<String, Object> metadata = new LinkedHashMap<>();
                metadata.put("intent", result.get("intent"));
                metadata.put("destination", result.get("destination"));
                metadata.put("mood", result.get("mood"));
                metadata.put("interests", result.getOrDefault("interests", List.of()));
                metadata.put("itinerary", result.get("draft_itinerary"));
                metadata.put("weather_info", result.get("weather_info"));
                metadata.put("rag", result.get("rag"));
                metadata.put("suggested_actions", result.getOrDefault("suggested_actions", List.of()));
                conversationStore.save(username, "assistant", str(result.get("response")), metadata);

                if (!streamed.get() && !clientClosed.get()) {
                    streamFinalText(writer, str(result.get("response")), clientClosed);
                }

                if (!clientClosed.get()) {
                    Map<String, Object> response = new LinkedHashMap<>();
                    response.put("message", result.getOrDefault("response", ""));
                    response.put("intent", result.get("intent"));
                    response.put("suggested_actions", result.getOrDefault("suggested_actions", List.of()));
                    response.put("itinerary", result.get("draft_itinerary"));
                    response.put("weather_info", result.get("weather_info"));
                    response.put("rag", result.get("rag"));
                    sendEvent(writer, "done", response);
                    writer.flush();
                }
            } catch (Exception exception) {
                if (!clientClosed.get()) {
                    try {
                        sendEvent(writer, "error",
                                Map.of("message", "Agent 处理失败: " + exception.getMessage()));
                        writer.flush();
                    } catch (IOException ignored) {
                        // 客户端断开时只记录服务端日志
                    }
                }
            }
        };

        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .header(HttpHeaders.CACHE_CONTROL, "no-cache")
                .header("X-Accel-Buffering", "no")
                .body(body);
    }

    private static void sendEvent(OutputStreamWriter writer, String event, Object data) throws IOException {
        writer.write("event: " + event + "\n");
        writer.write("data: " + Json.write(data) + "\n\n");
        writer.flush();
    }

    private static void streamFinalText(OutputStreamWriter writer, String text, AtomicBoolean clientClosed)
            throws IOException {
        if (text == null || text.isEmpty()) {
            return;
        }
        String[] lines = text.split("\n", -1);
        for (int index = 0; index < lines.length; index++) {
            if (clientClosed.get()) {
                return;
            }
            String chunk = lines[index] + (index < lines.length - 1 ? "\n" : "");
            if (chunk.isEmpty()) {
                continue;
            }
            try {
                sendEvent(writer, "delta", Map.of("text", chunk));
                Thread.sleep(18);
            } catch (IOException exception) {
                clientClosed.set(true);
                return;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    @GetMapping("/history")
    public Map<String, Object> history(@RequestParam(defaultValue = "20") int limit,
                                       @RequestParam(defaultValue = "0") int offset,
                                       Authentication authentication) {
        List<Map<String, Object>> messages = conversationStore.history(
                authentication.getName(), Math.max(1, Math.min(limit, 100)), Math.max(0, offset));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("messages", messages);
        response.put("total", messages.size());
        response.put("has_more", messages.size() == limit);
        return response;
    }

    @DeleteMapping("/history")
    public Map<String, Object> clear(Authentication authentication) {
        int count = conversationStore.clear(authentication.getName());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("message", "已清除 " + count + " 条对话记录");
        return response;
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
