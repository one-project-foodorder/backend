package com.foodorder;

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

/** Verifies V1+V2 on an isolated, fresh PostgreSQL 18 database. */
@SpringBootTest
@Testcontainers
class RestaurantSchemaIntegrationTest {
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
    void flywayAppliesV1AndV2InOrder() {
        assertThat(jdbc.queryForList("""
                SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank
                """, String.class)).startsWith("1", "2");
        assertThat(jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public' AND table_name <> 'flyway_schema_history'
                """, String.class)).contains("users", "refresh_sessions", "refresh_tokens",
                        "categories", "restaurants", "restaurant_owners", "addresses", "menus");
    }

    @Test
    void categoriesRequireUniqueNameAndNonnegativeDisplayOrder() {
        long id = category("fixture-category-unique");
        assertThat(id).isPositive();
        assertThat(jdbc.queryForObject("SELECT display_order FROM categories WHERE id = ?", Integer.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT is_active FROM categories WHERE id = ?", Boolean.class, id)).isTrue();
        assertThatThrownBy(() -> category("fixture-category-unique"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_categories_name");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO categories(name, display_order) VALUES (?, -1)", "fixture-negative"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_categories_display_order");
    }

    @Test
    void restaurantRequiresExistingCategoryAndExplicitBoundedPrices() {
        long category = category("fixture-pricing");
        long free = restaurant(category, "fixture-free", 0, 0);
        long maximum = restaurant(category, "fixture-maximum", 20_000, 100_000);
        assertThat(free).isNotEqualTo(maximum);
        assertThatThrownBy(() -> restaurant(category, "fixture-excess-fee", 20_001, 0))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_restaurants_delivery_fee");
        assertThatThrownBy(() -> restaurant(category, "fixture-negative-fee", -1, 0))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_restaurants_delivery_fee");
        assertThatThrownBy(() -> restaurant(category, "fixture-excess-minimum", 0, 100_001))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_restaurants_minimum_order");
        assertThatThrownBy(() -> restaurant(category, "fixture-negative-minimum", 0, -1))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_restaurants_minimum_order");
        assertThatThrownBy(() -> restaurant(-1, "fixture-bad-category", 0, 0))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("restaurants_category_id_fkey");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO restaurants(category_id, name) VALUES (?, ?)", category, "fixture-omitted-prices"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void ownerAssignmentIsOptionalAndOneToOneInBothDirections() {
        long category = category("fixture-assignment");
        long firstRestaurant = restaurant(category, "fixture-first-restaurant", 0, 0);
        long secondRestaurant = restaurant(category, "fixture-second-restaurant", 0, 0);
        long firstOwner = user("owner-one@example.invalid", "OWNER");
        long secondOwner = user("owner-two@example.invalid", "OWNER");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM restaurant_owners WHERE restaurant_id = ?", Long.class, firstRestaurant)).isZero();
        assign(firstOwner, firstRestaurant);
        assertThatThrownBy(() -> assign(firstOwner, secondRestaurant))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("restaurant_owners_pkey");
        assertThatThrownBy(() -> assign(secondOwner, firstRestaurant))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_restaurant_owners_restaurant");
        assign(secondOwner, secondRestaurant);
    }

    @Test
    void addressCanOmitDetailAndMustReferenceExistingUser() {
        long customer = user("address@example.invalid", "CUSTOMER");
        long addressId = jdbc.queryForObject("""
                INSERT INTO addresses(user_id, base_address) VALUES (?, 'fixture-address') RETURNING id
                """, Long.class, customer);
        assertThat(jdbc.queryForObject("SELECT detail_address FROM addresses WHERE id = ?", String.class, addressId)).isNull();
        assertThat(jdbc.queryForObject("SELECT user_id FROM addresses WHERE id = ?", Long.class, addressId)).isEqualTo(customer);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO addresses(user_id, base_address) VALUES (-1, 'fixture-invalid')"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("addresses_user_id_fkey");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM users WHERE id = ?", customer))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("addresses_user_id_fkey");
    }

    @Test
    void menuPriceBoundsAndDefaultStatusAreEnforced() {
        long restaurant = restaurant(category("fixture-menu"), "fixture-menu-restaurant", 0, 0);
        long low = menu(restaurant, "fixture-menu-low", 1);
        long high = menu(restaurant, "fixture-menu-high", 200_000);
        assertThat(low).isNotEqualTo(high);
        assertThat(jdbc.queryForObject("SELECT is_sold_out FROM menus WHERE id = ?", Boolean.class, low)).isFalse();
        assertThat(jdbc.queryForObject("SELECT is_active FROM menus WHERE id = ?", Boolean.class, low)).isTrue();
        assertThat(jdbc.queryForObject("SELECT version FROM menus WHERE id = ?", Long.class, low)).isZero();
        assertThatThrownBy(() -> menu(restaurant, "fixture-menu-zero", 0))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_menus_price");
        assertThatThrownBy(() -> menu(restaurant, "fixture-menu-negative", -1))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_menus_price");
        assertThatThrownBy(() -> menu(restaurant, "fixture-menu-excess", 200_001))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_menus_price");
        assertThatThrownBy(() -> menu(-1, "fixture-menu-no-restaurant", 1))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("menus_restaurant_id_fkey");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM restaurants WHERE id = ?", restaurant))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("menus_restaurant_id_fkey");
    }

    @Test
    void compositeUniqueKeysExistForLaterOrderAndCartForeignKeys() {
        assertThat(jdbc.queryForList("""
                SELECT constraint_name FROM information_schema.table_constraints
                WHERE table_schema = 'public' AND constraint_type = 'UNIQUE'
                  AND constraint_name IN ('uq_addresses_id_user', 'uq_menus_id_restaurant')
                """, String.class)).containsExactlyInAnyOrder("uq_addresses_id_user", "uq_menus_id_restaurant");
    }

    private long category(String name) {
        return jdbc.queryForObject("INSERT INTO categories(name) VALUES (?) RETURNING id", Long.class, name);
    }

    private long restaurant(long category, String name, long fee, long minimum) {
        return jdbc.queryForObject("""
                INSERT INTO restaurants(category_id, name, delivery_fee, minimum_order_amount)
                VALUES (?, ?, ?, ?) RETURNING id
                """, Long.class, category, name, fee, minimum);
    }

    private long user(String email, String role) {
        return jdbc.queryForObject("""
                INSERT INTO users(email, password_hash, nickname, role)
                VALUES (?, 'fixture-only-not-a-real-password-hash', '테스트', ?) RETURNING id
                """, Long.class, email, role);
    }

    private void assign(long owner, long restaurant) {
        jdbc.update("INSERT INTO restaurant_owners(owner_id, restaurant_id) VALUES (?, ?)", owner, restaurant);
    }

    private long menu(long restaurant, String name, long price) {
        return jdbc.queryForObject("""
                INSERT INTO menus(restaurant_id, name, price) VALUES (?, ?, ?) RETURNING id
                """, Long.class, restaurant, name, price);
    }
}
