# FoodOrder Backend

고객, 음식점 관리자, 서비스 관리자용 REST API 및 비즈니스 로직을 구현하는 저장소.

- 스택: Java 21, Spring Boot 4.2.x, Spring Security/JWT, JPA, Bean Validation, Flyway, OpenAPI, Actuator, Gradle Wrapper, PostgreSQL.
- 계약: [설계 문서](https://github.com/one-project-foodorder/docs)의 FEATURES.md, ERD.md, API.md, TEST_PLAN.md.
- 현재 단계: Spring Boot 4.2.0 프로젝트와 초기 보안·테스트 소스 작성, Gradle Wrapper 9.8.2 생성, Mac 일반 터미널에서 빌드 및 초기 테스트 3/3 통과. 서비스 기능은 미구현.
- 테스트: JUnit 6/Spring, Testcontainers PostgreSQL 18, Local DB 완전 분리. PG 실제 결제 금지.

- 기본 Java 패키지: `com.foodorder`. 직접 실행 포트: `127.0.0.1:8080`. 개발 DB: `127.0.0.1:5433` (컨테이너 5432). 정확한 의존성 패치 및 이미지 태그는 초기화에서 고정한다.

## 프로젝트별 Java 버전

- `build.gradle`의 Java Toolchain은 Java 21 LTS를 지정한다. 시스템 기본 Java는 변경하지 않는다.
- Mac mini ARM64의 JDK 21.0.12.1 (java 및 javac) 직접 실행 확인. Gradle Wrapper 생성 및 체크섬 확인 완료. 일반 터미널 빌드와 Testcontainers 자동 테스트 통과 확인.
- Windows에서도 설치된 Java 21 JDK를 사용한다. 구체 설치 경로/패치 버전은 Windows 장치에서 확인하고 저장소에 절대 경로를 하드코딩하지 않는다.

macOS에서 백엔드 루트의 전용 하위 셸로 Java 21 확인(다른 터미널/프로젝트에 영향 없음):

```sh
(
  JAVA_HOME="$(/usr/libexec/java_home -v 21)" || exit 1
  export JAVA_HOME
  export PATH="$JAVA_HOME/bin:$PATH"
  java -version
  javac -version
)
```

Gradle Wrapper 생성 이후 동일한 하위 셸에서 `./gradlew --version`, `./gradlew javaToolchains`, `./gradlew build`를 검증하고 실행 태스크를 README에 기록한다. Windows는 별도 PowerShell에서 `JAVA_HOME` 및 `PATH`를 설치된 JDK 21 경로로 세션 한정 설정하고 `gradlew.bat`을 사용한다. 전역 환경 변수나 기본 Java를 변경하지 않는다.

## Windows/macOS 호환성

- `.gitattributes`로 일반 텍스트와 Unix용 `gradlew`는 LF, Windows용 `gradlew.bat`은 CRLF로 유지한다. Wrapper JAR는 바이너리로 처리한다.
- Wrapper 생성 시 `gradlew` 실행 권한을 Git에 기록한다. Windows에서는 `gradlew.bat`, macOS에서는 `./gradlew`를 사용한다.
- Gradle 캐시와 빌드 산출물은 OS마다 별도로 생성한다. Java 21 Toolchain 실제 선택 및 Testcontainers/Docker 연결은 각 OS에서 검증한다.

## 초기 실행 및 보안 경계

- Gradle Wrapper 9.8.2를 공식 체크섬과 함께 생성 후 `./gradlew build` (Windows: `gradlew.bat build`). Testcontainers는 격리 DB를 사용하며 Docker 미연결 시 테스트는 실패로 기록한다.
- Actuator `/actuator/health`, A01/A02 가입·CSRF 및 A03 로그인, A04 갱신(자동 검증 PASS), A05 로그아웃(자동 검증 PASS), 인증된 A06 본인 조회, CUSTOMER A07 닉네임 수정(자동 검증 PASS)을 허용한다. 나머지 미구현 경로 및 Swagger는 차단한다. A01~A07 포함 전체 84개 자동 테스트 통과(2026-12-26).
- `FOODORDER_DB_URL`, `FOODORDER_DB_USER`, `FOODORDER_DB_PASSWORD` 환경변수를 지정해야 직접 실행할 수 있다. 개발 DB URL은 `jdbc:postgresql://127.0.0.1:5433/foodorder`. 통합 Compose는 자체 DB에 연결한다.
- 빌드 결과 `build/libs/foodorder-backend.jar`를 로컬 통합 Compose에서 읽기 전용 사용한다.

2026-12-24 검증: `BootstrapTest` 1개 및 `BootstrapIntegrationTest` 2개(격리 PostgreSQL 연결/health, 미구현 API 접근 차단) 모두 통과; 실패/오류/건너뜀 0개. Wrapper JAR의 SHA-256은 공식 값과 일치했다. 실제 도메인 기능 테스트와 Windows 실행은 미수행.


## 로컬 JWT 인증 설정 (A03/A06)

- HS256 서명 키는 `FOODORDER_JWT_KEY_BASE64`에 32바이트 이상 난수의 표준 Base64를 지정한다. 누락/잘못된 키는 기동 실패로 처리한다.
- 승인된 Mac 로컬 전용 파일 `.env.auth-local`은 Git 제외 및 0600 권한으로 관리한다. 기존 키를 덮어쓰거나 커밋하지 않는다. 직접 실행할 하위 셸에서 DB 설정과 함께 `set -a; source .env.auth-local; set +a`로 로드한다. 자동 테스트는 별도 난수 키를 쓰므로 로컬 키 로드가 필요 없다.
- 통합 Compose에는 별도의 키와 `FOODORDER_CSRF_COOKIE_NAME`, `FOODORDER_REFRESH_COOKIE_NAME`을 지정해야 한다. 통합 Compose의 별도 키/쿠키 설정 및 Mac 동일 오리진 A01~A07 HTTP 검증을 완료했다. 실행 방법은 infra README를 참조한다. HTTPS에서는 두 Secure 설정을 true로 지정한다.
- 로그인 성공 시 기존 CSRF 세션 무효화, 이후 인증 POST 전 A01 재호출. A04 갱신은 본문/Authorization 없이 Refresh 쿠키와 CSRF/Origin을 사용하며 CSRF 세션은 유지한다. A05 로그아웃은 Refresh 쿠키 또는 유효 Access로 동일 세션만 폐기하며 CSRF 세션을 무효화한다. 프론트 메모리·탭 조정 및 로그인 제한/운영 동시 부하 검증은 후속 작업.
