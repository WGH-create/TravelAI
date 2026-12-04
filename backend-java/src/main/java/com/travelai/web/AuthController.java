package com.travelai.web;

import com.travelai.service.AuthService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping(value = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> register(@RequestBody Map<String, Object> payload) {
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(authService.register(payload));
        } catch (IllegalArgumentException exception) {
            throw new ApiException(400, exception.getMessage());
        }
    }

    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> loginJson(@RequestBody Map<String, Object> payload) {
        String username = str(payload.get("username"));
        String password = str(payload.get("password"));
        if (username.isBlank() || password.isBlank()) {
            throw new ApiException(400, "请输入用户名和密码");
        }
        return authService.login(username, password);
    }

    @PostMapping(value = "/login", consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.MULTIPART_FORM_DATA_VALUE})
    public Map<String, Object> loginForm(@RequestParam(required = false) String username,
                                        @RequestParam(required = false) String password) {
        if (username == null || password == null || username.isBlank() || password.isBlank()) {
            throw new ApiException(400, "请输入用户名和密码");
        }
        return authService.login(username, password);
    }

    @PostMapping(value = "/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public Map<String, Object> token(@RequestParam(required = false) String username,
                                    @RequestParam(required = false) String password) {
        if (username == null || password == null || username.isBlank() || password.isBlank()) {
            throw new ApiException(400, "请输入用户名和密码");
        }
        return authService.login(username, password);
    }

    @GetMapping("/me")
    public Map<String, Object> me(Authentication authentication) {
        return authService.me(authentication.getName());
    }

    @PatchMapping("/me")
    public Map<String, Object> updateMe(Authentication authentication, @RequestBody Map<String, Object> payload) {
        Map<String, Object> changes = new LinkedHashMap<>(payload);
        return authService.update(authentication.getName(), changes);
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
