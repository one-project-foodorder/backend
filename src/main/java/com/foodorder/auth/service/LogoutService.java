package com.foodorder.auth.service;

import com.foodorder.auth.repository.RefreshSessionRepository;
import com.foodorder.auth.repository.RefreshTokenRepository;
import com.foodorder.common.api.ApiException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LogoutService {
    private final RefreshSessionRepository sessions;
    private final RefreshTokenRepository tokens;
    private final RefreshTokenCodec codec;
    private final SessionRevocation revocation;

    public LogoutService(RefreshSessionRepository sessions, RefreshTokenRepository tokens,
                         RefreshTokenCodec codec, SessionRevocation revocation) {
        this.sessions = sessions;
        this.tokens = tokens;
        this.codec = codec;
        this.revocation = revocation;
    }

    /** Access identity must come from Spring Security's already validated JWT, never from request JSON. */
    public record AccessIdentity(UUID sessionId, long userId) {}

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void logout(String cookie, AccessIdentity access) {
        UUID cookieSession = null;
        if (cookie != null) {
            byte[] hash;
            try {
                hash = codec.digest(cookie);
            } catch (IllegalArgumentException exception) {
                throw invalid();
            }
            // A previously consumed token still identifies its own session for termination only.
            cookieSession = tokens.findSessionIdByTokenHash(hash).orElseThrow(LogoutService::invalid);
        }
        if (cookieSession != null && access != null && !cookieSession.equals(access.sessionId())) {
            throw invalid();
        }
        UUID id = cookieSession != null ? cookieSession : access != null ? access.sessionId() : null;
        if (id == null) return; // Idempotent local cleanup: no server state can be selected.

        // Same lock and isolation as refresh; even a concurrent rotation cannot leave a live token.
        var session = sessions.findByIdForUpdate(id).orElseThrow(LogoutService::invalid);
        if (access != null && session.getUserId() != access.userId()) {
            throw invalid();
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (session.getRevokedAt() != null || !now.isBefore(session.getExpiresAt())) {
            return; // Known already-ended session: no additional state changes.
        }
        if (!session.isUsableAt(now)) throw invalid();
        revocation.revokeLocked(session, now, "LOGOUT");
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "TOKEN_INVALID",
                "인증 정보를 확인해 주세요.", List.of());
    }
}
