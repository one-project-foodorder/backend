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

/** Isolated relational integrity tests. No actual PG requests or credentials. */
@SpringBootTest
@Testcontainers
class PaymentSchemaIntegrationTest {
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
    void flywayAppliesV1ThroughV4InOrder() {
        assertThat(jdbc.queryForList("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class))
                .startsWith("1", "2", "3", "4");
        assertThat(jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class))
                .contains("users", "refresh_sessions", "refresh_tokens", "categories", "restaurants", "restaurant_owners",
                        "addresses", "menus", "carts", "cart_items", "orders", "order_items", "order_status_history",
                        "payments", "idempotency_requests", "payment_attempts");
    }

    @Test
    void paymentIsUniquePerOrderAndLiveEnvironmentIsForbidden() {
        Fixture f = fixture();
        assertThatThrownBy(() -> payment(f.order(), "LIVE", 1500))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payments_environment");
        assertThat(payment(f.order(), "TEST", 1500)).isPositive();
        assertThatThrownBy(() -> payment(f.order(), "SIMULATED", 1500))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_payments_order");
    }

    @Test
    void invalidPaymentAmountsAreRejected() {
        Fixture f = fixture();
        assertThatThrownBy(() -> payment(f.order(), "TEST", 0))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payments_expected_amount");
        assertThatThrownBy(() -> payment(f.order(), "TEST", 1000001))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payments_expected_amount");
        long p = payment(f.order(), "TEST", 1500);
        assertThatThrownBy(() -> approve(p, 1400, "ref-" + UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payments_approved_amount");
        assertThatThrownBy(() -> jdbc.update("UPDATE payments SET canceled_amount=1 WHERE id=?", p))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payments_canceled_amount");
        approve(p, 1500, "ref-" + UUID.randomUUID());
        assertThatThrownBy(() -> jdbc.update("UPDATE payments SET canceled_amount=1501 WHERE id=?", p))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payments_canceled_amount");
    }

    @Test
    void approvalRequiresVerifiedFieldsAndCancellationRequiresFullAmount() {
        long p = payment(fixture().order(), "TEST", 1500);
        assertThatThrownBy(() -> jdbc.update("UPDATE payments SET status='APPROVED' WHERE id=?", p))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payments_approved_status");
        assertThatThrownBy(() -> jdbc.update("UPDATE payments SET approved_at=CURRENT_TIMESTAMP WHERE id=?", p))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payments_approval_fields");
        approve(p, 1500, "ref-" + UUID.randomUUID());
        jdbc.update("UPDATE payments SET status='CANCEL_PENDING' WHERE id=?", p);
        assertThatThrownBy(() -> jdbc.update("UPDATE payments SET status='CANCELED',canceled_amount=1499,canceled_at=CURRENT_TIMESTAMP WHERE id=?", p))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payments_canceled_status");
        assertThat(jdbc.update("UPDATE payments SET status='CANCELED',canceled_amount=1500,canceled_at=CURRENT_TIMESTAMP WHERE id=?", p)).isEqualTo(1);
    }

    @Test
    void approvedReferenceIsUniquePerProviderAndEnvironment() {
        long p = payment(fixture().order(), "TEST", 1500);
        long q = payment(fixture().order(), "TEST", 1500);
        long r = payment(fixture().order(), "SIMULATED", 1500);
        String ref = "reference-" + UUID.randomUUID();
        approve(p, 1500, ref);
        assertThatThrownBy(() -> approve(q, 1500, ref))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_payments_approved_reference");
        approve(r, 1500, ref);
    }

    @Test
    void idempotencyKeyIsScopedByActorAndOperation() {
        Fixture a = fixture();
        Fixture b = fixture();
        UUID key = UUID.randomUUID();
        assertThat(request(a, "PAYMENT_CONFIRM", key, new byte[]{1}, "IN_PROGRESS")).isPositive();
        assertThatThrownBy(() -> request(a, "PAYMENT_CONFIRM", key, new byte[]{2}, "IN_PROGRESS"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_idempotency_actor_operation_key");
        assertThat(request(a, "PAYMENT_START", key, new byte[]{1}, "IN_PROGRESS")).isPositive();
        assertThat(request(b, "PAYMENT_CONFIRM", key, new byte[]{1}, "IN_PROGRESS")).isPositive();
    }

    @Test
    void idempotencyOperationStateAndHashAreChecked() {
        Fixture f = fixture();
        assertThatThrownBy(() -> request(f, "INVALID", UUID.randomUUID(), new byte[]{1}, "IN_PROGRESS"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_idempotency_operation");
        assertThatThrownBy(() -> request(f, "PAYMENT_CONFIRM", UUID.randomUUID(), new byte[]{1}, "INVALID"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_idempotency_state");
        assertThatThrownBy(() -> request(f, "PAYMENT_CONFIRM", UUID.randomUUID(), new byte[0], "IN_PROGRESS"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_idempotency_hash");
    }

    @Test
    void unresolvedMutationIsUniqueButQueriesAndOtherPaymentsAreAllowed() {
        long p = payment(fixture().order(), "TEST", 1500);
        long q = payment(fixture().order(), "TEST", 1500);
        long original = attempt(p, "APPROVE", UUID.randomUUID(), "STARTED", null, null);
        assertThatThrownBy(() -> attempt(p, "CANCEL", UUID.randomUUID(), "STARTED", null, null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_payment_attempts_one_unresolved_mutation");
        jdbc.update("UPDATE payment_attempts SET result='UNKNOWN' WHERE id=?", original);
        assertThatThrownBy(() -> attempt(p, "APPROVE", UUID.randomUUID(), "STARTED", null, null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_payment_attempts_one_unresolved_mutation");
        assertThat(attempt(p, "QUERY", UUID.randomUUID(), "STARTED", original, null)).isPositive();
        assertThat(attempt(p, "QUERY", UUID.randomUUID(), "UNKNOWN", original, null)).isPositive();
        assertThat(attempt(q, "APPROVE", UUID.randomUUID(), "STARTED", null, null)).isPositive();
        jdbc.update("UPDATE payment_attempts SET result='FAILED',finished_at=CURRENT_TIMESTAMP WHERE id=?", original);
        assertThat(attempt(p, "APPROVE", UUID.randomUUID(), "STARTED", original, null)).isPositive();
    }

    @Test
    void attemptReferencesMustBeValidAndParentMustBelongToSamePayment() {
        Fixture f = fixture();
        long p = payment(f.order(), "TEST", 1500);
        long q = payment(fixture().order(), "TEST", 1500);
        long request = request(f, "PAYMENT_CONFIRM", UUID.randomUUID(), new byte[]{1}, "IN_PROGRESS");
        UUID key = UUID.randomUUID();
        long parent = attempt(p, "APPROVE", key, "FAILED", null, request);
        assertThatThrownBy(() -> attempt(p, "QUERY", key, "SUCCEEDED", parent, request))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_payment_attempts_request");
        assertThatThrownBy(() -> attempt(q, "QUERY", UUID.randomUUID(), "SUCCEEDED", parent, null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_payment_attempts_parent_payment");
        assertThatThrownBy(() -> attempt(p, "QUERY", UUID.randomUUID(), "SUCCEEDED", parent, -1L))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE payment_attempts SET parent_attempt_id=id WHERE id=?", parent))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payment_attempts_not_self_parent");
        assertThat(attempt(p, "QUERY", UUID.randomUUID(), "SUCCEEDED", parent, request)).isPositive();
    }

    @Test
    void attemptOperationResultAndAmountsAreChecked() {
        long p = payment(fixture().order(), "TEST", 1500);
        assertThatThrownBy(() -> attempt(p, "INVALID", UUID.randomUUID(), "STARTED", null, null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payment_attempts_operation");
        assertThatThrownBy(() -> attempt(p, "QUERY", UUID.randomUUID(), "INVALID", null, null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payment_attempts_result");
        long a = attempt(p, "QUERY", UUID.randomUUID(), "SUCCEEDED", null, null);
        assertThatThrownBy(() -> jdbc.update("UPDATE payment_attempts SET requested_amount=-1 WHERE id=?", a))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payment_attempts_requested_amount");
        assertThatThrownBy(() -> jdbc.update("UPDATE payment_attempts SET confirmed_amount=-1 WHERE id=?", a))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payment_attempts_confirmed_amount");
    }

    private record Fixture(long actor, long order) {}

    private Fixture fixture() {
        String unique = UUID.randomUUID().toString();
        long user = jdbc.queryForObject("INSERT INTO users(email,password_hash,nickname,role) VALUES (?,'fixture-only-hash','테스트','CUSTOMER') RETURNING id", Long.class, unique + "@example.invalid");
        long category = jdbc.queryForObject("INSERT INTO categories(name) VALUES (?) RETURNING id", Long.class, "fixture-" + unique);
        long restaurant = jdbc.queryForObject("INSERT INTO restaurants(category_id,name,delivery_fee,minimum_order_amount) VALUES (?,'fixture-restaurant',500,1000) RETURNING id", Long.class, category);
        long address = jdbc.queryForObject("INSERT INTO addresses(user_id,base_address) VALUES (?,'fixture-address') RETURNING id", Long.class, user);
        long cart = jdbc.queryForObject("INSERT INTO carts(user_id,restaurant_id) VALUES (?,?) RETURNING id", Long.class, user, restaurant);
        long order = jdbc.queryForObject("""
                INSERT INTO orders(order_number,customer_id,restaurant_id,address_id,source_cart_id,source_cart_version,
                    creation_request_id,creation_request_hash,status,restaurant_name_snapshot,base_address_snapshot,
                    subtotal_amount,delivery_fee_snapshot,minimum_order_amount_snapshot,total_amount)
                VALUES (?,?,?,?,?,0,?,?,'PENDING','fixture-restaurant','fixture-address',1000,500,1000,1500) RETURNING id
                """, Long.class, "fixture-" + unique, user, restaurant, address, cart, UUID.randomUUID(), new byte[]{1});
        return new Fixture(user, order);
    }

    private long payment(long order, String environment, long amount) {
        return jdbc.queryForObject("INSERT INTO payments(order_id,provider,environment,status,expected_amount) VALUES (?,'fixture-provider',?,'READY',?) RETURNING id", Long.class, order, environment, amount);
    }

    private void approve(long payment, long amount, String ref) {
        jdbc.update("UPDATE payments SET status='APPROVED',approved_amount=?,approved_provider_payment_id=?,approved_at=CURRENT_TIMESTAMP WHERE id=?", amount, ref, payment);
    }

    private long request(Fixture f, String operation, UUID key, byte[] hash, String state) {
        return jdbc.queryForObject("INSERT INTO idempotency_requests(actor_id,operation,client_key,request_hash,order_id,state) VALUES (?,?,?,?,?,?) RETURNING id", Long.class, f.actor(), operation, key, hash, f.order(), state);
    }

    private long attempt(long payment, String operation, UUID key, String result, Long parent, Long request) {
        return jdbc.queryForObject("INSERT INTO payment_attempts(payment_id,operation,request_id,result,parent_attempt_id,idempotency_request_id) VALUES (?,?,?,?,?,?) RETURNING id", Long.class, payment, operation, key, result, parent, request);
    }
}
