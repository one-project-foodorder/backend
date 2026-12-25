package com.foodorder.user.controller;

import com.foodorder.auth.controller.AuthController.UserSelf;
import com.foodorder.common.api.ApiException;
import com.foodorder.common.api.ApiResponses;
import com.foodorder.user.repository.UserRepository;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class UserController {
    private final UserRepository users;

    UserController(UserRepository users) {
        this.users = users;
    }

    @GetMapping("/api/users/me")
    ResponseEntity<ApiResponses.Success<UserSelf>> me(@AuthenticationPrincipal Jwt jwt) {
        var user = users.findById(Long.parseLong(jwt.getSubject())).orElseThrow(() ->
                new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "TOKEN_INVALID", "인증 정보를 확인해 주세요.", List.of()));
        if (!user.isActive()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "ACCOUNT_INACTIVE", "접근이 허용되지 않습니다.", List.of());
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponses.success(UserSelf.from(user)));
    }
}
