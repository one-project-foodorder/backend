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
    @Autowired com.foodorder.auth.service.RefreshService refreshService;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.foodorder.auth.service.AccessTokens accessIssuer;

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
    void malformedAndDuplicateJsonAndUnexpectedLogoutBodyAreRejected() throws Exception {
        Csrf c = csrf(8080);
        signup(c, ORIGIN, 8080, "{not-json").andExpect(status().isBadRequest());
        String email = email();
        String repeated = "{\"email\":\"" + email + "\",\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\",\"nickname\":\"테스트\"}";
        signup(c, ORIGIN, 8080, repeated).andExpect(status().isBadRequest());
        assertThat(count(email)).isZero();
        mvc.perform(target(post("/api/auth/logout"), 8080).session(c.session())
                        .header("Origin", ORIGIN).header("X-CSRF-Token", c.token())
                        .contentType(MediaType.APPLICATION_JSON).content(body(email, PASSWORD, "테스트")))
                .andExpect(status().isBadRequest());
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

    @Test
    void refreshRotatesSameSessionAndPreservesAbsoluteExpiry() throws Exception {
        String email = register();
        var first = login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn();
        String oldRefresh = refreshValue(first);
        String oldAccess = access(first);
        var original = jwtDecoder.decode(oldAccess);
        UUID sid = UUID.fromString(original.getClaimAsString("sid"));
        var absolute = jdbc.queryForObject("SELECT expires_at FROM refresh_sessions WHERE id=?",
                java.time.OffsetDateTime.class, sid);
        var csrf = csrf(8080);
        var second = refresh(csrf, oldRefresh).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.accessTokenExpiresInSeconds").value(900))
                .andExpect(jsonPath("$.data.refreshToken").doesNotExist()).andReturn();
        String nextRefresh = refreshValue(second);
        String nextAccess = access(second);
        org.junit.jupiter.api.Assertions.assertTrue(!oldRefresh.equals(nextRefresh), "Refresh rotation");
        org.junit.jupiter.api.Assertions.assertTrue(!oldAccess.equals(nextAccess), "New access JWT");
        var updated = jwtDecoder.decode(nextAccess);
        assertThat(updated.getClaimAsString("sid")).isEqualTo(sid.toString());
        assertThat(updated.getSubject()).isEqualTo(original.getSubject());
        assertThat(jdbc.queryForObject("SELECT expires_at FROM refresh_sessions WHERE id=?", java.time.OffsetDateTime.class, sid)).isEqualTo(absolute);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE session_id=? AND consumed_at IS NULL AND revoked_at IS NULL", Long.class, sid)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM refresh_tokens n JOIN refresh_tokens p ON p.id=n.previous_token_id
                WHERE n.session_id=? AND p.consumed_at IS NOT NULL AND n.expires_at=p.expires_at
                AND n.token_hash=? AND p.token_hash=?
                """, Long.class, sid, refreshCodec.digest(nextRefresh), refreshCodec.digest(oldRefresh))).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT last_used_at IS NOT NULL FROM refresh_sessions WHERE id=?", Boolean.class, sid)).isTrue();
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + nextAccess)).andExpect(status().isOk());
        // The first Access is still valid until expiration unless the session is revoked.
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + oldAccess)).andExpect(status().isOk());
        refresh(csrf, nextRefresh).andExpect(status().isOk()); // existing CSRF session remains usable
    }

    @Test
    void reuseRevokesWholeSessionButNotAnotherLogin() throws Exception {
        String email = register();
        var first = login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn();
        var other = login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn();
        String oldRefresh = refreshValue(first);
        var csrf = csrf(8080);
        var next = refresh(csrf, oldRefresh).andExpect(status().isOk()).andReturn();
        refresh(csrf, oldRefresh).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.reason").value("SESSION_REVOKED"))
                .andExpect(r -> org.junit.jupiter.api.Assertions.assertTrue(
                        r.getResponse().getHeader("Set-Cookie").contains("Max-Age=0"), "Refresh cookie cleared"));
        UUID sid = UUID.fromString(jwtDecoder.decode(access(first)).getClaimAsString("sid"));
        assertThat(jdbc.queryForObject("SELECT revoke_reason FROM refresh_sessions WHERE id=?", String.class, sid)).isEqualTo("TOKEN_REUSE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE session_id=? AND consumed_at IS NULL AND revoked_at IS NULL", Long.class, sid)).isZero();
        for (String access : new String[]{access(first), access(next)}) {
            mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + access))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.reason").value("SESSION_REVOKED"));
        }
        refresh(csrf, refreshValue(next)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.reason").value("SESSION_REVOKED"));
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + access(other))).andExpect(status().isOk());
        refresh(csrf(8080), refreshValue(other)).andExpect(status().isOk());
    }

    @Test
    void simultaneousRefreshAllowsOneRotationAndThenRevokesSession() throws Exception {
        String email = register();
        var initial = login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn();
        String raw = refreshValue(initial);
        UUID sid = UUID.fromString(jwtDecoder.decode(access(initial)).getClaimAsString("sid"));
        Csrf csrf1 = csrf(8080), csrf2 = csrf(8080);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Integer> one = () -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timeout");
                return refresh(csrf1, raw).andReturn().getResponse().getStatus();
            };
            java.util.concurrent.Callable<Integer> two = () -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timeout");
                return refresh(csrf2, raw).andReturn().getResponse().getStatus();
            };
            var a = pool.submit(one);
            var b = pool.submit(two);
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                start.countDown();
            }
            assertThat(java.util.List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 401);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE session_id=?", Long.class, sid)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT revoke_reason FROM refresh_sessions WHERE id=?", String.class, sid)).isEqualTo("TOKEN_REUSE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE session_id=? AND consumed_at IS NULL AND revoked_at IS NULL", Long.class, sid)).isZero();
    }

    @Test
    void refreshRejectsMissingUnknownMalformedDuplicateAndBody() throws Exception {
        String email = register();
        var first = login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn();
        String raw = refreshValue(first);
        Csrf csrf = csrf(8080);
        mvc.perform(refreshRequest(csrf)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.reason").value("TOKEN_INVALID"));
        refresh(csrf, "invalid").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.reason").value("TOKEN_INVALID"));
        refresh(csrf, refreshCodec.issue()).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.reason").value("TOKEN_INVALID"));
        mvc.perform(refreshRequest(csrf).cookie(refreshCookie(raw), refreshCookie(refreshCodec.issue())))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.reason").value("TOKEN_INVALID"));
        mvc.perform(refreshRequest(csrf).cookie(refreshCookie(raw)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        refresh(csrf, raw).andExpect(status().isOk()); // invalid requests did not consume the real token
    }

    @Test
    void refreshRejectsExpiredAndInactiveWithoutIssuingTokens() throws Exception {
        String email = register();
        var first = login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn();
        var second = login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn();
        UUID firstSid = UUID.fromString(jwtDecoder.decode(access(first)).getClaimAsString("sid"));
        UUID secondSid = UUID.fromString(jwtDecoder.decode(access(second)).getClaimAsString("sid"));
        jdbc.update("UPDATE refresh_sessions SET created_at=now()-interval '8 days', expires_at=now()-interval '1 day' WHERE id=?", firstSid);
        jdbc.update("UPDATE refresh_tokens SET issued_at=now()-interval '8 days', expires_at=now()-interval '1 day' WHERE session_id=?", firstSid);
        refresh(csrf(8080), refreshValue(first)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.reason").value("REFRESH_EXPIRED"));
        jdbc.update("UPDATE users SET is_active=false, deactivated_at=now() WHERE email=?", email);
        refresh(csrf(8080), refreshValue(second)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.reason").value("ACCOUNT_INACTIVE"));
        assertThat(jdbc.queryForObject("SELECT revoke_reason FROM refresh_sessions WHERE id=?", String.class, secondSid)).isEqualTo("ACCOUNT_INACTIVE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE session_id IN (?,?)", Long.class, firstSid, secondSid)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE session_id=? AND revoked_at IS NOT NULL", Long.class, secondSid)).isEqualTo(1L);
    }

    @Test
    void refreshRequiresCsrfAndExactOriginWithoutConsumingToken() throws Exception {
        var first = login(csrf(8080), register(), PASSWORD).andExpect(status().isOk()).andReturn();
        String raw = refreshValue(first);
        Csrf csrf = csrf(8080);
        mvc.perform(target(post("/api/auth/refresh"), 8080).session(csrf.session()).cookie(refreshCookie(raw))
                .header("Origin", ORIGIN)).andExpect(status().isForbidden()).andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(target(post("/api/auth/refresh"), 8080).session(csrf.session()).cookie(refreshCookie(raw))
                .header("Origin", "http://127.0.0.1:5173").header("X-CSRF-Token", csrf.token()))
                .andExpect(status().isForbidden());
        refresh(csrf, raw).andExpect(status().isOk());
    }

    @Test
    void unexpectedSigningFailureRollsBackEntireRotation() throws Exception {
        var first = login(csrf(8080), register(), PASSWORD).andExpect(status().isOk()).andReturn();
        String raw = refreshValue(first);
        UUID sid = UUID.fromString(jwtDecoder.decode(access(first)).getClaimAsString("sid"));
        org.mockito.Mockito.doThrow(new IllegalStateException("fixture signing failure"))
                .when(accessIssuer).issue(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        try {
            org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> refreshService.refresh(raw));
        } finally {
            org.mockito.Mockito.doCallRealMethod().when(accessIssuer)
                    .issue(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE session_id=?", Long.class, sid)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE session_id=? AND consumed_at IS NULL AND revoked_at IS NULL", Long.class, sid)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT last_used_at IS NULL AND revoked_at IS NULL FROM refresh_sessions WHERE id=?", Boolean.class, sid)).isTrue();
        refresh(csrf(8080), raw).andExpect(status().isOk());
    }

    @Test
    void cookieLogoutRevokesOnlySelectedSessionAndAllItsAccessTokens() throws Exception {
        String email = register();
        var initial = login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn();
        var other = login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn();
        var c = csrf(8080);
        var rotated = refresh(c, refreshValue(initial)).andExpect(status().isOk()).andReturn();
        UUID sid = UUID.fromString(jwtDecoder.decode(access(initial)).getClaimAsString("sid"));
        mvc.perform(logoutRequest(c).cookie(refreshCookie(refreshValue(rotated))))
                .andExpect(status().isNoContent()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(r -> org.junit.jupiter.api.Assertions.assertTrue(
                        r.getResponse().getHeader("Set-Cookie").contains("Max-Age=0"), "Refresh cookie cleared"))
                .andExpect(r -> assertThat(r.getResponse().getContentAsByteArray()).isEmpty());
        assertThat(c.session().isInvalid()).isTrue();
        assertThat(jdbc.queryForObject("SELECT revoke_reason FROM refresh_sessions WHERE id=?", String.class, sid)).isEqualTo("LOGOUT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE session_id=? AND consumed_at IS NULL AND revoked_at IS NULL", Long.class, sid)).isZero();
        for (String access : new String[]{access(initial), access(rotated)}) {
            mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + access))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.reason").value("SESSION_REVOKED"));
        }
        refresh(csrf(8080), refreshValue(rotated)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + access(other))).andExpect(status().isOk());
        refresh(csrf(8080), refreshValue(other)).andExpect(status().isOk());
        mvc.perform(logoutRequest(csrf(8080)).cookie(refreshCookie(refreshValue(rotated))))
                .andExpect(status().isNoContent());
    }

    @Test
    void logoutAcceptsAccessAloneOrBothCredentialsForSameSession() throws Exception {
        String email = register();
        var first = login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn();
        var second = login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn();
        mvc.perform(logoutRequest(csrf(8080)).header("Authorization", "Bearer " + access(first)))
                .andExpect(status().isNoContent());
        mvc.perform(logoutRequest(csrf(8080)).header("Authorization", "Bearer " + access(second))
                .cookie(refreshCookie(refreshValue(second)))).andExpect(status().isNoContent());
        for (var result : java.util.List.of(first, second)) {
            mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + access(result)))
                    .andExpect(status().isUnauthorized());
            refresh(csrf(8080), refreshValue(result)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void logoutRejectsMismatchedSessionsAndForgedCookiesWithoutStateChange() throws Exception {
        String email = register();
        var first = login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn();
        var second = login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn();
        Csrf c = csrf(8080);
        mvc.perform(logoutRequest(c).header("Authorization", "Bearer " + access(first))
                .cookie(refreshCookie(refreshValue(second)))).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.reason").value("TOKEN_INVALID")).andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(logoutRequest(c).cookie(refreshCookie(refreshCodec.issue()))).andExpect(status().isUnauthorized());
        mvc.perform(logoutRequest(c).cookie(refreshCookie("invalid"))).andExpect(status().isUnauthorized());
        mvc.perform(logoutRequest(c).cookie(refreshCookie(refreshValue(first)), refreshCookie(refreshValue(second))))
                .andExpect(status().isUnauthorized());
        assertThat(c.session().isInvalid()).isFalse();
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + access(first))).andExpect(status().isOk());
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + access(second))).andExpect(status().isOk());
    }

    @Test
    void logoutIsIdempotentForMissingCredentialsAndKnownExpiredCookie() throws Exception {
        var first = login(csrf(8080), register(), PASSWORD).andExpect(status().isOk()).andReturn();
        UUID sid = UUID.fromString(jwtDecoder.decode(access(first)).getClaimAsString("sid"));
        jdbc.update("UPDATE refresh_sessions SET created_at=now()-interval '8 days', expires_at=now()-interval '1 day' WHERE id=?", sid);
        jdbc.update("UPDATE refresh_tokens SET issued_at=now()-interval '8 days', expires_at=now()-interval '1 day' WHERE session_id=?", sid);
        mvc.perform(logoutRequest(csrf(8080)).cookie(refreshCookie(refreshValue(first))))
                .andExpect(status().isNoContent());
        mvc.perform(logoutRequest(csrf(8080))).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT revoked_at IS NULL FROM refresh_sessions WHERE id=?", Boolean.class, sid)).isTrue();
    }

    @Test
    void logoutRequiresOriginCsrfAndValidBearerIfPresent() throws Exception {
        var first = login(csrf(8080), register(), PASSWORD).andExpect(status().isOk()).andReturn();
        String raw = refreshValue(first);
        Csrf c = csrf(8080);
        mvc.perform(target(post("/api/auth/logout"), 8080).session(c.session()).cookie(refreshCookie(raw))
                .header("Origin", ORIGIN)).andExpect(status().isForbidden());
        mvc.perform(target(post("/api/auth/logout"), 8080).session(c.session()).cookie(refreshCookie(raw))
                .header("Origin", "http://127.0.0.1:5173").header("X-CSRF-Token", c.token()))
                .andExpect(status().isForbidden());
        mvc.perform(logoutRequest(c).cookie(refreshCookie(raw)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        var now = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var expired = signed(jwtDecoder.decode(access(first)), "foodorder", "foodorder-api",
                now.minusSeconds(901), now.minusSeconds(1));
        mvc.perform(logoutRequest(c).cookie(refreshCookie(raw)).header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.reason").value("TOKEN_EXPIRED"));
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + access(first))).andExpect(status().isOk());
        mvc.perform(logoutRequest(c).cookie(refreshCookie(raw))).andExpect(status().isNoContent());
    }

    @Test
    void concurrentLogoutAndRefreshLeaveNoUsableSession() throws Exception {
        var first = login(csrf(8080), register(), PASSWORD).andExpect(status().isOk()).andReturn();
        String raw = refreshValue(first);
        UUID sid = UUID.fromString(jwtDecoder.decode(access(first)).getClaimAsString("sid"));
        Csrf refreshCsrf = csrf(8080), logoutCsrf = csrf(8080);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timeout");
                return refresh(refreshCsrf, raw).andReturn().getResponse().getStatus();
            });
            var b = pool.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timeout");
                return mvc.perform(logoutRequest(logoutCsrf).cookie(refreshCookie(raw))).andReturn().getResponse().getStatus();
            });
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                start.countDown();
            }
            assertThat(a.get(15, TimeUnit.SECONDS)).isIn(200, 401);
            assertThat(b.get(15, TimeUnit.SECONDS)).isEqualTo(204);
        }
        assertThat(jdbc.queryForObject("SELECT revoke_reason FROM refresh_sessions WHERE id=?", String.class, sid)).isEqualTo("LOGOUT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE session_id=? AND consumed_at IS NULL AND revoked_at IS NULL", Long.class, sid)).isZero();
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + access(first))).andExpect(status().isUnauthorized());
    }

    private MockHttpServletRequestBuilder logoutRequest(Csrf csrf) {
        return target(post("/api/auth/logout"), 8080).session(csrf.session())
                .header("Origin", ORIGIN).header("X-CSRF-Token", csrf.token());
    }

    @Test
    void customerUpdatesOnlyOwnNicknameAndVersion() throws Exception {
        String email = register();
        String otherEmail = register();
        var first = login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn();
        String jwt = access(first);
        var original = users.findByEmail(email).orElseThrow();
        var other = users.findByEmail(otherEmail).orElseThrow();
        mvc.perform(profileRequest(jwt, mapper.writeValueAsString(Map.of("nickname", "새닉네임"))))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.id").value(original.getId().toString()))
                .andExpect(jsonPath("$.data.nickname").value("새닉네임"))
                .andExpect(jsonPath("$.data.email").value(email))
                .andExpect(jsonPath("$.data.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.data.isActive").value(true))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.data.accessToken").doesNotExist());
        var updated = users.findByEmail(email).orElseThrow();
        assertThat(updated.getVersion()).isEqualTo(original.getVersion()+1);
        assertThat(updated.getUpdatedAt()).isAfter(original.getUpdatedAt());
        org.junit.jupiter.api.Assertions.assertTrue(updated.getPasswordHash().equals(original.getPasswordHash()), "Password hash unchanged");
        assertThat(users.findByEmail(otherEmail).orElseThrow().getNickname()).isEqualTo(other.getNickname());
        assertThat(users.findByEmail(otherEmail).orElseThrow().getVersion()).isEqualTo(other.getVersion());
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.nickname").value("새닉네임"));
        mvc.perform(profileRequest(jwt, mapper.writeValueAsString(Map.of("nickname", "새닉네임"))))
                .andExpect(status().isOk());
        assertThat(users.findByEmail(email).orElseThrow().getVersion()).isEqualTo(updated.getVersion());
    }

    @Test
    void nicknameUsesUnicodeCodePointBoundariesAndRejectsInvalidValues() throws Exception {
        String email = register();
        String jwt = access(login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn());
        for (String value : new String[]{"😀😀", "가".repeat(30)}) {
            mvc.perform(profileRequest(jwt, mapper.writeValueAsString(Map.of("nickname", value))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.nickname").value(value));
        }
        var before = users.findByEmail(email).orElseThrow();
        for (String value : new String[]{"", "가", "가".repeat(31), "  ", "가" + (char) 0}) {
            mvc.perform(profileRequest(jwt, mapper.writeValueAsString(Map.of("nickname", value))))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.reason").value("INVALID_FIELD"));
        }
        for (String body : new String[]{"{}", "{\"nickname\":null}", "{\"nickname\":42}", "[]", "{not-json",
                "{\"nickname\":\"가나\",\"nickname\":\"다라\"}"}) {
            mvc.perform(profileRequest(jwt, body)).andExpect(status().isBadRequest());
        }
        var after = users.findByEmail(email).orElseThrow();
        assertThat(after.getVersion()).isEqualTo(before.getVersion());
        assertThat(after.getNickname()).isEqualTo(before.getNickname());
    }

    @Test
    void profileRejectsAllNonNicknameFieldsWithoutUpdatingEitherUser() throws Exception {
        String email = register(), otherEmail = register();
        var own = users.findByEmail(email).orElseThrow();
        var other = users.findByEmail(otherEmail).orElseThrow();
        String jwt = access(login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn());
        for (String field : new String[]{"id", "userId", "role", "email", "password", "passwordHash", "isActive", "status", "version"}) {
            String body = mapper.writeValueAsString(Map.of("nickname", "변경시도", field, other.getId().toString()));
            mvc.perform(profileRequest(jwt, body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.reason").value("INVALID_FIELD"));
        }
        assertThat(users.findByEmail(email).orElseThrow().getVersion()).isEqualTo(own.getVersion());
        assertThat(users.findByEmail(otherEmail).orElseThrow().getVersion()).isEqualTo(other.getVersion());
    }

    @Test
    void ownerAndAdminCannotModifyProfileButCanReadIt() throws Exception {
        for (String role : new String[]{"OWNER", "ADMIN"}) {
            String email = register();
            jdbc.update("UPDATE users SET role=? WHERE email=?", role, email);
            var before = users.findByEmail(email).orElseThrow();
            String jwt = access(login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn());
            mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.role").value(role));
            mvc.perform(profileRequest(jwt, mapper.writeValueAsString(Map.of("nickname", "변경시도"))))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.reason").value("ROLE_NOT_ALLOWED"));
            assertThat(users.findByEmail(email).orElseThrow().getVersion()).isEqualTo(before.getVersion());
        }
        // An existing JWT does not freeze the old role.
        String email = register();
        String jwt = access(login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn());
        jdbc.update("UPDATE users SET role='OWNER', version=version+1 WHERE email=?", email);
        mvc.perform(profileRequest(jwt, mapper.writeValueAsString(Map.of("nickname", "변경시도"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void profileRequiresValidBearerEvenWithRefreshCookieAndCsrfSession() throws Exception {
        String email = register();
        var first = login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn();
        String jwt = access(first);
        String body = mapper.writeValueAsString(Map.of("nickname", "변경시도"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/users/me")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
        var csrf = csrf(8080);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/users/me")
                .session(csrf.session()).cookie(refreshCookie(refreshValue(first)))
                .header("X-CSRF-Token", csrf.token()).header("Origin", ORIGIN)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
        var now = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        String expired = signed(jwtDecoder.decode(jwt), "foodorder", "foodorder-api",
                now.minusSeconds(901), now.minusSeconds(1));
        mvc.perform(profileRequest(expired, body)).andExpect(status().isUnauthorized());
        mvc.perform(logoutRequest(csrf(8080)).cookie(refreshCookie(refreshValue(first)))).andExpect(status().isNoContent());
        mvc.perform(profileRequest(jwt, body)).andExpect(status().isUnauthorized());
        assertThat(users.findByEmail(email).orElseThrow().getNickname()).isEqualTo("테스트");
    }

    @Test
    void inactiveCustomerCannotModifyProfileAndCrossOriginPreflightIsNotEnabled() throws Exception {
        String email = register();
        String jwt = access(login(csrf(8080), email, PASSWORD).andExpect(status().isOk()).andReturn());
        jdbc.update("UPDATE users SET is_active=false, deactivated_at=now(), version=version+1 WHERE email=?", email);
        mvc.perform(profileRequest(jwt, mapper.writeValueAsString(Map.of("nickname", "변경시도"))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.reason").value("ACCOUNT_INACTIVE"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options("/api/users/me")
                .header("Origin", "https://example.invalid").header("Access-Control-Request-Method", "PATCH")
                .header("Access-Control-Request-Headers", "authorization,content-type"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        assertThat(users.findByEmail(email).orElseThrow().getNickname()).isEqualTo("테스트");
    }

    private MockHttpServletRequestBuilder profileRequest(String jwt, String body) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/users/me")
                .header("Authorization", "Bearer " + jwt).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String refreshValue(MvcResult result) {
        String header = result.getResponse().getHeader("Set-Cookie");
        org.junit.jupiter.api.Assertions.assertTrue(header != null && header.startsWith("FOODORDER_REFRESH_LOCAL="),
                "Refresh cookie present");
        return header.substring("FOODORDER_REFRESH_LOCAL=".length(), header.indexOf(';'));
    }

    private jakarta.servlet.http.Cookie refreshCookie(String value) {
        return new jakarta.servlet.http.Cookie("FOODORDER_REFRESH_LOCAL", value);
    }

    private MockHttpServletRequestBuilder refreshRequest(Csrf csrf) {
        return target(post("/api/auth/refresh"), 8080).session(csrf.session())
                .header("Origin", ORIGIN).header("X-CSRF-Token", csrf.token());
    }

    private ResultActions refresh(Csrf csrf, String raw) throws Exception {
        return mvc.perform(refreshRequest(csrf).cookie(refreshCookie(raw)));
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
