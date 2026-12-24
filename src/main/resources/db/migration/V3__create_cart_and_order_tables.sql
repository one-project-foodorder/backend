-- ERD 4.9-4.13 / CART-01, ORD-01~02, OWN-01 / ADR-06, ADR-09, ADR-11.
-- Cross-row quantities, current prices, authorization, payment and transition transactions
-- require later service enforcement. This migration adds only schema and row constraints.
CREATE TABLE carts (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id),
    restaurant_id BIGINT REFERENCES restaurants(id),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_carts_user UNIQUE (user_id),
    CONSTRAINT uq_carts_id_restaurant UNIQUE (id, restaurant_id),
    CONSTRAINT uq_carts_id_user UNIQUE (id, user_id),
    CONSTRAINT ck_carts_version CHECK (version >= 0)
);

CREATE TABLE cart_items (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    cart_id BIGINT NOT NULL,
    menu_id BIGINT NOT NULL,
    restaurant_id BIGINT NOT NULL,
    quantity INTEGER NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_cart_items_cart_menu UNIQUE (cart_id, menu_id),
    CONSTRAINT fk_cart_items_cart_restaurant FOREIGN KEY (cart_id, restaurant_id) REFERENCES carts(id, restaurant_id),
    CONSTRAINT fk_cart_items_menu_restaurant FOREIGN KEY (menu_id, restaurant_id) REFERENCES menus(id, restaurant_id),
    CONSTRAINT ck_cart_items_quantity CHECK (quantity BETWEEN 1 AND 30),
    CONSTRAINT ck_cart_items_version CHECK (version >= 0)
);
CREATE INDEX ix_cart_items_menu_restaurant ON cart_items (menu_id, restaurant_id);

CREATE TABLE orders (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_number VARCHAR(64) NOT NULL,
    customer_id BIGINT NOT NULL REFERENCES users(id),
    restaurant_id BIGINT NOT NULL REFERENCES restaurants(id),
    address_id BIGINT NOT NULL,
    source_cart_id BIGINT NOT NULL,
    source_cart_version BIGINT NOT NULL,
    creation_request_id UUID NOT NULL,
    creation_request_hash BYTEA NOT NULL,
    status VARCHAR(20) NOT NULL,
    restaurant_name_snapshot VARCHAR(100) NOT NULL,
    postal_code_snapshot VARCHAR(20),
    base_address_snapshot VARCHAR(255) NOT NULL,
    detail_address_snapshot VARCHAR(255),
    subtotal_amount BIGINT NOT NULL,
    delivery_fee_snapshot BIGINT NOT NULL,
    minimum_order_amount_snapshot BIGINT NOT NULL,
    total_amount BIGINT NOT NULL,
    termination_requested_at TIMESTAMPTZ,
    termination_requested_by BIGINT REFERENCES users(id),
    termination_target VARCHAR(20),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,
    terminated_at TIMESTAMPTZ,
    CONSTRAINT uq_orders_number UNIQUE (order_number),
    CONSTRAINT uq_orders_customer_request UNIQUE (customer_id, creation_request_id),
    CONSTRAINT uq_orders_id_restaurant UNIQUE (id, restaurant_id),
    CONSTRAINT fk_orders_address_customer FOREIGN KEY (address_id, customer_id) REFERENCES addresses(id, user_id),
    CONSTRAINT fk_orders_cart_customer FOREIGN KEY (source_cart_id, customer_id) REFERENCES carts(id, user_id),
    CONSTRAINT ck_orders_versions CHECK (source_cart_version >= 0 AND version >= 0),
    CONSTRAINT ck_orders_request_hash CHECK (octet_length(creation_request_hash) > 0),
    CONSTRAINT ck_orders_status CHECK (status IN ('PENDING', 'ACCEPTED', 'PREPARING', 'DELIVERING', 'COMPLETED', 'CANCELED', 'REJECTED')),
    CONSTRAINT ck_orders_subtotal CHECK (subtotal_amount BETWEEN 1 AND 1000000),
    CONSTRAINT ck_orders_delivery_fee CHECK (delivery_fee_snapshot BETWEEN 0 AND 20000),
    CONSTRAINT ck_orders_minimum_order CHECK (minimum_order_amount_snapshot BETWEEN 0 AND 100000),
    CONSTRAINT ck_orders_total CHECK (total_amount BETWEEN 1 AND 1000000),
    CONSTRAINT ck_orders_total_formula CHECK (total_amount = subtotal_amount + delivery_fee_snapshot),
    CONSTRAINT ck_orders_subtotal_minimum CHECK (subtotal_amount >= minimum_order_amount_snapshot),
    CONSTRAINT ck_orders_termination_intent CHECK (
        (termination_requested_at IS NULL AND termination_requested_by IS NULL AND termination_target IS NULL)
        OR (termination_requested_at IS NOT NULL AND termination_requested_by IS NOT NULL
            AND termination_target IS NOT NULL AND termination_target IN ('CANCELED', 'REJECTED'))
    ),
    CONSTRAINT ck_orders_completed_at CHECK ((status = 'COMPLETED') = (completed_at IS NOT NULL)),
    CONSTRAINT ck_orders_terminated_at CHECK ((status IN ('CANCELED', 'REJECTED')) = (terminated_at IS NOT NULL))
);
-- The cart may later switch restaurants; its original restaurant is a historical snapshot.
-- A different request key cannot open a second active order for the same cart revision.
CREATE UNIQUE INDEX uq_orders_one_active_cart_revision ON orders (source_cart_id, source_cart_version)
    WHERE status IN ('PENDING', 'ACCEPTED', 'PREPARING', 'DELIVERING');
