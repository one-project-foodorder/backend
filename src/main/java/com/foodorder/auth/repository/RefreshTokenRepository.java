package com.foodorder.auth.repository;

import com.foodorder.auth.domain.RefreshToken;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {
    Optional<RefreshToken> findByTokenHash(byte[] tokenHash);
    // Current means not yet consumed/revoked; expiry is checked separately.
    Optional<RefreshToken> findBySessionIdAndConsumedAtIsNullAndRevokedAtIsNull(UUID sessionId);
}
