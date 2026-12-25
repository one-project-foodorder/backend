package com.foodorder.auth.controller;

import com.foodorder.auth.service.SignupService;
import com.foodorder.auth.service.LoginService;
import com.foodorder.auth.service.AccessTokens;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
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

    private final LoginService loginService;
    private final RefreshCookie refreshCookie;

    public AuthController(SignupService signupService, LoginService loginService, RefreshCookie refreshCookie) {
        this.signupService = signupService;
        this.loginService = loginService;
        this.refreshCookie = refreshCookie;
    }

    public record CsrfTokenResponse(String csrfToken) {}
    public record UserSelf(String id, String email, String nickname, UserRole role, boolean isActive) {
        public static UserSelf from(User user) {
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

    public record AuthResult(String accessToken, int accessTokenExpiresInSeconds, UserSelf user) {
        @Override public String toString() { return "AuthResult[redacted]"; }
    }

    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponses.Success<AuthResult>> login(@RequestBody JsonNode body, HttpServletRequest request) {
        var result = loginService.login(body);
        var csrfSession = request.getSession(false);
        if (csrfSession != null) csrfSession.invalidate();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, refreshCookie.issue(result.refreshToken(), result.expiresAt()).toString())
                .body(ApiResponses.success(new AuthResult(result.accessToken(), AccessTokens.LIFETIME_SECONDS,
                        UserSelf.from(result.user()))));
    }
}
