package com.foodorder.auth.service;

import com.foodorder.user.domain.User;
import java.time.Instant;

/** Internal result only. The refresh token must be sent exclusively as a cookie. */
public record AuthGrant(User user, String accessToken, String refreshToken, Instant expiresAt) {
    @Override public String toString() { return "AuthGrant[redacted]"; }
}
