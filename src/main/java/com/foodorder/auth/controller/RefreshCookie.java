package com.foodorder.auth.controller;

import java.time.Duration;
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

    public ResponseCookie issue(String value, Instant expiresAt) {
        long seconds = Math.max(0, Duration.between(Instant.now(), expiresAt).getSeconds());
        return ResponseCookie.from(name, value).httpOnly(true).secure(secure).sameSite("Strict")
                .path("/api/auth").maxAge(seconds).build();
    }
}
