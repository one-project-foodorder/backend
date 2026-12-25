package com.foodorder.auth.service;

import com.foodorder.auth.domain.RefreshSession;
import com.foodorder.auth.domain.RefreshToken;
import com.foodorder.auth.repository.RefreshSessionRepository;
import com.foodorder.auth.repository.RefreshTokenRepository;
import com.foodorder.common.api.ApiException;
import com.foodorder.user.repository.UserRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RefreshService {
    private final RefreshSessionRepository sessions;
    private final RefreshTokenRepository tokens;
    private final UserRepository users;
    private final AccessTokens accessTokens;
    private final RefreshTokenCodec codec;

    public RefreshService(RefreshSessionRepository sessions, RefreshTokenRepository tokens, UserRepository users,
                          AccessTokens accessTokens, RefreshTokenCodec codec) {
        this.sessions = sessions;
        this.tokens = tokens;
        this.users = users;
        this.accessTokens = accessTokens;
        this.codec = codec;
    }

    /** Expected rejection only: commit any intentional session revocation before returning an error. */
    public static final class Rejected extends ApiException {
        public Rejected(String reason) {
            super("ACCOUNT_INACTIVE".equals(reason) ? HttpStatus.FORBIDDEN : HttpStatus.UNAUTHORIZED,
                    "ACCOUNT_INACTIVE".equals(reason) ? "FORBIDDEN" : "UNAUTHENTICATED",
                    reason, "세션을 갱신할 수 없습니다. 다시 로그인해 주세요.", List.of());
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = Rejected.class)
    public AuthGrant refresh(String raw) {
        final byte[] hash;
        try {
            hash = codec.digest(raw);
        } catch (IllegalArgumentException exception) {
            throw new Rejected("TOKEN_INVALID");
        }
        var sessionId = tokens.findSessionIdByTokenHash(hash)
                .orElseThrow(() -> new Rejected("TOKEN_INVALID"));
        // All rotation/revocation writers must acquire this same lock before touching tokens.
        var session = sessions.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new Rejected("TOKEN_INVALID"));
        var token = tokens.findByTokenHash(hash)
                .orElseThrow(() -> new Rejected("TOKEN_INVALID"));
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (session.getRevokedAt() != null) {
            throw new Rejected("SESSION_REVOKED");
        }
        if (!now.isBefore(session.getExpiresAt())) {
            throw new Rejected("REFRESH_EXPIRED");
        }
        if (!session.isUsableAt(now) || !session.getId().equals(token.getSessionId())) {
            throw new Rejected("TOKEN_INVALID");
        }
        if (token.getConsumedAt() != null) {
            revoke(session, now, "TOKEN_REUSE");
            throw new Rejected("SESSION_REVOKED");
        }
        if (token.getRevokedAt() != null) {
            throw new Rejected("SESSION_REVOKED");
        }
        if (!now.isBefore(token.getExpiresAt())) {
            throw new Rejected("REFRESH_EXPIRED");
        }
        if (!token.isUsableAt(now)) {
            throw new Rejected("TOKEN_INVALID");
        }
        var user = users.findById(session.getUserId()).orElseThrow(() -> new Rejected("TOKEN_INVALID"));
        if (!user.isActive()) {
            revoke(session, now, "ACCOUNT_INACTIVE");
            throw new Rejected("ACCOUNT_INACTIVE");
        }

        token.consume(now);
        session.markUsed(now);
        // Release the partial unique index slot before inserting the new IDENTITY row.
        // Flush is not commit: an unexpected failure rolls the whole rotation back.
        tokens.flush();
        String next = codec.issue();
        tokens.saveAndFlush(RefreshToken.issue(sessionId, codec.digest(next), token.getId(), now, session.getExpiresAt()));
        return new AuthGrant(user, accessTokens.issue(session, now.truncatedTo(ChronoUnit.SECONDS)),
                next, session.getExpiresAt());
    }

    private void revoke(RefreshSession session, Instant now, String reason) {
        session.revoke(now, reason);
        tokens.findBySessionIdAndConsumedAtIsNullAndRevokedAtIsNull(session.getId())
                .ifPresent(token -> token.revoke(now));
    }
}
