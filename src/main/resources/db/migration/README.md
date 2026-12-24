# Flyway migrations

- V1: users, refresh_sessions, refresh_tokens (ERD 4.1~4.3 / AUTH-01~03).
- V1 passed AuthSchemaIntegrationTest (5/5) against an isolated PostgreSQL 18.7 Testcontainers database on 2026-12-24. It has not been applied to the local or integrated development databases.
- Do not edit an applied migration. Add a new version for subsequent changes.
- Token hash algorithm, cookie attributes, service-level session enforcement, and all authentication endpoints remain implementation work. No raw token or real password may be stored.
