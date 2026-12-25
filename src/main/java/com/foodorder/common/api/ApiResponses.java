package com.foodorder.common.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ApiResponses {
    private ApiResponses() {}

    public record Success<T>(T data, String requestId) {}
    public record FieldError(String field, String message) {}

    public static <T> Success<T> success(T data) {
        return new Success<>(data, UUID.randomUUID().toString());
    }

    public static Map<String, Object> failure(String code, String reason, String message, List<FieldError> fields) {
        Map<String, Object> error = fields.isEmpty()
                ? Map.of("code", code, "reason", reason, "message", message)
                : Map.of("code", code, "reason", reason, "message", message, "fields", fields);
        return Map.of("error", error, "requestId", UUID.randomUUID().toString());
    }
}
