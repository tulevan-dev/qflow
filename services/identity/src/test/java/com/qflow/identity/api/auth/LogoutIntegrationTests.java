package com.qflow.identity.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import com.qflow.identity.domain.user.UserStatus;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.TestJwtProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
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
class LogoutIntegrationTests {

    private static final String REGISTER_PATH = "/api/v1/auth/register";
    private static final String LOGIN_PATH = "/api/v1/auth/login";
    private static final String REFRESH_PATH = "/api/v1/auth/refresh";
    private static final String LOGOUT_PATH = "/api/v1/auth/logout";
    private static final String ORIGIN = "http://localhost:3000";
    private static final String CSRF_HEADER = "X-QFlow-CSRF";
    private static final String COOKIE = "refresh_token";
    private static final String EMAIL = "logout-it@example.com";
    private static final String PASSWORD = "  logout integration password  ";
    private static final String UNKNOWN_VALID_TOKEN = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFG";

    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactions;

    private RestTestClient client;
    private UUID userId;
    private String initialAccessToken;
    private String initialRefreshToken;
    private UUID initialTokenId;
    private UUID initialFamilyId;

    @DynamicPropertySource
    static void jwtProperties(DynamicPropertyRegistry registry) {
        TestJwtProperties.register(registry);
    }

    @BeforeEach
    void setUp() throws NoSuchAlgorithmException {
        jdbc.update("DELETE FROM refresh_tokens");
        jdbc.update("DELETE FROM user_roles");
        jdbc.update("DELETE FROM users");

        var requestFactory = new JdkClientHttpRequestFactory();
        requestFactory.setReadTimeout(Duration.ofSeconds(20));
        client =
                RestTestClient.bindToServer(requestFactory)
                        .baseUrl("http://localhost:" + port)
                        .build();

        String registeredBody =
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
        userId = UUID.fromString(JsonPath.read(registeredBody, "$.id"));

        LoginSession initialSession = login();
        initialAccessToken = initialSession.accessToken();
        initialRefreshToken = initialSession.refreshToken();
        StoredRefreshToken initial = storedTokenByHash(sha256(initialRefreshToken));
        initialTokenId = initial.id();
        initialFamilyId = initial.familyId();
    }

    @Test
    void logoutRevokesSessionAndBlocksRefresh(CapturedOutput output) {
        assertLoggedOut(logout(initialRefreshToken));

        assertThat(activeCount(initialFamilyId)).isZero();
        assertRefreshRejected(refresh(initialRefreshToken));
        assertThat(output.getAll()).doesNotContainIgnoringCase("reuse detected");
    }

    @Test
    void repeatedLogoutIsIdempotent(CapturedOutput output) {
        assertLoggedOut(logout(initialRefreshToken));
        Instant firstRevokedAt = storedTokenById(initialTokenId).revokedAt();
        assertThat(firstRevokedAt).isNotNull();

        assertLoggedOut(logout(initialRefreshToken));

        assertThat(storedTokenById(initialTokenId).revokedAt()).isEqualTo(firstRevokedAt);
        long logoutLogLines =
                output.getAll().lines().filter(line -> line.contains("User logged out")).count();
        assertThat(logoutLogLines).isEqualTo(1);
    }

    @Test
    void logoutWithRotatedTokenRevokesCurrentToken() {
        String rotatedToken = refreshCookie(refresh(initialRefreshToken)).getValue();

        assertLoggedOut(logout(initialRefreshToken));

        assertThat(activeCount(initialFamilyId)).isZero();
        assertRefreshRejected(refresh(rotatedToken));
    }

    @Test
    void logoutKeepsOtherSessions() throws NoSuchAlgorithmException {
        String otherSessionToken = login().refreshToken();
        UUID otherFamilyId = storedTokenByHash(sha256(otherSessionToken)).familyId();
        assertThat(otherFamilyId).isNotEqualTo(initialFamilyId);

        assertLoggedOut(logout(initialRefreshToken));

        assertThat(activeCount(initialFamilyId)).isZero();
        var refreshed = refresh(otherSessionToken);
        assertThat(refreshed.getStatus().value()).isEqualTo(200);
    }

    @Test
    void expiredTokenLeavesRowUnchanged() {
        jdbc.update(
                "UPDATE refresh_tokens SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 second' "
                        + "WHERE id = ?",
                initialTokenId);

        assertLoggedOut(logout(initialRefreshToken));

        assertThat(storedTokenById(initialTokenId).revokedAt()).isNull();
    }

    @ParameterizedTest
    @MethodSource("unknownOrMalformedCookies")
    void unknownOrMalformedCookieReturns204(@Nullable String cookieValue) {
        assertLoggedOut(logout(cookieValue));

        assertThat(activeCount(initialFamilyId)).isEqualTo(1);
        assertThat(storedTokenById(initialTokenId).revokedAt()).isNull();
    }

