package com.foodorder.auth.repository;

import com.foodorder.auth.domain.RefreshToken;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {
    Optional<RefreshToken> findByTokenHash(byte[] tokenHash);
    // Scalar lookup avoids caching a stale token entity before obtaining the session lock.
    @Query("select t.sessionId from RefreshToken t where t.tokenHash = :hash")
    Optional<UUID> findSessionIdByTokenHash(@Param("hash") byte[] hash);

    // Current means not yet consumed/revoked; expiry is checked separately.
    Optional<RefreshToken> findBySessionIdAndConsumedAtIsNullAndRevokedAtIsNull(UUID sessionId);
}
