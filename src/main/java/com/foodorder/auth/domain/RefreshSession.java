package com.foodorder.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "refresh_sessions")
public class RefreshSession {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "revoke_reason", length = 40)
    private String revokeReason;

    protected RefreshSession() {}

    public static RefreshSession start(Long userId, Instant createdAt, Instant expiresAt) {
        Objects.requireNonNull(userId);
        Objects.requireNonNull(createdAt);
        Objects.requireNonNull(expiresAt);
        if (!expiresAt.isAfter(createdAt) || expiresAt.isAfter(createdAt.plus(Duration.ofDays(7)))) {
            throw new IllegalArgumentException("Invalid session lifetime");
        }
        RefreshSession session = new RefreshSession();
        session.userId = userId;
        session.createdAt = createdAt;
        session.expiresAt = expiresAt;
        return session;
    }

    public boolean isUsableAt(Instant now) {
        return revokedAt == null && !now.isBefore(createdAt) && now.isBefore(expiresAt);
    }

    public void markUsed(Instant now) {
        if (!isUsableAt(now) || (lastUsedAt != null && now.isBefore(lastUsedAt))) {
            throw new IllegalStateException("Session not usable");
        }
        lastUsedAt = now;
    }

    public void revoke(Instant now, String reason) {
        Objects.requireNonNull(now);
        if (now.isBefore(createdAt)) {
            throw new IllegalArgumentException("Invalid revocation time");
        }
        if (revokedAt == null) {
            revokedAt = now;
            revokeReason = reason;
        }
    }

    public UUID getId() { return id; }
    public Long getUserId() { return userId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getLastUsedAt() { return lastUsedAt; }
    public Instant getRevokedAt() { return revokedAt; }
    public String getRevokeReason() { return revokeReason; }
}
