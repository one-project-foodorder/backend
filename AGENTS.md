# AGENTS.md — backend

적용: backend 전체. ../AGENTS.md 및 중앙 [docs](https://github.com/one-project-foodorder/docs)의 FEATURES/ARCHITECTURE/ERD/API/TEST_PLAN 기준. 독립 클론에서 계약을 확인할 수 없으면 해당 작업을 중단하고 문서를 요청한다.

- Java 21 / Spring Boot Web, JPA, Security, JWT, Bean Validation, Flyway, OpenAPI, Actuator, Gradle Wrapper. 모듈형 모놀리식; `build.gradle`의 Java Toolchain 21 유지, Wrapper 실행 JVM도 프로젝트 실행 세션에서 Java 21 지정. Spring Boot 4.2.x, JUnit 6, 기본 패키지 com.foodorder 확정. 정확한 패치와 Gradle 버전은 초기화 때 검증·고정.
- Controller/DTO, 서비스·트랜잭션, 도메인 규칙, Repository 책임 분리. Entity/비밀 필드 직접 응답 금지. API 오류·상태·정수 KRW/ID 계약 유지.
- 인증: 해시 암호, 공개 가입 CUSTOMER 고정. 계정 활성/역할/소유권 매 요청 서버 검증. Access 15분, Refresh 최초 로그인 최대 7일, 절대 만료 미연장 및 유효 세션 복구. ADR-08: Access 메모리, Refresh HttpOnly 쿠키/해시/회전, CSRF 및 Origin 검증, 로그아웃 세션 Access 차단. 쿠키 세부 속성 및 동시 탭/재사용 대응은 구현 전 검증. OWNER와 음식점 현재 배정 1:1, 타 음식점 접근 금지.
- 음식점 대표 카테고리 1개, 한 카트 한 음식점, 교체 확인·원자성. 음식점별 최소 주문/배달비, 상품 합계 기준 최소금액, 서버 금액/소속/판매 상태 재검증, 스냅샷 보존.
- 주문/결제 별도 상태·이력, 허용 전이·경합·멱등성·불명확 PG 결과 조회/보정 검증. 승인 검증과 DB 반영 전 접수 금지. 주문당 본인 완료 리뷰 1개, 별점 필수/본문 선택, 삭제 후 재작성 불가.
- PostgreSQL/Flyway 기준 ERD 제약, 새 마이그레이션, 기존 적용 파일 수정 금지. JUnit 6/Spring 및 Testcontainers PostgreSQL 18, Local DB와 완전히 분리, 자동 외부 호출은 대역. Postman 및 실제 TEST PG 검증은 별도 증빙.
- TEST 키만 사용; 실결제·카드/CVC·실개인정보·토큰 원문·비밀 로그 금지. PG/주소 업체 및 미확정 계약 임의 고정 금지.
- 정책/계약 변경·주요 스택·새 비용/외부 키 발급 승인 필요. 사용자 변경 보존. 변경 파일·기능 ID·빌드 및 테스트 결과·미실행/실패 기록. 무단 커밋/푸시/병합 금지.
