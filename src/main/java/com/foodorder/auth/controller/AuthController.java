package com.foodorder.auth.controller;

import com.foodorder.auth.service.SignupService;
import com.foodorder.common.api.ApiResponses;
import com.foodorder.user.domain.User;
import com.foodorder.user.domain.UserRole;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final SignupService signupService;

    public AuthController(SignupService signupService) {
        this.signupService = signupService;
    }

    public record CsrfTokenResponse(String csrfToken) {}
    public record UserSelf(String id, String email, String nickname, UserRole role, boolean isActive) {
        static UserSelf from(User user) {
            return new UserSelf(user.getId().toString(), user.getEmail(), user.getNickname(), user.getRole(), user.isActive());
        }
    }

    @GetMapping("/csrf")
    public ResponseEntity<ApiResponses.Success<CsrfTokenResponse>> csrf(CsrfToken token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponses.success(new CsrfTokenResponse(token.getToken())));
    }

    @PostMapping(path = "/signup", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponses.Success<UserSelf>> signup(@RequestBody JsonNode body) {
        User user = signupService.signup(body);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(ApiResponses.success(UserSelf.from(user)));
    }
}
