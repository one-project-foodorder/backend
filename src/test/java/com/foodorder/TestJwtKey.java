package com.foodorder;

import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.test.context.DynamicPropertyRegistry;

final class TestJwtKey {
    private static final String KEY = create();
    private static String create() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
    static void register(DynamicPropertyRegistry registry) {
        registry.add("foodorder.security.jwt-key-base64", () -> KEY);
    }
}
