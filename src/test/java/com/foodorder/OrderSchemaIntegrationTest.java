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

/** DB constraints only; no payment, authorization or order service is implemented here. */
@SpringBootTest
@Testcontainers
class OrderSchemaIntegrationTest {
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
    void flywayAppliesV1ThroughV3InOrder() {
        assertThat(jdbc.queryForList("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class))
                .startsWith("1", "2", "3");
        assertThat(jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class))
                .contains("users", "refresh_sessions", "refresh_tokens", "categories", "restaurants", "restaurant_owners",
                        "addresses", "menus", "carts", "cart_items", "orders", "order_items", "order_status_history");
    }

    @Test
    void cartIsUniqueAndCannotContainAnotherRestaurantsMenu() {
        Fixture a = fixture();
        Fixture b = fixture();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO carts(user_id) VALUES (?)", a.customer()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_carts_user");
        assertThatThrownBy(() -> cartItem(a.cart(), b.menu(), a.restaurant(), 1))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_cart_items_menu_restaurant");
        assertThatThrownBy(() -> cartItem(a.cart(), b.menu(), b.restaurant(), 1))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_cart_items_cart_restaurant");
        long item = cartItem(a.cart(), a.menu(), a.restaurant(), 30);
        assertThat(item).isPositive();
        assertThatThrownBy(() -> cartItem(a.cart(), a.menu(), a.restaurant(), 1))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_cart_items_cart_menu");
    }

    @Test
    void cartQuantityBoundsAndEmptyCartRestaurantAreEnforced() {
        Fixture f = fixture();
        assertThatThrownBy(() -> cartItem(f.cart(), f.menu(), f.restaurant(), 0))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_cart_items_quantity");
        assertThatThrownBy(() -> cartItem(f.cart(), f.menu(), f.restaurant(), 31))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_cart_items_quantity");
        jdbc.update("UPDATE carts SET restaurant_id = NULL WHERE id = ?", f.cart());
        assertThatThrownBy(() -> cartItem(f.cart(), f.menu(), f.restaurant(), 1))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_cart_items_cart_restaurant");
    }

    @Test
    void orderCannotReferenceAnotherCustomersAddressOrCart() {
        Fixture a = fixture();
        Fixture b = fixture();
        Fixture wrongAddress = new Fixture(a.customer(), a.restaurant(), b.address(), a.cart(), a.menu());
        Fixture wrongCart = new Fixture(a.customer(), a.restaurant(), a.address(), b.cart(), a.menu());
        assertThatThrownBy(() -> order(wrongAddress, UUID.randomUUID(), 0, 1000, 0, 0, 1000))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_orders_address_customer");
        assertThatThrownBy(() -> order(wrongCart, UUID.randomUUID(), 0, 1000, 0, 0, 1000))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_orders_cart_customer");
    }

    @Test
    void orderAmountMustMatchServerFormulaAndSubtotalMinimum() {
        Fixture f = fixture();
        assertThatThrownBy(() -> order(f, UUID.randomUUID(), 0, 10_000, 2_000, 0, 11_999))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_orders_total_formula");
        assertThatThrownBy(() -> order(f, UUID.randomUUID(), 0, 14_000, 2_000, 15_000, 16_000))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_orders_subtotal_minimum");
        assertThatThrownBy(() -> order(f, UUID.randomUUID(), 0, 1_000_000, 1, 0, 1_000_001))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_orders_total");
        assertThat(order(f, UUID.randomUUID(), 0, 980_000, 20_000, 100_000, 1_000_000)).isPositive();
    }

    @Test
    void logicalRequestAndActiveCartRevisionAreUniqueIndependently() {
        Fixture f = fixture();
        UUID key = UUID.randomUUID();
        long existing = order(f, key, 0, 1000, 0, 0, 1000);
        assertThatThrownBy(() -> order(f, key, 1, 1000, 0, 0, 1000))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_orders_customer_request");
        assertThatThrownBy(() -> order(f, UUID.randomUUID(), 0, 1000, 0, 0, 1000))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_orders_one_active_cart_revision");
        assertThatThrownBy(() -> jdbc.update("UPDATE orders SET creation_request_hash = NULL WHERE id = ?", existing))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("creation_request_hash");
        assertThatThrownBy(() -> jdbc.update("UPDATE orders SET creation_request_hash = decode('', 'hex') WHERE id = ?", existing))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_orders_request_hash");
        jdbc.update("UPDATE orders SET status = 'CANCELED', terminated_at = CURRENT_TIMESTAMP WHERE id = ?", existing);
        // Only the DB's active-order constraint is tested. Unresolved payment still must block reorder in the service.
        assertThat(order(f, UUID.randomUUID(), 0, 1000, 0, 0, 1000)).isNotEqualTo(existing);
    }

