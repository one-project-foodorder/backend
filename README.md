# FoodOrder Backend

고객, 음식점 관리자, 서비스 관리자용 REST API 및 비즈니스 로직을 구현하는 저장소.

- 스택: Java 21, Spring Boot 4.2.x, Spring Security/JWT, JPA, Bean Validation, Flyway, OpenAPI, Actuator, Gradle Wrapper, PostgreSQL.
- 계약: [설계 문서](https://github.com/one-project-foodorder/docs)의 FEATURES.md, ERD.md, API.md, TEST_PLAN.md.
- 현재 단계: 초기화 준비. Spring Boot 프로젝트 및 Gradle Wrapper 미생성. 실제 초기화 후 실행·테스트 명령 기록.
- 테스트: JUnit 6/Spring, Testcontainers PostgreSQL 18, Local DB 완전 분리. PG 실제 결제 금지.

- 기본 Java 패키지: `com.foodorder`. 직접 실행 포트: `127.0.0.1:8080`. 개발 DB: `127.0.0.1:5433` (컨테이너 5432). 정확한 의존성 패치 및 이미지 태그는 초기화에서 고정한다.

## 프로젝트별 Java 버전

- `build.gradle`의 Java Toolchain은 Java 21 LTS를 지정한다. 시스템 기본 Java는 변경하지 않는다.
- Mac mini ARM64의 JDK 21.0.12.1 (java 및 javac) 직접 실행 확인. Gradle Wrapper와 Spring Boot 의존성은 아직 생성하지 않았으므로 실제 Gradle Toolchain/빌드 검증은 초기화 후 수행한다.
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
