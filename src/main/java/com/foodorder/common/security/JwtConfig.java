package com.foodorder.common.security;

import com.foodorder.auth.service.AccessTokens;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@Configuration
class JwtConfig {
    @Bean
    SecretKey jwtSigningKey(@Value("${foodorder.security.jwt-key-base64}") String configured) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(configured);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Invalid JWT key encoding");
        }
        if (bytes.length < 32) {
            throw new IllegalStateException("JWT key must contain at least 32 random bytes");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey jwtSigningKey) {
        return NimbusJwtEncoder.withSecretKey(jwtSigningKey).algorithm(MacAlgorithm.HS256).build();
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey jwtSigningKey) {
        var decoder = NimbusJwtDecoder.withSecretKey(jwtSigningKey).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(jwt -> {
            try {
                Instant now = Instant.now();
                Instant issued = jwt.getIssuedAt();
                Instant expires = jwt.getExpiresAt();
                if (!AccessTokens.ISSUER.equals(jwt.getClaimAsString("iss"))
                        || !List.of(AccessTokens.AUDIENCE).equals(jwt.getAudience())
                        || !"JWT".equals(jwt.getHeaders().get("typ"))
                        || Long.parseLong(jwt.getSubject()) <= 0
                        || issued == null || expires == null || issued.isAfter(now)
                        || !expires.isAfter(issued)
                        || Duration.between(issued, expires).getSeconds() > AccessTokens.LIFETIME_SECONDS
                        || (jwt.getNotBefore() != null && jwt.getNotBefore().isAfter(now))) {
                    return invalid("TOKEN_INVALID");
                }
                UUID.fromString(jwt.getClaimAsString("sid"));
                UUID.fromString(jwt.getId());
                return expires.isAfter(now) ? OAuth2TokenValidatorResult.success() : invalid("TOKEN_EXPIRED");
            } catch (RuntimeException exception) {
                return invalid("TOKEN_INVALID");
            }
        });
        return decoder;
    }

    private static OAuth2TokenValidatorResult invalid(String code) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error(code, "Invalid access token", null));
    }
}