    @Test
    void orderItemMustMatchBothOrderAndMenuRestaurantAndLineAmount() {
        Fixture a = fixture();
        Fixture b = fixture();
        long order = order(a, UUID.randomUUID(), 0, 2000, 0, 0, 2000);
        long item = cartItem(a.cart(), a.menu(), a.restaurant(), 2);
        assertThatThrownBy(() -> orderItem(order, a.restaurant(), b.menu(), item, 1000, 2, 2000))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_order_items_menu_restaurant");
        assertThatThrownBy(() -> orderItem(order, b.restaurant(), b.menu(), item, 1000, 2, 2000))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_order_items_order_restaurant");
        assertThatThrownBy(() -> orderItem(order, a.restaurant(), a.menu(), item, 1000, 2, 1999))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_order_items_line_amount");
        assertThatThrownBy(() -> orderItem(order, a.restaurant(), a.menu(), item, 1000, 31, 31_000))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_order_items_quantity");
        orderItem(order, a.restaurant(), a.menu(), item, 1000, 2, 2000);
        assertThatThrownBy(() -> orderItem(order, a.restaurant(), a.menu(), item, 1000, 2, 2000))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_order_items_order_menu");
    }

    @Test
    void sourceChangesAndCartItemRemovalDoNotAlterOrderSnapshots() {
        Fixture f = fixture();
        long item = cartItem(f.cart(), f.menu(), f.restaurant(), 2);
        long order = order(f, UUID.randomUUID(), 0, 2000, 500, 1000, 2500);
        long snapshot = orderItem(order, f.restaurant(), f.menu(), item, 1000, 2, 2000);
        jdbc.update("UPDATE menus SET name = 'changed-menu', price = 1500 WHERE id = ?", f.menu());
        jdbc.update("UPDATE restaurants SET name = 'changed-restaurant', delivery_fee = 900, minimum_order_amount = 2000 WHERE id = ?", f.restaurant());
        jdbc.update("UPDATE addresses SET base_address = 'changed-address' WHERE id = ?", f.address());
        jdbc.update("DELETE FROM cart_items WHERE id = ?", item);
        jdbc.update("UPDATE carts SET restaurant_id = NULL, version = 1 WHERE id = ?", f.cart());
        assertThat(jdbc.queryForObject("SELECT unit_price_snapshot FROM order_items WHERE id = ?", Long.class, snapshot)).isEqualTo(1000L);
        assertThat(jdbc.queryForObject("SELECT source_cart_item_id FROM order_items WHERE id = ?", Long.class, snapshot)).isEqualTo(item);
        assertThat(jdbc.queryForObject("SELECT restaurant_name_snapshot FROM orders WHERE id = ?", String.class, order)).isEqualTo("fixture-restaurant");
        assertThat(jdbc.queryForObject("SELECT base_address_snapshot FROM orders WHERE id = ?", String.class, order)).isEqualTo("fixture-address");
        assertThat(jdbc.queryForObject("SELECT total_amount FROM orders WHERE id = ?", Long.class, order)).isEqualTo(2500L);
        assertThat(jdbc.queryForObject("SELECT minimum_order_amount_snapshot FROM orders WHERE id = ?", Long.class, order)).isEqualTo(1000L);
    }

