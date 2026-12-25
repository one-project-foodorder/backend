package com.foodorder.auth.controller;

import java.time.Duration;
import jakarta.servlet.http.HttpServletRequest;
import com.foodorder.common.api.ApiException;
import java.util.List;
import org.springframework.http.HttpStatus;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

@Component
public class RefreshCookie {
    private final String name;
    private final boolean secure;

    public RefreshCookie(@Value("${foodorder.security.refresh-cookie-name}") String name,
                         @Value("${foodorder.security.refresh-cookie-secure}") boolean secure) {
        this.name = name;
        this.secure = secure;
    }

    public String read(HttpServletRequest request) {
        String value = readOptional(request);
        if (value == null) throw invalid();
        return value;
    }

    public String readOptional(HttpServletRequest request) {
        String value = null;
        int count = 0;
        var cookies = request.getCookies();
        if (cookies != null) {
            for (var cookie : cookies) {
                if (name.equals(cookie.getName())) {
                    value = cookie.getValue();
                    count++;
                }
            }
        }
        if (count > 1 || (count == 1 && value == null)) throw invalid();
        return value;
    }

    private ApiException invalid() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "TOKEN_INVALID",
                "인증 정보를 확인해 주세요.", List.of());
    }

    public ResponseCookie clear() {
        return build("", 0);
    }

    public ResponseCookie issue(String value, Instant expiresAt) {
        long seconds = Math.max(0, Duration.between(Instant.now(), expiresAt).getSeconds());
        return build(value, seconds);
    }

    private ResponseCookie build(String value, long seconds) {
        return ResponseCookie.from(name, value).httpOnly(true).secure(secure).sameSite("Strict")
                .path("/api/auth").maxAge(seconds).build();
    }
}
