package com.foodorder.auth.service;

import com.foodorder.auth.domain.RefreshSession;
import com.foodorder.auth.domain.RefreshToken;
import com.foodorder.auth.repository.RefreshSessionRepository;
import com.foodorder.auth.repository.RefreshTokenRepository;
import com.foodorder.common.api.ApiException;
import com.foodorder.user.domain.User;
import com.foodorder.user.repository.UserRepository;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
public class LoginService {
    private final UserRepository users;
    private final RefreshSessionRepository sessions;
    private final RefreshTokenRepository tokens;
    private final PasswordEncoder passwords;
    private final Validator validator;
    private final AccessTokens accessTokens;
    private final RefreshTokenCodec refreshTokens;
    private final String dummyHash;

    public LoginService(UserRepository users, RefreshSessionRepository sessions, RefreshTokenRepository tokens,
                        PasswordEncoder passwords, Validator validator, AccessTokens accessTokens,
                        RefreshTokenCodec refreshTokens) {
        this.users = users;
        this.sessions = sessions;
        this.tokens = tokens;
        this.passwords = passwords;
        this.validator = validator;
        this.accessTokens = accessTokens;
        this.refreshTokens = refreshTokens;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    private record Input(@NotBlank @Email String email, String password) {
        @Override public String toString() { return "Input[redacted]"; }
    }

    public record Result(User user, String accessToken, String refreshToken, Instant expiresAt) {
        @Override public String toString() { return "Result[redacted]"; }
    }

    @Transactional
    public Result login(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw ApiException.invalidField("body", "JSON 객체가 필요합니다.");
        }
        for (String field : body.propertyNames()) {
            if (!Set.of("email", "password").contains(field)) {
                throw ApiException.invalidField("body", "허용하지 않는 필드가 포함되어 있습니다.");
            }
        }
        var input = new Input(SignupInput.requiredString(body, "email").strip().toLowerCase(Locale.ROOT),
                SignupInput.requiredString(body, "password"));
        if (SignupInput.length(input.email()) > 254 || input.email().indexOf(0) >= 0
                || !validator.validate(input).isEmpty()) {
            throw ApiException.invalidField("email", "이메일 형식을 확인해 주세요.");
        }
        if (SignupInput.length(input.password()) < 8 || SignupInput.length(input.password()) > 64) {
            throw ApiException.invalidField("password", "비밀번호는 8~64자여야 합니다.");
        }
        User user = users.findByEmail(input.email()).orElse(null);
        boolean valid = passwords.matches(input.password(), user == null ? dummyHash : user.getPasswordHash());
        if (!valid || user == null || !user.isActive()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "LOGIN_FAILED",
                    "이메일 또는 비밀번호를 확인해 주세요.", List.of());
        }

        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var session = sessions.saveAndFlush(RefreshSession.start(user.getId(), now, now.plus(Duration.ofDays(7))));
        String refresh = refreshTokens.issue();
        tokens.save(RefreshToken.issue(session.getId(), refreshTokens.digest(refresh), null, now, session.getExpiresAt()));
        return new Result(user, accessTokens.issue(session, now), refresh, session.getExpiresAt());
    }
}
