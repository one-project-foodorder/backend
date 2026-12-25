package com.foodorder.user.service;

import com.foodorder.common.api.ApiException;
import com.foodorder.common.api.JsonInput;
import com.foodorder.user.domain.User;
import com.foodorder.user.domain.UserRole;
import com.foodorder.user.repository.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
public class UserProfileService {
    private final UserRepository users;

    public UserProfileService(UserRepository users) {
        this.users = users;
    }

    @Transactional(readOnly = true)
    public User me(long authenticatedUserId) {
        return activeUser(authenticatedUserId);
    }

    @Transactional
    public User updateNickname(long authenticatedUserId, JsonNode body) {
        User user = activeUser(authenticatedUserId);
        // Re-check the current DB role within the write transaction, not just the token/filter.
        if (user.getRole() != UserRole.CUSTOMER) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "ROLE_NOT_ALLOWED",
                    "접근이 허용되지 않습니다.", List.of());
        }
        JsonInput.requireObject(body, Set.of("nickname"));
        String nickname = NicknameInput.read(body);
        if (!user.getNickname().equals(nickname)) {
            user.changeNickname(nickname, Instant.now());
            users.flush(); // Existing optimistic version protects concurrent account changes.
        }
        return user;
    }

    private User activeUser(long authenticatedUserId) {
        User user = users.findById(authenticatedUserId).orElseThrow(() ->
                new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "TOKEN_INVALID",
                        "인증 정보를 확인해 주세요.", List.of()));
        if (!user.isActive()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "ACCOUNT_INACTIVE",
                    "접근이 허용되지 않습니다.", List.of());
        }
        return user;
    }
}