    private static Stream<@Nullable String> unknownOrMalformedCookies() {
        return Stream.of(null, "", "garbage", "%zz", UNKNOWN_VALID_TOKEN);
    }

    @ParameterizedTest
    @EnumSource(
            value = UserStatus.class,
            names = {"LOCKED", "DELETED"})
    void inactiveUserCanLogOut(UserStatus status) {
        if (status == UserStatus.DELETED) {
            jdbc.update(
                    "UPDATE users SET status = 'DELETED', deleted_at = CURRENT_TIMESTAMP "
                            + "WHERE id = ?",
                    userId);
        } else {
            jdbc.update("UPDATE users SET status = ? WHERE id = ?", status.name(), userId);
        }

        assertLoggedOut(logout(initialRefreshToken));

        assertThat(activeCount(initialFamilyId)).isZero();
    }

    @Test
    void accessTokenRemainsValidAfterLogout() {
        assertLoggedOut(logout(initialRefreshToken));

        Jwt jwt = verifyJwt(initialAccessToken);
        assertThat(jwt.getSubject()).isEqualTo(userId.toString());
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("ATTENDEE");
    }

    @Test
    void logsDoNotContainTokens(CapturedOutput output) throws NoSuchAlgorithmException {
        LoginSession session = login();

        assertLoggedOut(logout(session.refreshToken()));

        assertThat(output.getAll())
                .contains("User logged out userId=" + userId)
                .doesNotContain(
                        session.refreshToken(),
                        sha256(session.refreshToken()),
                        session.accessToken());
    }

