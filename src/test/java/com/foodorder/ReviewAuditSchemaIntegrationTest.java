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

/** Relational constraints and visibility predicate only, not API authorization or audit service. */
@SpringBootTest
@Testcontainers
class ReviewAuditSchemaIntegrationTest {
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
    void flywayAppliesAllFiveVersionsAndEighteenTables() {
        assertThat(jdbc.queryForList("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class))
                .startsWith("1", "2", "3", "4", "5");
        assertThat(jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema='public' AND table_name<>'flyway_schema_history'", String.class))
                .contains("users", "refresh_sessions", "refresh_tokens", "categories", "restaurants", "restaurant_owners",
                        "addresses", "menus", "carts", "cart_items", "orders", "order_items", "order_status_history",
                        "payments", "payment_attempts", "idempotency_requests", "reviews", "management_audit_logs");
    }

    @Test
    void reviewsRequireValidRatingAndAllowMissingContent() {
        Fixture f = fixture();
        assertThatThrownBy(() -> review(f.order(), 0, null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_reviews_rating");
        assertThatThrownBy(() -> review(f.order(), 6, null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_reviews_rating");
        assertThatThrownBy(() -> review(f.order(), null, null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> review(f.order(), 5, "가".repeat(1001)))
                .isInstanceOf(DataIntegrityViolationException.class);
        long r = review(f.order(), 5, null);
        assertThat(jdbc.queryForObject("SELECT content IS NULL FROM reviews WHERE id=?", Boolean.class, r)).isTrue();
        assertThat(jdbc.update("UPDATE reviews SET content=? WHERE id=?", "가".repeat(1000), r)).isEqualTo(1);
    }

    @Test
    void sameOrderCannotBeReviewedAgainEvenAfterLogicalDeletion() {
        Fixture f = fixture();
        long r = review(f.order(), 5, "fixture");
        assertThatThrownBy(() -> review(f.order(), 3, null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_reviews_order");
        jdbc.update("UPDATE reviews SET deleted_at=CURRENT_TIMESTAMP,version=version+1 WHERE id=?", r);
        assertThatThrownBy(() -> review(f.order(), 3, null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_reviews_order");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reviews WHERE order_id=?", Long.class, f.order())).isEqualTo(1L);
    }

    @Test
    void hiddenReviewRequiresCompleteMetadataAndUnhideClearsCurrentFields() {
        Fixture f = fixture();
        long r = review(f.order(), 4, null);
        assertThatThrownBy(() -> jdbc.update("UPDATE reviews SET is_hidden=TRUE WHERE id=?", r))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_reviews_hidden_fields");
        assertThatThrownBy(() -> hide(r, f.admin(), "   "))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_reviews_hidden_fields");
        hide(r, f.admin(), "fixture reason");
        jdbc.update("UPDATE reviews SET content='fixture edit',rating=3,version=version+1 WHERE id=?", r);
        assertThat(jdbc.queryForObject("SELECT is_hidden FROM reviews WHERE id=?", Boolean.class, r)).isTrue();
        assertThatThrownBy(() -> jdbc.update("UPDATE reviews SET is_hidden=FALSE WHERE id=?", r))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_reviews_hidden_fields");
        assertThat(jdbc.update("UPDATE reviews SET is_hidden=FALSE,hidden_at=NULL,hidden_by=NULL,hidden_reason=NULL,version=version+1 WHERE id=?", r)).isEqualTo(1);
    }

    @Test
    void visibilityPredicateExcludesHiddenAndDeletedRowsFromAggregate() {
        Fixture a = fixture();
        long secondOrder = order(a.customer(), a.restaurant(), a.address(), a.cart(), 1);
        long first = review(a.order(), 5, null);
        long second = review(secondOrder, 3, null);
        assertThat(publicCount(a.restaurant())).isEqualTo(2L);
        assertThat(publicAverage(a.restaurant())).isEqualTo(4.0);
        hide(first, a.admin(), "fixture reason");
        assertThat(publicCount(a.restaurant())).isEqualTo(1L);
        assertThat(publicAverage(a.restaurant())).isEqualTo(3.0);
        jdbc.update("UPDATE reviews SET deleted_at=CURRENT_TIMESTAMP WHERE id=?", second);
        assertThat(publicCount(a.restaurant())).isZero();
        assertThat(publicAverage(a.restaurant())).isNull();
    }

    @Test
    void reviewsRequireExistingOrderAndNonnegativeVersion() {
        assertThatThrownBy(() -> review(-1L, 5, null)).isInstanceOf(DataIntegrityViolationException.class);
        long r = review(fixture().order(), 5, null);
        assertThatThrownBy(() -> jdbc.update("UPDATE reviews SET version=-1 WHERE id=?", r))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_reviews_version");
    }

    @Test
    void auditRecordsRetainReasonAndStructuredBeforeAfter() {
        Fixture f = fixture();
        long id = audit(f.admin(), "REVIEW_HIDE", "REVIEW", 123, "{\"isHidden\":false}", "{\"isHidden\":true}", "fixture reason");
        assertThat(jdbc.queryForObject("SELECT reason_text FROM management_audit_logs WHERE id=?", String.class, id)).isEqualTo("fixture reason");
        assertThat(jdbc.queryForObject("SELECT (before_value->>'isHidden')::boolean FROM management_audit_logs WHERE id=?", Boolean.class, id)).isFalse();
        assertThat(jdbc.queryForObject("SELECT (after_value->>'isHidden')::boolean FROM management_audit_logs WHERE id=?", Boolean.class, id)).isTrue();
        assertThat(audit(f.admin(), "REVIEW_UNHIDE", "REVIEW", 123, null, null, "가".repeat(500))).isPositive();
        // target_id is intentionally polymorphic: target existence/authorization is a service rule.
    }

    @Test
    void auditRejectsInvalidActorTargetPayloadAndReason() {
        Fixture f = fixture();
        assertThatThrownBy(() -> audit(-1L, "REVIEW_HIDE", "REVIEW", 1, null, null, "fixture"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> audit(f.admin(), "", "REVIEW", 1, null, null, "fixture"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_audit_action");
        assertThatThrownBy(() -> audit(f.admin(), "REVIEW_HIDE", " ", 1, null, null, "fixture"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_audit_target_type");
        assertThatThrownBy(() -> audit(f.admin(), "REVIEW_HIDE", "REVIEW", 0, null, null, "fixture"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_audit_target_id");
        assertThatThrownBy(() -> audit(f.admin(), "REVIEW_HIDE", "REVIEW", 1, "[]", null, "fixture"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_audit_before_object");
        assertThatThrownBy(() -> audit(f.admin(), "REVIEW_HIDE", "REVIEW", 1, null, "true", "fixture"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_audit_after_object");
        assertThatThrownBy(() -> audit(f.admin(), "REVIEW_HIDE", "REVIEW", 1, null, null, "   "))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_audit_reason_text");
        assertThatThrownBy(() -> audit(f.admin(), "REVIEW_HIDE", "REVIEW", 1, null, null, "가".repeat(501)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private record Fixture(long customer, long restaurant, long address, long cart, long order, long admin) {}

    private long user(String role) {
        return jdbc.queryForObject("INSERT INTO users(email,password_hash,nickname,role) VALUES (?,'fixture-only-hash','테스트',?) RETURNING id", Long.class, UUID.randomUUID()+"@example.invalid", role);
    }

    private Fixture fixture() {
        long customer = user("CUSTOMER");
        long admin = user("ADMIN");
        long category = jdbc.queryForObject("INSERT INTO categories(name) VALUES (?) RETURNING id", Long.class, "fixture-"+UUID.randomUUID());
        long restaurant = jdbc.queryForObject("INSERT INTO restaurants(category_id,name,delivery_fee,minimum_order_amount) VALUES (?,'fixture-restaurant',500,1000) RETURNING id", Long.class, category);
        long address = jdbc.queryForObject("INSERT INTO addresses(user_id,base_address) VALUES (?,'fixture-address') RETURNING id", Long.class, customer);
        long cart = jdbc.queryForObject("INSERT INTO carts(user_id,restaurant_id) VALUES (?,?) RETURNING id", Long.class, customer, restaurant);
        return new Fixture(customer, restaurant, address, cart, order(customer, restaurant, address, cart, 0), admin);
    }

    private long order(long customer, long restaurant, long address, long cart, long revision) {
        return jdbc.queryForObject("""
                INSERT INTO orders(order_number,customer_id,restaurant_id,address_id,source_cart_id,source_cart_version,
                    creation_request_id,creation_request_hash,status,restaurant_name_snapshot,base_address_snapshot,
                    subtotal_amount,delivery_fee_snapshot,minimum_order_amount_snapshot,total_amount,completed_at)
                VALUES (?,?,?,?,?,?,?,?,'COMPLETED','fixture-restaurant','fixture-address',1000,500,1000,1500,CURRENT_TIMESTAMP) RETURNING id
                """, Long.class, "fixture-"+UUID.randomUUID(), customer, restaurant, address, cart, revision, UUID.randomUUID(), new byte[]{1});
    }

    private long review(long order, Integer rating, String content) {
        return jdbc.queryForObject("INSERT INTO reviews(order_id,rating,content) VALUES (?,?,?) RETURNING id", Long.class, order, rating, content);
    }

    private void hide(long id, long admin, String reason) {
        jdbc.update("UPDATE reviews SET is_hidden=TRUE,hidden_at=CURRENT_TIMESTAMP,hidden_by=?,hidden_reason=?,version=version+1 WHERE id=?", admin, reason, id);
    }

    private long publicCount(long restaurant) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM reviews r JOIN orders o ON o.id=r.order_id WHERE o.restaurant_id=? AND NOT r.is_hidden AND r.deleted_at IS NULL", Long.class, restaurant);
    }

    private Double publicAverage(long restaurant) {
        return jdbc.queryForObject("SELECT AVG(r.rating) FROM reviews r JOIN orders o ON o.id=r.order_id WHERE o.restaurant_id=? AND NOT r.is_hidden AND r.deleted_at IS NULL", Double.class, restaurant);
    }

    private long audit(long actor, String action, String target, long targetId, String before, String after, String reason) {
        return jdbc.queryForObject("INSERT INTO management_audit_logs(actor_id,action,target_type,target_id,before_value,after_value,reason_text) VALUES (?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb),?) RETURNING id", Long.class, actor, action, target, targetId, before, after, reason);
    }
}
