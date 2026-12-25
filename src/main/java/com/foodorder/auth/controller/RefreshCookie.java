package com.foodorder.auth.controller;

import java.time.Duration;
import jakarta.servlet.http.HttpServletRequest;
import com.foodorder.auth.service.RefreshService;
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
        if (count != 1) throw new RefreshService.Rejected("TOKEN_INVALID");
        return value;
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
