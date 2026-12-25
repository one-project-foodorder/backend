package com.foodorder;

import com.foodorder.auth.domain.RefreshSession;
import com.foodorder.auth.domain.RefreshToken;
import com.foodorder.auth.repository.RefreshSessionRepository;
import com.foodorder.auth.repository.RefreshTokenRepository;
import com.foodorder.user.domain.User;
import com.foodorder.user.domain.UserRole;
import com.foodorder.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Repository/schema integration only. HTTP authentication and the full rotation policy are not implemented. */
@SpringBootTest
@Testcontainers
@Transactional
class AuthPersistenceIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-bookworm");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestJwtKey.register(registry);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final Instant CREATED = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant EXPIRES = CREATED.plus(Duration.ofDays(7));

    @Autowired UserRepository users;
    @Autowired RefreshSessionRepository sessions;
    @Autowired RefreshTokenRepository tokens;
    @Autowired EntityManager entityManager;
    @Autowired JdbcTemplate jdbc;

    @Test
    void customerPersistsWithDatabaseGeneratedIdAndExplicitRole() {
        String email = email();
        User user = users.saveAndFlush(User.registerCustomer(email, "fixture-only-digest", "테스트", CREATED));
        assertThat(user.getId()).isPositive();
        entityManager.clear();
        assertThat(users.existsByEmail(email)).isTrue();
        User stored = users.findByEmail(email).orElseThrow();
        assertThat(stored.getId()).isEqualTo(user.getId());
        assertThat(stored.getRole()).isEqualTo(UserRole.CUSTOMER);
        assertThat(stored.isActive()).isTrue();
        assertThat(stored.getNickname()).isEqualTo("테스트");
        assertThat(stored.getCreatedAt()).isEqualTo(CREATED);
        assertThat(stored.getUpdatedAt()).isEqualTo(CREATED);
        assertThat(stored.getVersion()).isZero();
        assertThat(stored.getDeactivatedAt()).isNull();
        assertThat(stored.getPasswordHash()).isEqualTo("fixture-only-digest");
    }

    @Test
    void existingOwnerAdminAndInactiveStatusMapFromDatabase() {
        String owner = email();
        String admin = email();
        jdbc.update("INSERT INTO users(email,password_hash,nickname,role,is_active) VALUES (?,'fixture-only-digest','관리자','OWNER',true)", owner);
        jdbc.update("INSERT INTO users(email,password_hash,nickname,role,is_active,deactivated_at) VALUES (?,'fixture-only-digest','관리자','ADMIN',false,CURRENT_TIMESTAMP)", admin);
        assertThat(users.findByEmail(owner).orElseThrow().getRole()).isEqualTo(UserRole.OWNER);
        User inactive = users.findByEmail(admin).orElseThrow();
        assertThat(inactive.getRole()).isEqualTo(UserRole.ADMIN);
        assertThat(inactive.isActive()).isFalse();
        assertThat(inactive.getDeactivatedAt()).isNotNull();
    }

    @Test
    void nicknameUpdateIncrementsOptimisticVersion() {
        User user = newCustomer();
        long id = user.getId();
        user.changeNickname("새닉네임", CREATED.plusSeconds(1));
        users.flush();
        entityManager.clear();
        User updated = users.findById(id).orElseThrow();
        assertThat(updated.getVersion()).isEqualTo(1);
        assertThat(updated.getUpdatedAt()).isEqualTo(CREATED.plusSeconds(1));
        assertThat(updated.getNickname()).isEqualTo("새닉네임");
    }

    @Test
    void sessionPersistsUuidAndAbsoluteExpiryAndCanBeLoadedWithLock() {
        User user = newCustomer();
        RefreshSession session = newSession(user);
        UUID id = session.getId();
        assertThat(id).isNotNull();
        entityManager.clear();
        RefreshSession locked = sessions.findByIdForUpdate(id).orElseThrow();
        assertThat(locked.getUserId()).isEqualTo(user.getId());
        assertThat(locked.getCreatedAt()).isEqualTo(CREATED);
        assertThat(locked.getExpiresAt()).isEqualTo(EXPIRES);
        assertThat(locked.isUsableAt(EXPIRES.minusSeconds(1))).isTrue();
        assertThat(locked.isUsableAt(EXPIRES)).isFalse();
        locked.markUsed(CREATED.plusSeconds(60));
        sessions.flush();
        entityManager.clear();
        RefreshSession persisted = sessions.findById(id).orElseThrow();
        assertThat(persisted.getLastUsedAt()).isEqualTo(CREATED.plusSeconds(60));
        assertThat(persisted.getExpiresAt()).isEqualTo(EXPIRES);
        assertThatThrownBy(() -> RefreshSession.start(user.getId(), CREATED, EXPIRES.plusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tokenDigestLookupAndRotationHistoryRoundTrip() {
        RefreshSession session = newSession(newCustomer());
        byte[] firstDigest = {1, 2, 3, 4};
        RefreshToken first = tokens.saveAndFlush(RefreshToken.issue(
                session.getId(), firstDigest, null, CREATED, EXPIRES));
        long firstId = first.getId();
        firstDigest[0] = 99; // Entity keeps its own copy of the digest.
        entityManager.clear();
        RefreshToken original = tokens.findByTokenHash(new byte[]{1, 2, 3, 4}).orElseThrow();
        assertThat(original.getId()).isEqualTo(firstId);
        assertThat(tokens.findBySessionIdAndConsumedAtIsNullAndRevokedAtIsNull(session.getId()))
                .map(RefreshToken::getId).contains(firstId);

        Instant rotatedAt = CREATED.plusSeconds(120);
        original.consume(rotatedAt);
        tokens.flush(); // Partial unique index requires the former current token to be consumed first.
        RefreshToken next = tokens.saveAndFlush(RefreshToken.issue(
                session.getId(), new byte[]{5, 6, 7, 8}, firstId, rotatedAt, EXPIRES));
        long nextId = next.getId();
        entityManager.clear();

        RefreshToken old = tokens.findById(firstId).orElseThrow();
        RefreshToken current = tokens.findBySessionIdAndConsumedAtIsNullAndRevokedAtIsNull(session.getId()).orElseThrow();
        assertThat(old.getConsumedAt()).isEqualTo(rotatedAt);
        assertThat(old.isUsableAt(rotatedAt)).isFalse();
        assertThat(current.getId()).isEqualTo(nextId);
        assertThat(current.getPreviousTokenId()).isEqualTo(firstId);
        assertThat(current.getExpiresAt()).isEqualTo(EXPIRES);
        assertThat(tokens.findByTokenHash(new byte[]{5, 6, 7, 8})).isPresent();
    }

    @Test
    void revocationPersistsAndCurrentTokenLookupExcludesRevokedToken() {
        RefreshSession session = newSession(newCustomer());
        RefreshToken token = tokens.saveAndFlush(RefreshToken.issue(
                session.getId(), new byte[]{9, 10}, null, CREATED, EXPIRES));
        Instant revokedAt = CREATED.plusSeconds(30);
        session.revoke(revokedAt, "FIXTURE");
        token.revoke(revokedAt);
        entityManager.flush();
        entityManager.clear();
        RefreshSession stored = sessions.findById(session.getId()).orElseThrow();
        RefreshToken revoked = tokens.findById(token.getId()).orElseThrow();
        assertThat(stored.getRevokedAt()).isEqualTo(revokedAt);
        assertThat(stored.getRevokeReason()).isEqualTo("FIXTURE");
        assertThat(stored.isUsableAt(revokedAt)).isFalse();
        assertThat(revoked.getRevokedAt()).isEqualTo(revokedAt);
        assertThat(revoked.isUsableAt(revokedAt)).isFalse();
        assertThat(tokens.findBySessionIdAndConsumedAtIsNullAndRevokedAtIsNull(session.getId())).isEmpty();
    }

    private User newCustomer() {
        return users.saveAndFlush(User.registerCustomer(email(), "fixture-only-digest", "테스트", CREATED));
    }

    private RefreshSession newSession(User user) {
        return sessions.saveAndFlush(RefreshSession.start(user.getId(), CREATED, EXPIRES));
    }

    private String email() {
        return UUID.randomUUID() + "@example.invalid";
    }
}
