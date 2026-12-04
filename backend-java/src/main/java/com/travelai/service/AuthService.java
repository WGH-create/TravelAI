package com.travelai.service;

import com.travelai.db.TimeUtil;
import com.travelai.repo.UserRepository;
import com.travelai.security.JwtService;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class AuthService {

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final UserRepository userRepository;
    private final JwtService jwtService;

    public AuthService(UserRepository userRepository, JwtService jwtService) {
        this.userRepository = userRepository;
        this.jwtService = jwtService;
    }

    public Map<String, Object> register(Map<String, Object> payload) {
        String username = str(payload.get("username")).trim();
        String email = str(payload.get("email")).trim();
        String password = str(payload.get("password"));
        if (username.length() < 2 || username.length() > 50) {
            throw new IllegalArgumentException("用户名长度需为 2-50 个字符");
        }
        if (!EMAIL.matcher(email).matches()) {
            throw new IllegalArgumentException("邮箱格式不正确");
        }
        if (password.length() < 6 || password.length() > 64) {
            throw new IllegalArgumentException("密码长度需为 6-64 个字符");
        }
        if (userRepository.usernameExists(username)) {
            throw new IllegalArgumentException("用户名已被占用");
        }
        if (userRepository.emailExists(email)) {
            throw new IllegalArgumentException("邮箱已被注册");
        }
        Map<String, Object> user = userRepository.create(username, email, password, new LinkedHashMap<>());
        return tokenResponse(user);
    }

    public Map<String, Object> login(String login, String password) {
        Map<String, Object> user = userRepository.findByLogin(login);
        if (user == null || !userRepository.passwordMatches(password, str(user.get("password_hash")))) {
            throw new com.travelai.web.ApiException(401, "用户名或密码错误");
        }
        return tokenResponse(user);
    }

    public Map<String, Object> me(String userId) {
        Map<String, Object> user = userRepository.findById(userId);
        if (user == null) {
            throw new com.travelai.web.ApiException(401, "登录状态已失效，请重新登录");
        }
        return userOut(user);
    }

    public Map<String, Object> update(String userId, Map<String, Object> payload) {
        Map<String, Object> changes = new LinkedHashMap<>();
        if (payload.containsKey("avatar_url")) changes.put("avatar_url", payload.get("avatar_url"));
        if (payload.containsKey("preferences")) changes.put("preferences", payload.get("preferences"));
        if (payload.containsKey("risk_level")) changes.put("risk_level", payload.get("risk_level"));
        if (!changes.isEmpty()) {
            userRepository.update(userId, changes);
        }
        return me(userId);
    }

    public Map<String, Object> tokenResponse(Map<String, Object> user) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("access_token", jwtService.create(str(user.get("id"))));
        response.put("token_type", "bearer");
        response.put("user", userOut(user));
        return response;
    }

    public Map<String, Object> userOut(Map<String, Object> user) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", user.get("id"));
        out.put("username", user.get("username"));
        out.put("email", user.get("email"));
        out.put("avatar_url", user.get("avatar_url"));
        out.put("preferences", user.getOrDefault("preferences", new LinkedHashMap<>()));
        out.put("risk_level", user.getOrDefault("risk_level", "moderate"));
        out.put("created_at", TimeUtil.iso(str(user.get("created_at"))));
        return out;
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
