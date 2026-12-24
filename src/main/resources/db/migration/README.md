# Flyway migrations

- V1: users, refresh_sessions, refresh_tokens (ERD 4.1~4.3 / AUTH-01~03).
- V1 passed AuthSchemaIntegrationTest (5/5) against an isolated PostgreSQL 18.7 Testcontainers database on 2026-12-24. It has not been applied to the local or integrated development databases.
- Do not edit an applied migration. Add a new version for subsequent changes.
- Token hash algorithm, cookie attributes, service-level session enforcement, and all authentication endpoints remain implementation work. No raw token or real password may be stored.
- V2: categories, restaurants, restaurant_owners, addresses, menus (ERD 4.4~4.8). Passed RestaurantSchemaIntegrationTest (7/7) and the full backend regression suite (15/15) on 2026-12-24 against isolated PostgreSQL 18.7 Testcontainers; not applied to the local or integrated development DB. V2 leaves cross-table role/status, address ownership/validation, and public visibility rules to later service implementations.
- V3: carts, cart_items, orders, order_items, order_status_history (ERD 4.9~4.13). Passed OrderSchemaIntegrationTest (10/10) and the full backend regression suite (25/25) on 2026-12-24 against isolated PostgreSQL 18.7 Testcontainers; not applied to the local or integrated development DB. Same-cart revision active-order uniqueness and nonempty request hash are DB constraints. Current price, cart count, status history consistency, authorization and payment state still require service transactions.
