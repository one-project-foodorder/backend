# FoodOrder Backend

고객, 음식점 관리자, 서비스 관리자용 REST API 및 비즈니스 로직을 구현하는 저장소.

- 스택: Java 21, Spring Boot, Spring Security/JWT, JPA, Bean Validation, Flyway, OpenAPI, Actuator, Gradle Wrapper, PostgreSQL.
- 계약: [설계 문서](https://github.com/one-project-foodorder/docs)의 FEATURES.md, ERD.md, API.md, TEST_PLAN.md.
- 현재 단계: 초기화 준비. Spring Boot 프로젝트 및 Gradle Wrapper 미생성. 실제 초기화 후 실행·테스트 명령 기록.
- 자동 DB 통합 테스트: Testcontainers PostgreSQL, Local DB 완전 분리. PG 실제 결제 금지.
