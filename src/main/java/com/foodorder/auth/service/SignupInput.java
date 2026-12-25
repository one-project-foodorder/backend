package com.foodorder.auth.service;

import com.foodorder.common.api.ApiException;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import java.util.Locale;
import com.foodorder.common.api.JsonInput;
import com.foodorder.user.service.NicknameInput;
import java.util.Set;
import tools.jackson.databind.JsonNode;

public record SignupInput(@NotBlank @Email String email, String password, @NotBlank String nickname) {
    private static final Set<String> ALLOWED = Set.of("email", "password", "nickname");

    // Read exact string fields, rejecting unknown properties (including role), nulls and scalar coercion.
    public static SignupInput fromJson(JsonNode body) {
        JsonInput.requireObject(body, ALLOWED);
        String email = JsonInput.requiredString(body, "email").strip().toLowerCase(Locale.ROOT);
        String password = JsonInput.requiredString(body, "password");
        String nickname = NicknameInput.read(body);
        if (JsonInput.length(email) > 254 || email.indexOf(0) >= 0) {
            throw ApiException.invalidField("email", "이메일은 254자 이하여야 합니다.");
        }
        if (JsonInput.length(password) < 8 || JsonInput.length(password) > 64) {
            throw ApiException.invalidField("password", "비밀번호는 8~64자여야 합니다.");
        }
        return new SignupInput(email, password, nickname);
    }

    // Do not include the raw password in record-generated diagnostic output.
    @Override
    public String toString() {
        return "SignupInput[redacted]";
    }
}
