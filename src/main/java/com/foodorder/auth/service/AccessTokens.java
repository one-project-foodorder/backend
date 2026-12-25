package com.foodorder.auth.service;

import com.foodorder.auth.domain.RefreshSession;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

@Component
public class AccessTokens {
    public static final int LIFETIME_SECONDS = 900;
    public static final String ISSUER = "foodorder";
    public static final String AUDIENCE = "foodorder-api";
    private final JwtEncoder encoder;

    public AccessTokens(JwtEncoder encoder) {
        this.encoder = encoder;
    }

    public String issue(RefreshSession session, Instant now) {
        var claims = JwtClaimsSet.builder()
                .issuer(ISSUER).audience(List.of(AUDIENCE))
                .subject(session.getUserId().toString()).claim("sid", session.getId().toString())
                .issuedAt(now).expiresAt(now.plusSeconds(LIFETIME_SECONDS))
                .id(UUID.randomUUID().toString()).build();
        return encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).type("JWT").build(), claims)).getTokenValue();
    }
}