    @Test
    void tokenRotatedWhileLogoutWaitsIsAlsoRevoked() throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        try {
            var pending =
                    transactions.execute(status -> {
                        Integer blockerPid =
                                jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                        jdbc.queryForObject(
                                "SELECT id FROM users WHERE id = ? FOR UPDATE", UUID.class, userId);

                        UUID replacementId = UUID.randomUUID();
                        jdbc.update(
                                "UPDATE refresh_tokens SET revoked_at = CURRENT_TIMESTAMP "
                                        + "WHERE id = ?",
                                initialTokenId);
                        jdbc.update(
                                """
                                INSERT INTO refresh_tokens (
                                    id, user_id, token_hash, family_id,
                                    created_at, expires_at, family_expires_at
                                )
                                SELECT ?, user_id, ?, family_id,
                                       CURRENT_TIMESTAMP,
                                       LEAST(
                                           CURRENT_TIMESTAMP + INTERVAL '7 days',
                                           family_expires_at
                                       ),
                                       family_expires_at
                                FROM refresh_tokens
                                WHERE id = ?
                                """,
                                replacementId,
                                sha256Unchecked(UNKNOWN_VALID_TOKEN),
                                initialTokenId);
                        jdbc.update(
                                "UPDATE refresh_tokens SET replaced_by = ? WHERE id = ?",
                                replacementId,
                                initialTokenId);

                        var pendingLogout = executor.submit(() -> logout(initialRefreshToken));

                        await().atMost(Duration.ofSeconds(10))
                                .pollInterval(Duration.ofMillis(25))
                                .until(() -> logoutWaitsFor(blockerPid));
                        return pendingLogout;
                    });

            assertLoggedOut(pending.get(20, TimeUnit.SECONDS));
            assertThat(activeCount(initialFamilyId)).isZero();
        } finally {
            executor.shutdownNow();
        }
    }

    @RepeatedTest(20)
    void concurrentRefreshAndLogoutLeaveNoActiveToken() throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var refreshFuture =
                    executor.submit(() -> {
                        awaitStart(ready, start);
                        return refresh(initialRefreshToken);
                    });
            var logoutFuture =
                    executor.submit(() -> {
                        awaitStart(ready, start);
                        return logout(initialRefreshToken);
                    });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            var refreshResponse = refreshFuture.get(20, TimeUnit.SECONDS);
            var logoutResponse = logoutFuture.get(20, TimeUnit.SECONDS);

            assertLoggedOut(logoutResponse);
            assertThat(refreshResponse.getStatus().value()).isIn(200, 401);
            assertThat(activeCount(initialFamilyId)).isZero();
        } finally {
            executor.shutdownNow();
        }
    }

    private static void awaitStart(CountDownLatch ready, CountDownLatch start)
            throws InterruptedException {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Timed out waiting for concurrent requests");
        }
    }

    private boolean logoutWaitsFor(int blockerPid) {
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

    private LoginSession login() {
        var response =
                client.post()
                        .uri(LOGIN_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(credentials(EMAIL, PASSWORD))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(String.class)
                        .returnResult();
        String accessToken = JsonPath.read(response.getResponseBody(), "$.accessToken");
        String refreshToken = refreshCookie(response).getValue();
        return new LoginSession(accessToken, refreshToken);
    }

    private EntityExchangeResult<String> logout(@Nullable String cookieValue) {
        var request =
                client.post()
                        .uri(LOGOUT_PATH)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .header(CSRF_HEADER, "1");
        if (cookieValue != null) {
            request = request.header(HttpHeaders.COOKIE, COOKIE + "=" + cookieValue);
        }
        return request.exchange().expectBody(String.class).returnResult();
    }

    private EntityExchangeResult<String> refresh(@Nullable String cookieValue) {
        var request =
                client.post()
                        .uri(REFRESH_PATH)
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .header(CSRF_HEADER, "1");
        if (cookieValue != null) {
            request = request.header(HttpHeaders.COOKIE, COOKIE + "=" + cookieValue);
        }
        return request.exchange().expectBody(String.class).returnResult();
    }

    private int activeCount(UUID familyId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM refresh_tokens WHERE family_id = ? AND revoked_at IS NULL",
                Integer.class,
                familyId);
    }

    private StoredRefreshToken storedTokenById(UUID tokenId) {
        return jdbc.queryForObject(
                """
                SELECT id, family_id, revoked_at
                FROM refresh_tokens
                WHERE id = ?
                """,
                LogoutIntegrationTests::mapStoredRefreshToken,
                tokenId);
    }

    private StoredRefreshToken storedTokenByHash(String tokenHash) {
        return jdbc.queryForObject(
                """
                SELECT id, family_id, revoked_at
                FROM refresh_tokens
                WHERE token_hash = ?
                """,
                LogoutIntegrationTests::mapStoredRefreshToken,
                tokenHash);
    }

    private static StoredRefreshToken mapStoredRefreshToken(java.sql.ResultSet rs, int rowNum)
            throws java.sql.SQLException {
        OffsetDateTime revokedAt = rs.getObject("revoked_at", OffsetDateTime.class);
        return new StoredRefreshToken(
                rs.getObject("id", UUID.class),
                rs.getObject("family_id", UUID.class),
                revokedAt == null ? null : revokedAt.toInstant());
    }

    private Jwt verifyJwt(String accessToken) {
        return NimbusJwtDecoder.withJwkSetUri("http://localhost:" + port + "/.well-known/jwks.json")
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build()
                .decode(accessToken);
    }

    private static ResponseCookie refreshCookie(EntityExchangeResult<String> response) {
        assertThat(response.getStatus().value()).isEqualTo(200);
        assertThat(response.getResponseHeaders().get(HttpHeaders.SET_COOKIE)).hasSize(1);
        assertThat(response.getResponseCookies().get(COOKIE)).hasSize(1);
        ResponseCookie cookie = response.getResponseCookies().getFirst(COOKIE);
        assertThat(cookie.getPath()).isEqualTo("/api/v1/auth");
        assertThat(cookie.getDomain()).isNull();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.isSecure()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Strict");
        return cookie;
    }

    private static void assertLoggedOut(EntityExchangeResult<String> response) {
        assertThat(response.getStatus().value()).isEqualTo(204);
        assertThat(response.getResponseBody()).isNullOrEmpty();
        assertThat(response.getResponseHeaders().getFirst(HttpHeaders.CACHE_CONTROL))
                .isEqualTo("no-store");
        assertValidCorrelationId(response);
        assertClearedCookie(response);
    }

    private static void assertRefreshRejected(EntityExchangeResult<String> response) {
        assertThat(response.getStatus().value()).isEqualTo(401);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getResponseHeaders().getFirst(HttpHeaders.CACHE_CONTROL))
                .isEqualTo("no-store");
        String correlationId = assertValidCorrelationId(response);

        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body)
                .containsEntry("type", "https://qflow.local/problems/refresh-token-invalid")
                .containsEntry("title", "Unauthorized")
                .containsEntry("status", 401)
                .containsEntry("detail", "Refresh token is invalid or expired.")
                .containsEntry("instance", REFRESH_PATH)
                .containsEntry("correlationId", correlationId);
        assertClearedCookie(response);
    }

    private static void assertClearedCookie(EntityExchangeResult<String> response) {
        assertThat(response.getResponseHeaders().get(HttpHeaders.SET_COOKIE)).hasSize(1);
        assertThat(response.getResponseCookies().get(COOKIE)).hasSize(1);
        ResponseCookie cookie = response.getResponseCookies().getFirst(COOKIE);
        assertThat(cookie.getValue()).isEmpty();
        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ZERO);
        assertThat(cookie.getPath()).isEqualTo("/api/v1/auth");
        assertThat(cookie.getDomain()).isNull();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.isSecure()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Strict");
    }

    private static String assertValidCorrelationId(EntityExchangeResult<String> response) {
        String correlationId = response.getResponseHeaders().getFirst(RequestCorrelation.HEADER);
        assertThat(correlationId).isNotNull();
        assertThat(UUID.fromString(correlationId).toString()).isEqualTo(correlationId);
        return correlationId;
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

    private static String sha256Unchecked(String token) {
        try {
            return sha256(token);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private record LoginSession(String accessToken, String refreshToken) {}

    private record StoredRefreshToken(UUID id, UUID familyId, @Nullable Instant revokedAt) {}
}
