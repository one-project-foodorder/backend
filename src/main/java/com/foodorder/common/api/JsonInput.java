package com.foodorder.common.api;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Strict JSON input helpers: no coercion or echo of untrusted field names/values. */
public final class JsonInput {
    private JsonInput() {}

    public static void requireObject(JsonNode body, Set<String> allowed) {
        if (body == null || !body.isObject()) {
            throw ApiException.invalidField("body", "JSON 객체가 필요합니다.");
        }
        for (String name : body.propertyNames()) {
            if (!allowed.contains(name)) {
                throw ApiException.invalidField("body", "허용하지 않는 필드가 포함되어 있습니다.");
            }
        }
    }

    public static String requiredString(JsonNode body, String name) {
        JsonNode node = body.get(name);
        if (node == null || !node.isTextual()) {
            throw ApiException.invalidField(name, "문자열 입력값이 필요합니다.");
        }
        String value = node.stringValue();
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
            throw ApiException.invalidField(name, "올바른 유니코드 문자열이 필요합니다.");
        }
        return value;
    }

    public static int length(String value) {
        return value.codePointCount(0, value.length());
    }
}
