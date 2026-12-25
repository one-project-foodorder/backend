package com.foodorder.user.service;

import com.foodorder.common.api.ApiException;
import com.foodorder.common.api.JsonInput;
import tools.jackson.databind.JsonNode;

/** Shared by signup and profile modification so the nickname contract cannot diverge. */
public final class NicknameInput {
    private NicknameInput() {}

    public static String read(JsonNode body) {
        String nickname = JsonInput.requiredString(body, "nickname");
        if (JsonInput.length(nickname) < 2 || JsonInput.length(nickname) > 30
                || nickname.indexOf(0) >= 0 || nickname.isBlank()) {
            throw ApiException.invalidField("nickname", "닉네임은 공백만 사용할 수 없으며 2~30자여야 합니다.");
        }
        return nickname;
    }
}
