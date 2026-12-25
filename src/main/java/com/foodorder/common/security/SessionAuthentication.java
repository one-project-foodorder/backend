package com.foodorder.common.security;

import com.foodorder.auth.repository.RefreshSessionRepository;
import com.foodorder.user.repository.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
class SessionAuthentication implements Converter<Jwt, AbstractAuthenticationToken> {
    private final RefreshSessionRepository sessions;
    private final UserRepository users;

    SessionAuthentication(RefreshSessionRepository sessions, UserRepository users) {
        this.sessions = sessions;
        this.users = users;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        long userId = Long.parseLong(jwt.getSubject());
        var session = sessions.findById(UUID.fromString(jwt.getClaimAsString("sid"))).orElse(null);
        if (session == null || !session.getUserId().equals(userId) || !session.isUsableAt(Instant.now())) {
            throw failure("SESSION_REVOKED");
        }
        var user = users.findById(userId).orElseThrow(() -> failure("TOKEN_INVALID"));
        if (!user.isActive()) {
            throw failure("ACCOUNT_INACTIVE");
        }
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name())));
    }

    private OAuth2AuthenticationException failure(String reason) {
        return new OAuth2AuthenticationException(new OAuth2Error(reason, "Invalid authentication", null));
    }
}