CREATE INDEX ix_orders_customer_created_id ON orders (customer_id, created_at DESC, id);
CREATE INDEX ix_orders_restaurant_status_created_id ON orders (restaurant_id, status, created_at DESC, id);
CREATE INDEX ix_orders_status_created_id ON orders (status, created_at DESC, id);

CREATE TABLE order_items (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id BIGINT NOT NULL,
    restaurant_id BIGINT NOT NULL,
    menu_id BIGINT NOT NULL,
    menu_name_snapshot VARCHAR(100) NOT NULL,
    unit_price_snapshot BIGINT NOT NULL,
    quantity INTEGER NOT NULL,
    line_amount BIGINT NOT NULL,
    source_cart_item_id BIGINT NOT NULL,
    source_cart_item_version BIGINT NOT NULL,
    CONSTRAINT uq_order_items_order_menu UNIQUE (order_id, menu_id),
    CONSTRAINT fk_order_items_order_restaurant FOREIGN KEY (order_id, restaurant_id) REFERENCES orders(id, restaurant_id),
    CONSTRAINT fk_order_items_menu_restaurant FOREIGN KEY (menu_id, restaurant_id) REFERENCES menus(id, restaurant_id),
    CONSTRAINT ck_order_items_unit_price CHECK (unit_price_snapshot BETWEEN 1 AND 200000),
    CONSTRAINT ck_order_items_quantity CHECK (quantity BETWEEN 1 AND 30),
    CONSTRAINT ck_order_items_line_amount CHECK (line_amount > 0 AND line_amount = unit_price_snapshot * quantity),
    CONSTRAINT ck_order_items_source_version CHECK (source_cart_item_version >= 0)
);
-- Deliberately no FK to source_cart_item_id: checkout may delete the cart item.
CREATE INDEX ix_order_items_menu_restaurant ON order_items (menu_id, restaurant_id);

CREATE TABLE order_status_history (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id BIGINT NOT NULL REFERENCES orders(id),
    from_status VARCHAR(20),
    to_status VARCHAR(20) NOT NULL,
    changed_by BIGINT REFERENCES users(id),
    reason_code VARCHAR(40),
    reason_text VARCHAR(500),
    changed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_order_history_from_status CHECK (from_status IS NULL OR from_status IN ('PENDING', 'ACCEPTED', 'PREPARING', 'DELIVERING', 'COMPLETED', 'CANCELED', 'REJECTED')),
    CONSTRAINT ck_order_history_to_status CHECK (to_status IN ('PENDING', 'ACCEPTED', 'PREPARING', 'DELIVERING', 'COMPLETED', 'CANCELED', 'REJECTED')),
    -- Legal single-row transitions only. The service must atomically check the actual order
    -- version/status, actor permissions, payment state and persist matching history.
    CONSTRAINT ck_order_history_transition CHECK (
        (from_status IS NULL AND to_status = 'PENDING')
        OR (from_status IS NOT NULL AND (
            (from_status = 'PENDING' AND to_status IN ('ACCEPTED', 'CANCELED', 'REJECTED'))
            OR (from_status = 'ACCEPTED' AND to_status = 'PREPARING')
            OR (from_status = 'PREPARING' AND to_status = 'DELIVERING')
            OR (from_status = 'DELIVERING' AND to_status = 'COMPLETED')
        ))
    )
);
CREATE INDEX ix_order_status_history_order_changed_id ON order_status_history (order_id, changed_at, id);
