package com.foodorder.user.controller;

import com.foodorder.auth.controller.AuthController.UserSelf;
import com.foodorder.common.api.ApiResponses;
import com.foodorder.user.service.UserProfileService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
class UserController {
    private final UserProfileService profiles;

    UserController(UserProfileService profiles) {
        this.profiles = profiles;
    }

    @GetMapping("/api/users/me")
    ResponseEntity<ApiResponses.Success<UserSelf>> me(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponses.success(UserSelf.from(profiles.me(Long.parseLong(jwt.getSubject())))));
    }

    @PatchMapping(path = "/api/users/me", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ApiResponses.Success<UserSelf>> updateNickname(@AuthenticationPrincipal Jwt jwt, @RequestBody JsonNode body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponses.success(UserSelf.from(profiles.updateNickname(Long.parseLong(jwt.getSubject()), body))));
    }
}
