-- ERD 4.4-4.8 / REST-01~02, MENU-01, AUTH-03, OWN-02~03, ADDR-01.
-- ADR-02/04/05/06/10/11. No seed data or destructive operations.
CREATE TABLE categories (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name VARCHAR(50) NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    display_order INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_categories_name UNIQUE (name),
    CONSTRAINT ck_categories_name CHECK (char_length(btrim(name)) > 0),
    CONSTRAINT ck_categories_display_order CHECK (display_order >= 0)
);
CREATE INDEX ix_categories_active_order_id ON categories (is_active, display_order, id);

CREATE TABLE restaurants (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    category_id BIGINT NOT NULL REFERENCES categories(id),
    name VARCHAR(100) NOT NULL,
    description VARCHAR(1000),
    base_address VARCHAR(255),
    image_url VARCHAR(2048),
    delivery_fee BIGINT NOT NULL,
    minimum_order_amount BIGINT NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deactivated_at TIMESTAMPTZ,
    CONSTRAINT ck_restaurants_name CHECK (char_length(btrim(name)) > 0),
    CONSTRAINT ck_restaurants_delivery_fee CHECK (delivery_fee BETWEEN 0 AND 20000),
    CONSTRAINT ck_restaurants_minimum_order CHECK (minimum_order_amount BETWEEN 0 AND 100000),
    CONSTRAINT ck_restaurants_version CHECK (version >= 0)
);
CREATE INDEX ix_restaurants_active_category_name_id ON restaurants (is_active, category_id, name, id);

CREATE TABLE restaurant_owners (
    owner_id BIGINT PRIMARY KEY REFERENCES users(id),
    restaurant_id BIGINT NOT NULL REFERENCES restaurants(id),
    assigned_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    assigned_by BIGINT REFERENCES users(id),
    CONSTRAINT uq_restaurant_owners_restaurant UNIQUE (restaurant_id)
);
-- Role, active status, assignment permissions and the ongoing-order restriction
-- span tables and are enforced within service transactions, not by this FK alone.

CREATE TABLE addresses (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id),
    postal_code VARCHAR(20),
    base_address VARCHAR(255) NOT NULL,
    detail_address VARCHAR(255),
    provider_ref VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uq_addresses_id_user UNIQUE (id, user_id),
    CONSTRAINT ck_addresses_base_address CHECK (char_length(btrim(base_address)) > 0)
);
CREATE INDEX ix_addresses_user_deleted_id ON addresses (user_id, deleted_at, id);
-- detail_address may be NULL; address-provider and order-specific validation
-- (including whether a detail is necessary) is handled by the service.

CREATE TABLE menus (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    restaurant_id BIGINT NOT NULL REFERENCES restaurants(id),
    name VARCHAR(100) NOT NULL,
    price BIGINT NOT NULL,
    description VARCHAR(1000),
    image_url VARCHAR(2048),
    is_sold_out BOOLEAN NOT NULL DEFAULT FALSE,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deactivated_at TIMESTAMPTZ,
    CONSTRAINT uq_menus_id_restaurant UNIQUE (id, restaurant_id),
    CONSTRAINT ck_menus_name CHECK (char_length(btrim(name)) > 0),
    CONSTRAINT ck_menus_price CHECK (price BETWEEN 1 AND 200000),
    CONSTRAINT ck_menus_version CHECK (version >= 0)
);
CREATE INDEX ix_menus_restaurant_active_soldout_id ON menus (restaurant_id, is_active, is_sold_out, id);
