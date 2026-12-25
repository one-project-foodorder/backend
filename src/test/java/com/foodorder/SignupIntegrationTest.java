package com.foodorder;

import com.foodorder.user.repository.UserRepository;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class SignupIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-bookworm");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestJwtKey.register(registry);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired org.springframework.security.oauth2.jwt.JwtDecoder jwtDecoder;
    @Autowired org.springframework.security.oauth2.jwt.JwtEncoder jwtEncoder;
    @Autowired com.foodorder.auth.service.RefreshTokenCodec refreshCodec;

    private static final String ORIGIN = "http://127.0.0.1:8080";
    private static final String PASSWORD = "fixture-only-비밀번호";

    private record Csrf(MockHttpSession session, String token) {}

    @Test
    void csrfBootstrapReturnsTokenAndSignupStoresOnlyArgon2idHash() throws Exception {
        String email = email();
        Csrf csrf = csrf(8080);
        signup(csrf, ORIGIN, 8080, body("  " + email.toUpperCase(java.util.Locale.ROOT) + "  ", PASSWORD, "테스트"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.id").isString())
                .andExpect(jsonPath("$.data.email").value(email))
                .andExpect(jsonPath("$.data.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.data.isActive").value(true))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.data.accessToken").doesNotExist())
                .andExpect(jsonPath("$.requestId").isString());
        var user = users.findByEmail(email).orElseThrow();
        assertThat(user.getPasswordHash()).startsWith("$argon2id$v=19$m=65536,t=3,p=1$").doesNotContain(PASSWORD);
        assertThat(user.getPasswordHash().length()).isLessThanOrEqualTo(255);
        assertThat(encoder.matches(PASSWORD, user.getPasswordHash())).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_sessions WHERE user_id=?", Long.class, user.getId())).isZero();
        mvc.perform(get("/api/orders").session(csrf.session())).andExpect(status().isForbidden());
    }

    @Test
    void duplicateNormalizedEmailReturnsConflict() throws Exception {
        String email = email();
        Csrf c = csrf(8080);
        signup(c, ORIGIN, 8080, body(email, PASSWORD, "테스트")).andExpect(status().isCreated());
        signup(c, ORIGIN, 8080, body(" " + email.toUpperCase(java.util.Locale.ROOT), PASSWORD, "테스트"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.reason").value("EMAIL_DUPLICATE"));
        assertThat(count(email)).isEqualTo(1);
    }

    @Test
    void concurrentSignupForOneEmailCreatesOnlyOneUser() throws Exception {
        String email = email();
        String payload = body(email, PASSWORD, "테스트");
        Csrf first = csrf(8080);
        Csrf second = csrf(8080);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = executor.submit(() -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test start timeout");
                return signup(first, ORIGIN, 8080, payload).andReturn().getResponse().getStatus();
            });
            var b = executor.submit(() -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test start timeout");
                return signup(second, ORIGIN, 8080, payload).andReturn().getResponse().getStatus();
            });
            boolean bothReady = ready.await(5, TimeUnit.SECONDS);
            start.countDown();
            assertThat(bothReady).isTrue();
            assertThat(java.util.List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        }
        assertThat(count(email)).isEqualTo(1);
    }

    @Test
    void rejectsRoleInjectionAndNonStringInputs() throws Exception {
        String email = email();
        Csrf c = csrf(8080);
        for (Map<String, Object> input : java.util.List.of(
                Map.<String, Object>of("email", email, "password", PASSWORD, "nickname", "테스트", "role", "ADMIN"),
                Map.<String, Object>of("email", email, "password", 12345678, "nickname", "테스트"),
                Map.<String, Object>of("email", email, "password", PASSWORD))) {
            signup(c, ORIGIN, 8080, mapper.writeValueAsString(input))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        }
        assertThat(count(email)).isZero();
    }

    @Test
    void rejectsInvalidEmailAndInputBoundsWithoutCreatingUser() throws Exception {
        String email = email();
        Csrf c = csrf(8080);
        for (String input : java.util.List.of(
                body("invalid-email", PASSWORD, "테스트"),
                body(email, "short", "테스트"),
                body(email, "가".repeat(65), "테스트"),
                body(email, PASSWORD, "x"),
                body(email, PASSWORD, " ".repeat(2)),
                body(email, PASSWORD, "가".repeat(31)))) {
            signup(c, ORIGIN, 8080, input).andExpect(status().isBadRequest());
        }
        assertThat(count(email)).isZero();
    }

    @Test
    void supportsLongUnicodePasswordWithoutTruncationAndUsesUniqueSalt() throws Exception {
        String password = "가".repeat(63) + "나";
        String email = email();
        signup(csrf(8080), ORIGIN, 8080, body(email, password, "테스트")).andExpect(status().isCreated());
        String hash = users.findByEmail(email).orElseThrow().getPasswordHash();
        long encodeStart = System.nanoTime();
        String second = encoder.encode(password);
        long encodeMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - encodeStart);
        assertThat(second).isNotEqualTo(hash);
        long verifyStart = System.nanoTime();
        assertThat(encoder.matches(password, hash)).isTrue();
        long verifyMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - verifyStart);
        System.out.printf("Argon2id fixture timing: encode=%dms verify=%dms%n", encodeMillis, verifyMillis);
        assertThat(encoder.matches("가".repeat(64), hash)).isFalse();
    }

    @Test
    void rejectsMissingForgedAndForeignSessionCsrfTokens() throws Exception {
        String email = email();
        Csrf first = csrf(8080);
        Csrf other = csrf(8080);
        String input = body(email, PASSWORD, "테스트");
        mvc.perform(target(post("/api/auth/signup"), 8080).session(first.session())
                        .header("Origin", ORIGIN).contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.reason").value("CSRF_INVALID"));
        signup(new Csrf(first.session(), "bad-token"), ORIGIN, 8080, input)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.reason").value("CSRF_INVALID"));
        signup(new Csrf(first.session(), other.token()), ORIGIN, 8080, input)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.reason").value("CSRF_INVALID"));
        assertThat(count(email)).isZero();
    }

    @Test
    void rejectsMissingNullForeignAndMismatchedOriginsEvenWithValidToken() throws Exception {
        String email = email();
        Csrf c = csrf(8080);
        String input = body(email, PASSWORD, "테스트");
        for (String origin : java.util.List.of("null", "https://example.invalid", "http://127.0.0.1:5173", "http://127.0.0.1:8080.example.invalid")) {
            signup(c, origin, 8080, input)
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.reason").value("CSRF_INVALID"));
        }
        mvc.perform(target(post("/api/auth/signup"), 8080).session(c.session())
                        .header("X-CSRF-Token", c.token()).contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.reason").value("CSRF_INVALID"));
        assertThat(count(email)).isZero();
    }

    @Test
    void allowsConfiguredDevelopmentAndIntegratedSameOrigins() throws Exception {
        for (int port : new int[]{5173, 8081}) {
            signup(csrf(port), "http://127.0.0.1:" + port, port, body(email(), PASSWORD, "테스트"))
                    .andExpect(status().isCreated());
        }
    }

    @Test
    void malformedAndDuplicateJsonAreRejectedAndUnimplementedAuthRemainsDenied() throws Exception {
        Csrf c = csrf(8080);
        signup(c, ORIGIN, 8080, "{not-json").andExpect(status().isBadRequest());
        String email = email();
        String repeated = "{\"email\":\"" + email + "\",\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\",\"nickname\":\"테스트\"}";
        signup(c, ORIGIN, 8080, repeated).andExpect(status().isBadRequest());
        assertThat(count(email)).isZero();
        mvc.perform(target(post("/api/auth/refresh"), 8080).session(c.session())
                        .header("Origin", ORIGIN).header("X-CSRF-Token", c.token())
                        .contentType(MediaType.APPLICATION_JSON).content(body(email, PASSWORD, "테스트")))
                .andExpect(status().isForbidden());
    }

    @Test
    void loginIssuesSignedAccessAndStoresOnlyRefreshDigest() throws Exception {
        String email = register();
        var result = login(csrf(8080), email, PASSWORD)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.accessTokenExpiresInSeconds").value(900))
                .andExpect(jsonPath("$.data.user.email").value(email))
                .andExpect(jsonPath("$.data.refreshToken").doesNotExist())
                .andReturn();
        String access = access(result);
        var jwt = jwtDecoder.decode(access);
        assertThat(java.time.Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt()).getSeconds()).isEqualTo(900);
        assertThat(jwt.getSubject()).isEqualTo(users.findByEmail(email).orElseThrow().getId().toString());
        var sid = UUID.fromString(jwt.getClaimAsString("sid"));
        String cookie = result.getResponse().getHeader("Set-Cookie");
        org.junit.jupiter.api.Assertions.assertTrue(cookie != null && cookie.startsWith("FOODORDER_REFRESH_LOCAL=")
                && cookie.contains("HttpOnly") && cookie.contains("SameSite=Strict") && cookie.contains("Path=/api/auth")
                && !cookie.contains("Domain=") && !cookie.contains("; Secure"), "Refresh cookie attributes");
        String raw = cookie.substring("FOODORDER_REFRESH_LOCAL=".length(), cookie.indexOf(';'));
        byte[] stored = jdbc.queryForObject("SELECT token_hash FROM refresh_tokens WHERE session_id=?", byte[].class, sid);
        org.junit.jupiter.api.Assertions.assertTrue(java.security.MessageDigest.isEqual(stored, refreshCodec.digest(raw)),
                "Only SHA-256 digest persisted");
        assertThat(jdbc.queryForObject("SELECT EXTRACT(EPOCH FROM expires_at-created_at)::bigint FROM refresh_sessions WHERE id=?", Long.class, sid))
                .isEqualTo(604800L);
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.email").value(email))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());
        mvc.perform(get("/api/users/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void loginRejectsUnknownWrongInactiveAndInjectedFields() throws Exception {
        String email = register();
        login(csrf(8080), email, "wrong-password").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.reason").value("LOGIN_FAILED")).andExpect(header().doesNotExist("Set-Cookie"));
        login(csrf(8080), email(), PASSWORD).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.reason").value("LOGIN_FAILED"));
        jdbc.update("UPDATE users SET is_active=false, deactivated_at=now() WHERE email=?", email);
        login(csrf(8080), email, PASSWORD).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.reason").value("LOGIN_FAILED"));
        var c = csrf(8080);
        mvc.perform(target(post("/api/auth/login"), 8080).session(c.session())
                .header("Origin", ORIGIN).header("X-CSRF-Token", c.token())
                .contentType(MediaType.APPLICATION_JSON).content(body(email, PASSWORD, "테스트")))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_sessions WHERE user_id=(SELECT id FROM users WHERE email=?)", Long.class, email)).isZero();
    }

    @Test
    void loginRequiresCsrfAndExactOrigin() throws Exception {
        String email = register();
        var c = csrf(8080);
        String body = mapper.writeValueAsString(Map.of("email", email, "password", PASSWORD));
        mvc.perform(target(post("/api/auth/login"), 8080).session(c.session()).header("Origin", ORIGIN)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(target(post("/api/auth/login"), 8080).session(c.session()).header("Origin", "http://127.0.0.1:5173")
                .header("X-CSRF-Token", c.token()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
    }

    @Test
    void accessRejectsTamperedExpiredWrongAudienceAndRevokedSession() throws Exception {
        String email = register();
        String access = access(login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn());
        var jwt = jwtDecoder.decode(access);
        String[] parts = access.split("\\.");
        String signature = parts[2];
        String tampered = parts[0] + "." + parts[1] + "." + (signature.charAt(0) == 'A' ? "B" : "A") + signature.substring(1);
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + tampered)).andExpect(status().isUnauthorized());
        var now = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        String expired = signed(jwt, "foodorder", "foodorder-api", now.minusSeconds(901), now.minusSeconds(1));
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.reason").value("TOKEN_EXPIRED"));
        String wrongAudience = signed(jwt, "foodorder", "other-api", now, now.plusSeconds(900));
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + wrongAudience)).andExpect(status().isUnauthorized());
        String wrongIssuer = signed(jwt, "other-issuer", "foodorder-api", now, now.plusSeconds(900));
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + wrongIssuer)).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE refresh_sessions SET revoked_at=now(), revoke_reason='LOGOUT' WHERE id=?", UUID.fromString(jwt.getClaimAsString("sid")));
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + access))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.reason").value("SESSION_REVOKED"));
    }

    @Test
    void allRolesUseCurrentDatabaseRoleAndInactiveAccountIsDenied() throws Exception {
        for (String role : new String[]{"CUSTOMER", "OWNER", "ADMIN"}) {
            String email = register();
            jdbc.update("UPDATE users SET role=? WHERE email=?", role, email);
            String access = access(login(csrf(8080), email, PASSWORD).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.user.role").value(role)).andReturn());
            mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + access))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.role").value(role));
            jdbc.update("UPDATE users SET is_active=false, deactivated_at=now() WHERE email=?", email);
            mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + access))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.reason").value("ACCOUNT_INACTIVE"));
        }
    }

    private String signed(org.springframework.security.oauth2.jwt.Jwt original, String issuer, String audience,
                          java.time.Instant issued, java.time.Instant expires) {
        var claims = org.springframework.security.oauth2.jwt.JwtClaimsSet.builder().issuer(issuer)
                .subject(original.getSubject()).audience(java.util.List.of(audience)).issuedAt(issued).expiresAt(expires)
                .id(UUID.randomUUID().toString()).claim("sid", original.getClaimAsString("sid")).build();
        var header = org.springframework.security.oauth2.jwt.JwsHeader.with(
                org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256).type("JWT").build();
        return jwtEncoder.encode(org.springframework.security.oauth2.jwt.JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private String register() throws Exception {
        String email = email();
        signup(csrf(8080), ORIGIN, 8080, body(email, PASSWORD, "테스트")).andExpect(status().isCreated());
        return email;
    }

    private ResultActions login(Csrf csrf, String email, String password) throws Exception {
        return mvc.perform(target(post("/api/auth/login"), 8080).session(csrf.session())
                .header("Origin", ORIGIN).header("X-CSRF-Token", csrf.token()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("email", email, "password", password))));
    }

    private String access(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsString()).path("data").path("accessToken").stringValue();
    }

    private Csrf csrf(int port) throws Exception {
        MvcResult result = mvc.perform(target(get("/api/auth/csrf"), port))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.csrfToken").isString()).andReturn();
        String token = mapper.readTree(result.getResponse().getContentAsString()).path("data").path("csrfToken").stringValue();
        return new Csrf((MockHttpSession) result.getRequest().getSession(false), token);
    }

    private ResultActions signup(Csrf csrf, String origin, int port, String body) throws Exception {
        return mvc.perform(target(post("/api/auth/signup"), port).session(csrf.session())
                .header("Origin", origin).header("X-CSRF-Token", csrf.token())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private MockHttpServletRequestBuilder target(MockHttpServletRequestBuilder request, int port) {
        return request.with(r -> {
            r.setServerName("127.0.0.1");
            r.setServerPort(port);
            return r;
        });
    }

    private String body(String email, String password, String nickname) {
        return mapper.writeValueAsString(Map.of("email", email, "password", password, "nickname", nickname));
    }

    private String email() { return UUID.randomUUID() + "@example.invalid"; }

    private long count(String email) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email=?", Long.class, email);
    }
}