    @Test
    void terminationIntentAndStatusTimestampsMustBeConsistent() {
        Fixture f = fixture();
        long order = order(f, UUID.randomUUID(), 0, 1000, 0, 0, 1000);
        assertThatThrownBy(() -> jdbc.update("UPDATE orders SET termination_target = 'CANCELED' WHERE id = ?", order))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_orders_termination_intent");
        assertThatThrownBy(() -> jdbc.update("UPDATE orders SET status = 'UNKNOWN' WHERE id = ?", order))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_orders_status");
        assertThatThrownBy(() -> jdbc.update("UPDATE orders SET status = 'COMPLETED' WHERE id = ?", order))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_orders_completed_at");
        assertThatThrownBy(() -> jdbc.update("UPDATE orders SET status = 'REJECTED' WHERE id = ?", order))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_orders_terminated_at");
        assertThat(jdbc.update("""
                UPDATE orders SET termination_requested_at = CURRENT_TIMESTAMP, termination_requested_by = ?,
                termination_target = 'CANCELED' WHERE id = ?
                """, f.customer(), order)).isEqualTo(1);
    }

    @Test
    void orderHistoryRequiresLegalSingleRowTransition() {
        Fixture f = fixture();
        long order = order(f, UUID.randomUUID(), 0, 1000, 0, 0, 1000);
        history(order, null, "PENDING");
        history(order, "PENDING", "ACCEPTED");
        assertThatThrownBy(() -> history(order, null, "COMPLETED"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_order_history_transition");
        assertThatThrownBy(() -> history(order, "PENDING", "DELIVERING"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_order_history_transition");
        // Actual current order status and payment state are deliberately not asserted by the row constraint.
    }

    private record Fixture(long customer, long restaurant, long address, long cart, long menu) {}

    private Fixture fixture() {
        String unique = UUID.randomUUID().toString();
        long user = jdbc.queryForObject("INSERT INTO users(email,password_hash,nickname,role) VALUES (?,'fixture-only-hash','테스트','CUSTOMER') RETURNING id", Long.class, unique + "@example.invalid");
        long category = jdbc.queryForObject("INSERT INTO categories(name) VALUES (?) RETURNING id", Long.class, "fixture-" + unique);
        long restaurant = jdbc.queryForObject("INSERT INTO restaurants(category_id,name,delivery_fee,minimum_order_amount) VALUES (?,'fixture-restaurant',500,1000) RETURNING id", Long.class, category);
        long address = jdbc.queryForObject("INSERT INTO addresses(user_id,base_address) VALUES (?,'fixture-address') RETURNING id", Long.class, user);
        long cart = jdbc.queryForObject("INSERT INTO carts(user_id,restaurant_id) VALUES (?,?) RETURNING id", Long.class, user, restaurant);
        long menu = jdbc.queryForObject("INSERT INTO menus(restaurant_id,name,price) VALUES (?,'fixture-menu',1000) RETURNING id", Long.class, restaurant);
        return new Fixture(user, restaurant, address, cart, menu);
    }

    private long cartItem(long cart, long menu, long restaurant, int quantity) {
        return jdbc.queryForObject("INSERT INTO cart_items(cart_id,menu_id,restaurant_id,quantity) VALUES (?,?,?,?) RETURNING id", Long.class, cart, menu, restaurant, quantity);
    }

    private long order(Fixture f, UUID key, long revision, long subtotal, long fee, long min, long total) {
        return jdbc.queryForObject("""
                INSERT INTO orders(order_number,customer_id,restaurant_id,address_id,source_cart_id,source_cart_version,
                    creation_request_id,creation_request_hash,status,restaurant_name_snapshot,base_address_snapshot,
                    subtotal_amount,delivery_fee_snapshot,minimum_order_amount_snapshot,total_amount)
                VALUES (?,?,?,?,?,?,?,?,'PENDING','fixture-restaurant','fixture-address',?,?,?,?) RETURNING id
                """, Long.class, "fixture-" + UUID.randomUUID(), f.customer(), f.restaurant(), f.address(), f.cart(), revision,
                key, new byte[]{1, 2}, subtotal, fee, min, total);
    }

    private long orderItem(long order, long restaurant, long menu, long source, long price, int quantity, long amount) {
        return jdbc.queryForObject("""
                INSERT INTO order_items(order_id,restaurant_id,menu_id,menu_name_snapshot,unit_price_snapshot,
                    quantity,line_amount,source_cart_item_id,source_cart_item_version)
                VALUES (?,?,?,'fixture-menu',?,?,?,?,0) RETURNING id
                """, Long.class, order, restaurant, menu, price, quantity, amount, source);
    }

    private void history(long order, String from, String to) {
        jdbc.update("INSERT INTO order_status_history(order_id,from_status,to_status) VALUES (?,?,?)", order, from, to);
    }
}
