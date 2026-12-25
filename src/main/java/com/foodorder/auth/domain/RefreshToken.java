package com.foodorder.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "refresh_tokens")
public class RefreshToken {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "session_id", nullable = false, updatable = false)
    private UUID sessionId;

    @Column(name = "token_hash", nullable = false, updatable = false)
    private byte[] tokenHash;

    @Column(name = "previous_token_id", updatable = false)
    private Long previousTokenId;

    @Column(name = "issued_at", nullable = false, updatable = false)
    private Instant issuedAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected RefreshToken() {}

    // Only an already-computed digest enters the entity. The service validates the session,
    // its absolute expiry, ownership, and the rotation/reuse policy.
    public static RefreshToken issue(UUID sessionId, byte[] tokenHash, Long previousTokenId,
                                     Instant issuedAt, Instant expiresAt) {
        Objects.requireNonNull(sessionId);
        Objects.requireNonNull(tokenHash);
        Objects.requireNonNull(issuedAt);
        Objects.requireNonNull(expiresAt);
        if (tokenHash.length == 0 || !expiresAt.isAfter(issuedAt)) {
            throw new IllegalArgumentException("Invalid refresh token data");
        }
        RefreshToken token = new RefreshToken();
        token.sessionId = sessionId;
        token.tokenHash = tokenHash.clone();
        token.previousTokenId = previousTokenId;
        token.issuedAt = issuedAt;
        token.expiresAt = expiresAt;
        return token;
    }

    public boolean isUsableAt(Instant now) {
        return consumedAt == null && revokedAt == null && !now.isBefore(issuedAt) && now.isBefore(expiresAt);
    }

    public void consume(Instant now) {
        if (!isUsableAt(now)) {
            throw new IllegalStateException("Token not usable");
        }
        consumedAt = now;
    }

    public void revoke(Instant now) {
        Objects.requireNonNull(now);
        if (now.isBefore(issuedAt)) {
            throw new IllegalArgumentException("Invalid revocation time");
        }
        if (revokedAt == null) {
            revokedAt = now;
        }
    }

    public Long getId() { return id; }
    public UUID getSessionId() { return sessionId; }
    public Long getPreviousTokenId() { return previousTokenId; }
    public Instant getIssuedAt() { return issuedAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getConsumedAt() { return consumedAt; }
    public Instant getRevokedAt() { return revokedAt; }
}
