package com.qflow.identity.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.TestJwtProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class LoginIntegrationTests {

    private static final String LOGIN_PATH = "/api/v1/auth/login";
    private static final String REGISTER_PATH = "/api/v1/auth/register";
    private static final String EMAIL = "login-it@example.com";
    private static final String UNKNOWN_EMAIL = "unknown-login-it@example.com";
    private static final String PASSWORD = "  login integration password  ";
    private static final String WRONG_PASSWORD = "incorrect integration password";
    private static final String COOKIE = "refresh_token";

    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactions;

    private RestTestClient client;
    private UUID userId;

    @DynamicPropertySource
    static void jwtProperties(DynamicPropertyRegistry registry) {
        TestJwtProperties.register(registry);
    }

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM refresh_tokens");
        jdbc.update("DELETE FROM user_roles");
        jdbc.update("DELETE FROM users");

        var requestFactory = new JdkClientHttpRequestFactory();
        requestFactory.setReadTimeout(Duration.ofSeconds(20));
        client =
                RestTestClient.bindToServer(requestFactory)
                        .baseUrl("http://localhost:" + port)
                        .build();
        String body =
                client.post()
                        .uri(REGISTER_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(credentials(EMAIL, PASSWORD))
                        .exchange()
                        .expectStatus()
                        .isCreated()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody();
        userId = UUID.fromString(JsonPath.read(body, "$.id"));
    }

    @Test
    void successReturnsVerifiableJwtAndStoresOnlyHash() throws NoSuchAlgorithmException {
        var response = login(EMAIL, PASSWORD);
        String accessToken = accessToken(response);
        String refreshToken = refreshCookie(response).getValue();

        assertThat(response.getResponseHeaders().getFirst(HttpHeaders.CACHE_CONTROL))
                .isEqualTo("no-store");
        assertThat(response.getResponseBody()).doesNotContain(refreshToken);
        assertThat(refreshToken).matches("[A-Za-z0-9_-]{43}");
        Jwt jwt = verifyJwt(accessToken);
        assertThat(jwt.getSubject()).isEqualTo(userId.toString());
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("ATTENDEE");

        String hash = sha256(refreshToken);
        assertThat(refreshTokenCount()).isEqualTo(1);
        StoredRefreshToken stored =
                jdbc.queryForObject(
                        """
                        SELECT user_id, token_hash, created_at, expires_at, family_expires_at,
                               row_to_json(t)::text AS row_json
                        FROM refresh_tokens t
                        """,
                        (rs, rowNum) ->
                                new StoredRefreshToken(
                                        rs.getObject("user_id", UUID.class),
                                        rs.getString("token_hash"),
                                        rs.getObject("created_at", OffsetDateTime.class)
                                                .toInstant(),
                                        rs.getObject("expires_at", OffsetDateTime.class)
                                                .toInstant(),
                                        rs.getObject("family_expires_at", OffsetDateTime.class)
                                                .toInstant(),
                                        rs.getString("row_json")));
        assertThat(stored.userId()).isEqualTo(userId);
        assertThat(stored.tokenHash()).isEqualTo(hash);
        assertThat(stored.rowJson()).doesNotContain(refreshToken);
        assertThat(stored.expiresAt()).isEqualTo(stored.createdAt().plus(Duration.ofDays(7)));
        assertThat(stored.familyExpiresAt())
                .isEqualTo(stored.createdAt().plus(Duration.ofDays(30)));
    }

    @Test
    void rejectionsAreIndistinguishable() {
        var unknown = login(UNKNOWN_EMAIL, PASSWORD);
        Map<String, Object> baselineBody = rejectionBody(unknown);
        Set<String> baselineHeaders = headerNames(unknown);
        assertThat(baselineBody)
                .containsEntry("type", "https://qflow.local/problems/invalid-credentials")
                .containsEntry("title", "Unauthorized")
                .containsEntry("status", 401)
                .containsEntry("detail", "Email or password is incorrect.")
                .containsEntry("instance", LOGIN_PATH);

        assertSameRejection(login(EMAIL, WRONG_PASSWORD), baselineBody, baselineHeaders);
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", userId);
        assertSameRejection(login(EMAIL, PASSWORD), baselineBody, baselineHeaders);
        jdbc.update(
                "UPDATE users SET status = 'DELETED', deleted_at = CURRENT_TIMESTAMP WHERE id = ?",
                userId);
        assertSameRejection(login(EMAIL, PASSWORD), baselineBody, baselineHeaders);
        jdbc.update(
                """
                UPDATE users
                SET status = 'ACTIVE', deleted_at = NULL, failed_login_count = 5,
                    locked_until = CURRENT_TIMESTAMP + INTERVAL '15 minutes'
                WHERE id = ?
                """,
                userId);
        assertSameRejection(login(EMAIL, PASSWORD), baselineBody, baselineHeaders);
        assertThat(refreshTokenCount()).isZero();
    }

    @Test
    void fifthFailureLocksEvenCorrectPassword() {
        for (int attempt = 1; attempt <= 4; attempt++) {
            assertRejected(login(EMAIL, WRONG_PASSWORD));
            assertThat(loginState()).isEqualTo(new LoginState(attempt, null));
        }

        assertRejected(login(EMAIL, WRONG_PASSWORD));
        LoginState locked = loginState();
        assertThat(locked.failures()).isEqualTo(5);
        assertThat(locked.lockedUntil()).isAfter(Instant.now());
        assertThat(
                        jdbc.queryForObject(
                                "SELECT locked_until = updated_at + INTERVAL '15 minutes' FROM users WHERE id = ?",
                                Boolean.class,
                                userId))
                .isTrue();

        assertRejected(login(EMAIL, PASSWORD));
        assertThat(loginState()).isEqualTo(locked);
        assertRejected(login(EMAIL, WRONG_PASSWORD));
        assertThat(loginState()).isEqualTo(locked);
        assertThat(refreshTokenCount()).isZero();
    }

    @Test
    void canLogInAfterLockExpires() {
        expireLock();

        assertThat(login(EMAIL, PASSWORD).getStatus().value()).isEqualTo(200);
        assertThat(loginState()).isEqualTo(new LoginState(0, null));
        assertThat(refreshTokenCount()).isEqualTo(1);
    }

    @Test
    void failureAfterLockExpiresStartsFromOne() {
        expireLock();

        assertRejected(login(EMAIL, WRONG_PASSWORD));
        assertThat(loginState()).isEqualTo(new LoginState(1, null));
        assertThat(refreshTokenCount()).isZero();
    }

    @Test
    void successResetsFailureCounter() {
        for (int attempt = 0; attempt < 4; attempt++) {
            assertRejected(login(EMAIL, WRONG_PASSWORD));
        }
        assertThat(loginState()).isEqualTo(new LoginState(4, null));

        assertThat(login(EMAIL, PASSWORD).getStatus().value()).isEqualTo(200);
        assertThat(loginState()).isEqualTo(new LoginState(0, null));
        assertRejected(login(EMAIL, WRONG_PASSWORD));
        assertThat(loginState()).isEqualTo(new LoginState(1, null));
    }

    @Test
    void normalizesEmailCaseAndWhitespace() {
        assertThat(login("  " + EMAIL.toUpperCase(Locale.ROOT) + " ", PASSWORD).getStatus().value())
                .isEqualTo(200);
        assertThat(refreshTokenCount()).isEqualTo(1);
    }

    @Test
    void secondLoginStartsIndependentFamily() throws NoSuchAlgorithmException {
        String firstToken = refreshCookie(login(EMAIL, PASSWORD)).getValue();
        String firstHash = sha256(firstToken);
        UUID firstFamily =
                jdbc.queryForObject(
                        "SELECT family_id FROM refresh_tokens WHERE token_hash = ?",
                        UUID.class,
                        firstHash);

        var secondResponse =
                loginRequest(EMAIL, PASSWORD)
                        .cookie(COOKIE, firstToken)
                        .exchange()
                        .expectBody(String.class)
                        .returnResult();
        String secondToken = refreshCookie(secondResponse).getValue();
        String secondHash = sha256(secondToken);
        UUID secondFamily =
                jdbc.queryForObject(
                        "SELECT family_id FROM refresh_tokens WHERE token_hash = ?",
                        UUID.class,
                        secondHash);

        assertThat(secondToken).isNotEqualTo(firstToken);
        assertThat(secondFamily).isNotEqualTo(firstFamily);
        assertThat(refreshTokenCount()).isEqualTo(2);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM refresh_tokens WHERE token_hash = ? AND revoked_at IS NULL",
                                Integer.class,
                                firstHash))
                .isEqualTo(1);
    }

    @Test
    void logsContainNoCredentialsOrTokens(CapturedOutput output) throws NoSuchAlgorithmException {
        var success = login(EMAIL, PASSWORD);
        String accessToken = accessToken(success);
        String refreshToken = refreshCookie(success).getValue();
        assertRejected(login(EMAIL, WRONG_PASSWORD));

        assertThat(output.getAll())
                .doesNotContain(
                        EMAIL,
                        PASSWORD,
                        WRONG_PASSWORD,
                        accessToken,
                        refreshToken,
                        sha256(refreshToken),
                        "$2a$");
    }

    @Test
    void unknownEmailCostsAboutAsMuchAsWrongPassword() {
        assertRejected(login(UNKNOWN_EMAIL, PASSWORD));
        assertRejected(login(EMAIL, WRONG_PASSWORD));

        long[] unknown = new long[3];
        long[] wrong = new long[3];
        for (int i = 0; i < 3; i++) {
            unknown[i] = rejectionNanos(UNKNOWN_EMAIL, PASSWORD);
            wrong[i] = rejectionNanos(EMAIL, WRONG_PASSWORD);
        }
        Arrays.sort(unknown);
        Arrays.sort(wrong);
        double ratio = (double) unknown[1] / wrong[1];
        assertThat(ratio)
                .as("median unknown-email / wrong-password latency")
                .isGreaterThanOrEqualTo(0.5);
        assertThat(loginState()).isEqualTo(new LoginState(4, null));
    }

    @RepeatedTest(5)
    void concurrentFailuresAreAllCounted() throws Exception {
        var ready = new CountDownLatch(5);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(5);
        try {
            var logins = new ArrayList<Future<EntityExchangeResult<String>>>();
            for (int i = 0; i < 5; i++) {
                logins.add(
                        executor.submit(() -> {
                            ready.countDown();
                            if (!start.await(5, TimeUnit.SECONDS)) {
                                throw new IllegalStateException(
                                        "Timed out waiting for concurrent login requests");
                            }
                            return login(EMAIL, WRONG_PASSWORD);
                        }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (var pending : logins) {
                assertRejected(pending.get(20, TimeUnit.SECONDS));
            }
            LoginState state = loginState();
            assertThat(state.failures()).isEqualTo(5);
            assertThat(state.lockedUntil()).isAfter(Instant.now());
            assertThat(refreshTokenCount()).isZero();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void rolesGrantedWhileLoginWaitsAppearInToken() throws Exception {
        var response =
                loginWhileAccountChanges(() ->
                        jdbc.update(
                                "INSERT INTO user_roles (user_id, role) VALUES (?, 'ORGANIZER')",
                                userId));

        Jwt jwt = verifyJwt(accessToken(response));
        assertThat(jwt.getSubject()).isEqualTo(userId.toString());
        assertThat(jwt.getClaimAsStringList("roles"))
                .containsExactlyInAnyOrder("ATTENDEE", "ORGANIZER");
        assertThat(refreshTokenCount()).isEqualTo(1);
    }

    @Test
    void accountLockedWhileLoginWaitsIsRejected() throws Exception {
        var response =
                loginWhileAccountChanges(() ->
                        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", userId));

        assertRejected(response);
        assertThat(refreshTokenCount()).isZero();
    }

    private EntityExchangeResult<String> loginWhileAccountChanges(Runnable change)
            throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        try {
            var pending =
                    transactions.execute(status -> {
                        Integer blockerPid =
                                jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                        jdbc.queryForObject(
                                "SELECT id FROM users WHERE id = ? FOR UPDATE", UUID.class, userId);
                        change.run();
                        var login = executor.submit(() -> login(EMAIL, PASSWORD));

                        // Awaitility polls on a separate connection, so its activity snapshot
                        // remains current.
                        await().atMost(Duration.ofSeconds(10))
                                .pollInterval(Duration.ofMillis(25))
                                .until(() -> loginWaitsFor(blockerPid));
                        return login;
                    });
            return pending.get(20, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    private boolean loginWaitsFor(int blockerPid) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        """
                        SELECT EXISTS (
                            SELECT 1 FROM pg_stat_activity
                            WHERE datname = current_database()
                              AND wait_event_type = 'Lock'
                              AND ? = ANY(pg_blocking_pids(pid))
                              AND query ILIKE '%FOR UPDATE%'
                        )
                        """,
                        Boolean.class, blockerPid));
    }

    private void expireLock() {
        jdbc.update(
                """
                UPDATE users SET failed_login_count = 5,
                    locked_until = CURRENT_TIMESTAMP - INTERVAL '1 minute'
                WHERE id = ?
                """,
                userId);
    }

    private long rejectionNanos(String email, String password) {
        long start = System.nanoTime();
        assertRejected(login(email, password));
        return System.nanoTime() - start;
    }

    private LoginState loginState() {
        return jdbc.queryForObject(
                "SELECT failed_login_count, locked_until FROM users WHERE id = ?",
                (rs, rowNum) -> {
                    OffsetDateTime lockedUntil = rs.getObject("locked_until", OffsetDateTime.class);
                    return new LoginState(
                            rs.getInt("failed_login_count"),
                            lockedUntil == null ? null : lockedUntil.toInstant());
                },
                userId);
    }

    private int refreshTokenCount() {
        return jdbc.queryForObject("SELECT count(*) FROM refresh_tokens", Integer.class);
    }

    private Jwt verifyJwt(String accessToken) {
        return NimbusJwtDecoder.withJwkSetUri("http://localhost:" + port + "/.well-known/jwks.json")
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build()
                .decode(accessToken);
    }

    private static String accessToken(EntityExchangeResult<String> response) {
        assertThat(response.getStatus().value()).isEqualTo(200);
        return JsonPath.read(response.getResponseBody(), "$.accessToken");
    }

    private static ResponseCookie refreshCookie(EntityExchangeResult<String> response) {
        assertThat(response.getStatus().value()).isEqualTo(200);
        assertThat(response.getResponseCookies().get(COOKIE)).hasSize(1);
        ResponseCookie cookie = response.getResponseCookies().getFirst(COOKIE);
        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofDays(7));
        assertThat(cookie.getPath()).isEqualTo("/api/v1/auth");
        assertThat(cookie.getDomain()).isNull();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.isSecure()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Strict");
        return cookie;
    }

    private static void assertRejected(EntityExchangeResult<String> response) {
        assertThat(response.getStatus().value()).isEqualTo(401);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getResponseHeaders().containsHeader(HttpHeaders.SET_COOKIE)).isFalse();
    }

    private static void assertSameRejection(
            EntityExchangeResult<String> response,
            Map<String, Object> baselineBody,
            Set<String> baselineHeaders) {
        assertThat(rejectionBody(response)).isEqualTo(baselineBody);
        assertThat(headerNames(response)).isEqualTo(baselineHeaders);
    }

    private static Map<String, Object> rejectionBody(EntityExchangeResult<String> response) {
        assertRejected(response);
        Map<String, Object> body = new HashMap<>(JsonPath.read(response.getResponseBody(), "$"));
        String correlationId = response.getResponseHeaders().getFirst(RequestCorrelation.HEADER);
        assertThat(UUID.fromString(correlationId).toString()).isEqualTo(correlationId);
        assertThat(body.remove("correlationId")).isEqualTo(correlationId);
        return body;
    }

    private static Set<String> headerNames(EntityExchangeResult<String> response) {
        return response.getResponseHeaders().headerNames().stream()
                .map(name -> name.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
    }

    private EntityExchangeResult<String> login(String email, String password) {
        return loginRequest(email, password).exchange().expectBody(String.class).returnResult();
    }

    private RestTestClient.RequestHeadersSpec<?> loginRequest(String email, String password) {
        return client.post()
                .uri(LOGIN_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(credentials(email, password));
    }

    private static Map<String, String> credentials(String email, String password) {
        return Map.of("email", email, "password", password);
    }

    private static String sha256(String token) throws NoSuchAlgorithmException {
        return HexFormat.of()
                .formatHex(
                        MessageDigest.getInstance("SHA-256")
                                .digest(token.getBytes(StandardCharsets.US_ASCII)));
    }

    private record LoginState(int failures, Instant lockedUntil) {}

    private record StoredRefreshToken(
            UUID userId,
            String tokenHash,
            Instant createdAt,
            Instant expiresAt,
            Instant familyExpiresAt,
            String rowJson) {}
}
