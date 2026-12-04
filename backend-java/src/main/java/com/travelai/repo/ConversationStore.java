package com.travelai.repo;

import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Repository
public class ConversationStore {

    private static final int MAX_MESSAGES = 200;
    private final Map<String, List<Map<String, Object>>> store = new ConcurrentHashMap<>();

    public Map<String, Object> save(String userId, String role, String content, Map<String, Object> metadata) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("id", UUID.randomUUID().toString().replace("-", ""));
        message.put("role", role);
        message.put("content", content == null ? "" : content);
        message.put("timestamp", Instant.now().toString());
        message.put("metadata", metadata == null ? new LinkedHashMap<>() : metadata);
        synchronized (this) {
            List<Map<String, Object>> messages = store.computeIfAbsent(userId, key -> new ArrayList<>());
            messages.add(message);
            while (messages.size() > MAX_MESSAGES) {
                messages.remove(0);
            }
        }
        return message;
    }

    public List<Map<String, Object>> history(String userId, int limit, int offset) {
        List<Map<String, Object>> messages;
        synchronized (this) {
            messages = new ArrayList<>(store.getOrDefault(userId, List.of()));
        }
        if (offset > 0) {
            int end = Math.max(messages.size() - offset, 0);
            messages = messages.subList(0, end);
        }
        if (limit > 0 && messages.size() > limit) {
            messages = messages.subList(messages.size() - limit, messages.size());
        }
        return new ArrayList<>(messages);
    }

    public int clear(String userId) {
        List<Map<String, Object>> removed;
        synchronized (this) {
            removed = store.remove(userId);
        }
        return removed == null ? 0 : removed.size();
    }
}
