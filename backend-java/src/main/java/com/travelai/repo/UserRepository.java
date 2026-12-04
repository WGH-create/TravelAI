package com.travelai.repo;

import com.travelai.db.Json;
import com.travelai.db.TimeUtil;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Repository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class UserRepository {

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;

    public UserRepository(JdbcTemplate jdbc, PasswordEncoder passwordEncoder) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
    }

    private final RowMapper<Map<String, Object>> mapper = (rs, rowNum) -> {
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("id", rs.getString("id"));
        user.put("username", rs.getString("username"));
        user.put("email", rs.getString("email"));
        user.put("password_hash", rs.getString("password_hash"));
        user.put("avatar_url", rs.getString("avatar_url"));
        user.put("preferences", Json.map(rs.getString("preferences")));
        user.put("risk_level", rs.getString("risk_level"));
        user.put("created_at", rs.getString("created_at"));
        user.put("updated_at", rs.getString("updated_at"));
        return user;
    };

    public Map<String, Object> findByLogin(String login) {
        List<Map<String, Object>> rows = jdbc.query(
                "SELECT * FROM users WHERE username = ? OR email = ? LIMIT 1",
                mapper, login, login);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Map<String, Object> findById(String id) {
        List<Map<String, Object>> rows = jdbc.query(
                "SELECT * FROM users WHERE id = ? LIMIT 1", mapper, id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public boolean emailExists(String email) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email);
        return count != null && count > 0;
    }

    public boolean usernameExists(String username) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM users WHERE username = ?", Integer.class, username);
        return count != null && count > 0;
    }

    public Map<String, Object> create(String username, String email, String rawPassword, Map<String, Object> preferences) {
        String id = UUID.randomUUID().toString();
        String now = TimeUtil.nowDb();
        jdbc.update("""
                INSERT INTO users (id, username, email, password_hash, preferences, risk_level, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'moderate', ?, ?)
                """, id, username, email, passwordEncoder.encode(rawPassword), Json.write(preferences), now, now);
        return findById(id);
    }

    public void update(String id, Map<String, Object> changes) {
        String now = TimeUtil.nowDb();
        if (changes.containsKey("avatar_url")) {
            jdbc.update("UPDATE users SET avatar_url = ?, updated_at = ? WHERE id = ?",
                    changes.get("avatar_url"), now, id);
        }
        if (changes.containsKey("preferences")) {
            jdbc.update("UPDATE users SET preferences = ?, updated_at = ? WHERE id = ?",
                    Json.write(changes.get("preferences")), now, id);
        }
        if (changes.containsKey("risk_level")) {
            jdbc.update("UPDATE users SET risk_level = ?, updated_at = ? WHERE id = ?",
                    changes.get("risk_level"), now, id);
        }
    }

    public boolean passwordMatches(String raw, String hash) {
        try {
            return passwordEncoder.matches(raw, hash);
        } catch (Exception ignored) {
            return false;
        }
    }
}
