package com.foodorder.auth.service;

import com.foodorder.auth.domain.RefreshSession;
import com.foodorder.auth.repository.RefreshTokenRepository;
import java.time.Instant;
import org.springframework.stereotype.Component;

/** Caller must hold the session row lock in the surrounding transaction. */
@Component
class SessionRevocation {
    private final RefreshTokenRepository tokens;

    SessionRevocation(RefreshTokenRepository tokens) {
        this.tokens = tokens;
    }

    void revokeLocked(RefreshSession session, Instant now, String reason) {
        session.revoke(now, reason);
        tokens.findBySessionIdAndConsumedAtIsNullAndRevokedAtIsNull(session.getId())
                .ifPresent(token -> token.revoke(now));
    }
}
