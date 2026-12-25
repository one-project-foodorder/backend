package com.foodorder.auth.service;

import com.foodorder.common.api.ApiException;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import java.util.Locale;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import tools.jackson.databind.JsonNode;

public record SignupInput(@NotBlank @Email String email, String password, @NotBlank String nickname) {
    private static final Set<String> ALLOWED = Set.of("email", "password", "nickname");

    // Read exact string fields, rejecting unknown properties (including role), nulls and scalar coercion.
    public static SignupInput fromJson(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw ApiException.invalidField("body", "JSON 객체가 필요합니다.");
        }
        for (String name : body.propertyNames()) {
            if (!ALLOWED.contains(name)) {
                // Never echo attacker-supplied field names or values.
                throw ApiException.invalidField("body", "허용하지 않는 필드가 포함되어 있습니다.");
            }
        }
        String email = requiredString(body, "email").strip().toLowerCase(Locale.ROOT);
        String password = requiredString(body, "password");
        String nickname = requiredString(body, "nickname");
        if (length(email) > 254 || email.indexOf(0) >= 0) {
            throw ApiException.invalidField("email", "이메일은 254자 이하여야 합니다.");
        }
        if (length(password) < 8 || length(password) > 64) {
            throw ApiException.invalidField("password", "비밀번호는 8~64자여야 합니다.");
        }
        if (length(nickname) < 2 || length(nickname) > 30 || nickname.indexOf(0) >= 0) {
            throw ApiException.invalidField("nickname", "닉네임은 2~30자여야 합니다.");
        }
        return new SignupInput(email, password, nickname);
    }

    private static String requiredString(JsonNode body, String name) {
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

    private static int length(String value) {
        return value.codePointCount(0, value.length());
    }

    // Do not include the raw password in record-generated diagnostic output.
    @Override
    public String toString() {
        return "SignupInput[redacted]";
    }
}
