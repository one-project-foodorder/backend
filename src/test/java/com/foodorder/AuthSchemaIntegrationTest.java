package com.foodorder;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Isolated PostgreSQL, never the local or integrated development DB. */
@SpringBootTest
@Testcontainers
class AuthSchemaIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-bookworm");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestJwtKey.register(registry);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired JdbcTemplate jdbc;

    @Test
    void flywayAppliesVersionOne() {
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM flyway_schema_history
                WHERE version = '1' AND success
                """, Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public' AND table_name IN ('users','refresh_sessions','refresh_tokens')
                """, String.class)).containsExactlyInAnyOrder("users", "refresh_sessions", "refresh_tokens");
    }

    @Test
    void identityAndUniqueCanonicalEmail() {
        long id = user("duplicate@example.invalid", "CUSTOMER", "고객1");
        assertThat(id).isPositive();
        assertThat(user("other@example.invalid", "CUSTOMER", "고객2")).isNotEqualTo(id);
        assertThatThrownBy(() -> user("duplicate@example.invalid", "CUSTOMER", "고객3"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_users_email");
        assertThatThrownBy(() -> user(" Duplicate@example.invalid ", "CUSTOMER", "고객4"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_users_email_normalized");
    }

    @Test
    void rejectsInvalidRoleAndNickname() {
        assertThatThrownBy(() -> user("role@example.invalid", "ROOT", "고객5"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_users_role");
        assertThatThrownBy(() -> user("nickname@example.invalid", "CUSTOMER", "x"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_users_nickname_length");
    }

    @Test
    void sessionExpiryCannotExceedSevenDays() {
        long id = user("session@example.invalid", "CUSTOMER", "고객6");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO refresh_sessions(id, user_id, expires_at)
                VALUES (?, ?, CURRENT_TIMESTAMP + INTERVAL '169 hours')
                """, UUID.randomUUID(), id))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_refresh_sessions_lifetime");
        assertThat(session(id)).isNotNull();
    }

    @Test
    void refreshRotationRequiresOneCurrentTokenAndSameSessionPredecessor() {
        long id = user("rotation@example.invalid", "CUSTOMER", "고객7");
        UUID first = session(id);
        UUID second = session(id);
        long original = token(first, new byte[]{1, 2}, null);
        assertThatThrownBy(() -> token(first, new byte[]{3, 4}, null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_refresh_tokens_one_current");
        jdbc.update("UPDATE refresh_tokens SET consumed_at = CURRENT_TIMESTAMP WHERE id = ?", original);
        long replacement = token(first, new byte[]{5, 6}, original);
        assertThat(replacement).isNotEqualTo(original);
        assertThatThrownBy(() -> token(second, new byte[]{7, 8}, replacement))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_refresh_tokens_previous_session");
        assertThatThrownBy(() -> token(second, new byte[]{5, 6}, null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_refresh_tokens_hash");
    }

    private long user(String email, String role, String nickname) {
        return jdbc.queryForObject("""
                INSERT INTO users(email, password_hash, nickname, role)
                VALUES (?, 'fixture-only-not-a-real-password-hash', ?, ?) RETURNING id
                """, Long.class, email, nickname, role);
    }

    private UUID session(long userId) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO refresh_sessions(id, user_id, expires_at)
                VALUES (?, ?, CURRENT_TIMESTAMP + INTERVAL '168 hours')
                """, id, userId);
        return id;
    }

    private long token(UUID sessionId, byte[] hash, Long previous) {
        return jdbc.queryForObject("""
                INSERT INTO refresh_tokens(session_id, token_hash, previous_token_id, expires_at)
                VALUES (?, ?, ?, CURRENT_TIMESTAMP + INTERVAL '1 hour') RETURNING id
                """, Long.class, sessionId, hash, previous);
    }
}
