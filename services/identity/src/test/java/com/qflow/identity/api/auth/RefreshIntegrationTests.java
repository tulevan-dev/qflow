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
import java.util.List;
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
class RefreshIntegrationTests {

    private static final String REGISTER_PATH = "/api/v1/auth/register";
    private static final String LOGIN_PATH = "/api/v1/auth/login";
    private static final String REFRESH_PATH = "/api/v1/auth/refresh";
    private static final String ORIGIN = "http://localhost:3000";
    private static final String CSRF_HEADER = "X-QFlow-CSRF";
    private static final String COOKIE = "refresh_token";
    private static final String EMAIL = "refresh-it@example.com";
    private static final String PASSWORD = "  refresh integration password  ";
    private static final String UNKNOWN_VALID_TOKEN = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFG";

    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactions;

    private RestTestClient client;
    private UUID userId;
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

        initialRefreshToken = loginAndExtractRefreshToken();
        StoredRefreshToken initial = storedTokenByHash(sha256(initialRefreshToken));
        initialTokenId = initial.id();
        initialFamilyId = initial.familyId();
    }

    @Test
    void rotationRevokesOldTokenAndLinksReplacement() throws NoSuchAlgorithmException {
        var response = refresh(initialRefreshToken);

        assertThat(response.getStatus().value()).isEqualTo(200);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(response.getResponseHeaders().getFirst(HttpHeaders.CACHE_CONTROL))
                .isEqualTo("no-store");
        assertValidCorrelationId(response);

        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body).containsOnlyKeys("accessToken", "tokenType", "expiresIn");
        assertThat(body).containsEntry("tokenType", "Bearer");
        assertThat(body).containsEntry("expiresIn", 600);

        ResponseCookie cookie = refreshCookie(response);
        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofDays(7));
        String rotatedToken = cookie.getValue();
        assertThat(rotatedToken).isNotEqualTo(initialRefreshToken).matches("[A-Za-z0-9_-]{43}");
        assertThat(response.getResponseBody()).doesNotContain(initialRefreshToken, rotatedToken);

        Jwt jwt = verifyJwt(accessToken(response));
        assertThat(jwt.getSubject()).isEqualTo(userId.toString());
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("ATTENDEE");

        StoredRefreshToken oldRow = storedTokenById(initialTokenId);
        StoredRefreshToken newRow = storedTokenByHash(sha256(rotatedToken));
        assertThat(oldRow.revokedAt()).isNotNull();
        assertThat(oldRow.replacedBy()).isEqualTo(newRow.id());
        assertThat(newRow.userId()).isEqualTo(userId);
        assertThat(newRow.familyId()).isEqualTo(oldRow.familyId());
        assertThat(newRow.familyExpiresAt()).isEqualTo(oldRow.familyExpiresAt());
        assertThat(newRow.expiresAt()).isEqualTo(newRow.createdAt().plus(Duration.ofDays(7)));
        assertThat(newRow.tokenHash()).isEqualTo(sha256(rotatedToken));
        assertThat(newRow.revokedAt()).isNull();
        assertThat(newRow.replacedBy()).isNull();
        assertThat(newRow.rowJson()).doesNotContain(rotatedToken);
    }

    @Test
    void reuseOfRotatedTokenRevokesWholeFamily(CapturedOutput output)
            throws NoSuchAlgorithmException {
        String otherSessionToken = loginAndExtractRefreshToken();
        UUID otherFamilyId = storedTokenByHash(sha256(otherSessionToken)).familyId();
        assertThat(otherFamilyId).isNotEqualTo(initialFamilyId);

        String rotatedToken = refreshCookie(refresh(initialRefreshToken)).getValue();

        assertRejected(refresh(initialRefreshToken));
        assertThat(activeCount(initialFamilyId)).isZero();
        assertRejected(refresh(rotatedToken));
        assertThat(activeCount(otherFamilyId)).isEqualTo(1);
        assertThat(output.getAll()).contains("Refresh token reuse detected");
    }

    @Test
    void revokedButNotRotatedTokenIsRejectedWithoutReuseLog(CapturedOutput output) {
        jdbc.update(
                "UPDATE refresh_tokens SET revoked_at = CURRENT_TIMESTAMP WHERE id = ?",
                initialTokenId);

        assertRejected(refresh(initialRefreshToken));
        assertThat(output.getAll()).doesNotContainIgnoringCase("reuse detected");
    }

    @Test
    void expiredTokenIsRejected() {
        jdbc.update(
                "UPDATE refresh_tokens SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 second' "
                        + "WHERE id = ?",
                initialTokenId);

        assertRejected(refresh(initialRefreshToken));
        assertThat(storedTokenById(initialTokenId).revokedAt()).isNull();
        assertThat(refreshTokenCount()).isEqualTo(1);
    }

    @Test
    void rotatedLifetimeIsCappedAtFamilyExpiry() throws NoSuchAlgorithmException {
        jdbc.update(
                """
                UPDATE refresh_tokens
                SET expires_at = CURRENT_TIMESTAMP + INTERVAL '1 hour',
                    family_expires_at = CURRENT_TIMESTAMP + INTERVAL '1 hour'
                WHERE id = ?
                """,
                initialTokenId);
        Instant cappedFamilyExpiry = storedTokenById(initialTokenId).familyExpiresAt();

        var response = refresh(initialRefreshToken);
        ResponseCookie cookie = refreshCookie(response);
        assertThat(cookie.getMaxAge().getSeconds()).isBetween(3590L, 3600L);

        StoredRefreshToken rotated = storedTokenByHash(sha256(cookie.getValue()));
        assertThat(rotated.expiresAt()).isEqualTo(cappedFamilyExpiry);
        assertThat(rotated.familyExpiresAt()).isEqualTo(cappedFamilyExpiry);
    }

    @ParameterizedTest
    @EnumSource(
            value = UserStatus.class,
            names = {"LOCKED", "DELETED"})
    void inactiveUserCannotRefresh(UserStatus status) {
        if (status == UserStatus.DELETED) {
            jdbc.update(
                    "UPDATE users SET status = 'DELETED', deleted_at = CURRENT_TIMESTAMP "
                            + "WHERE id = ?",
                    userId);
        } else {
            jdbc.update("UPDATE users SET status = ? WHERE id = ?", status.name(), userId);
        }

        assertRejected(refresh(initialRefreshToken));
        assertThat(storedTokenById(initialTokenId).revokedAt()).isNull();
        assertThat(refreshTokenCount()).isEqualTo(1);
    }

    @Test
    void temporaryLoginLockDoesNotEndSession() {
        jdbc.update(
                """
                UPDATE users
                SET failed_login_count = 5,
                    locked_until = CURRENT_TIMESTAMP + INTERVAL '15 minutes'
                WHERE id = ?
                """,
                userId);
        LoginState before = loginState();

        var response = refresh(initialRefreshToken);
        assertThat(response.getStatus().value()).isEqualTo(200);
        assertThat(refreshCookie(response).getValue()).isNotEqualTo(initialRefreshToken);
        assertThat(loginState()).isEqualTo(before);
    }

    @Test
    void roleGrantedAfterLoginAppearsAfterRefresh() {
        jdbc.update("INSERT INTO user_roles (user_id, role) VALUES (?, 'ORGANIZER')", userId);

        var response = refresh(initialRefreshToken);
        Jwt jwt = verifyJwt(accessToken(response));
        assertThat(jwt.getSubject()).isEqualTo(userId.toString());
        assertThat(jwt.getClaimAsStringList("roles"))
                .containsExactlyInAnyOrder("ATTENDEE", "ORGANIZER");
    }

    @ParameterizedTest
    @MethodSource("malformedOrUnknownCookies")
    void malformedOrUnknownCookieReturns401(@Nullable String cookieValue) {
        var response = refresh(cookieValue);

        assertRejected(response);
        if (cookieValue != null && !cookieValue.isEmpty()) {
            assertThat(response.getResponseBody()).doesNotContain(cookieValue);
        }
        assertThat(refreshTokenCount()).isEqualTo(1);
        assertThat(storedTokenById(initialTokenId).revokedAt()).isNull();
    }

    private static Stream<@Nullable String> malformedOrUnknownCookies() {
        return Stream.of(null, "", "garbage", "%zz", UNKNOWN_VALID_TOKEN);
    }

    @Test
    void logsContainNoTokens(CapturedOutput output) throws NoSuchAlgorithmException {
        var rotated = refresh(initialRefreshToken);
        String accessToken = accessToken(rotated);
        String rotatedToken = refreshCookie(rotated).getValue();
        assertRejected(refresh(initialRefreshToken));

        assertThat(output.getAll())
                .contains("Refresh token rotated", "Refresh token reuse detected")
                .doesNotContain(
                        initialRefreshToken,
                        rotatedToken,
                        sha256(initialRefreshToken),
                        sha256(rotatedToken),
                        accessToken);
    }

    @RepeatedTest(20)
    void concurrentRefreshWithSameTokenSucceedsOnce() throws Exception {
        // Per ADR-011, two concurrent refreshes with the same token produce one 200 and one 401,
        // and the losing request revokes the entire token family as reuse detection.
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> refreshAfterSignal(ready, start));
            var second = executor.submit(() -> refreshAfterSignal(ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<EntityExchangeResult<String>> results =
                    List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));
            assertThat(results)
                    .extracting(result -> result.getStatus().value())
                    .containsExactlyInAnyOrder(200, 401);

            EntityExchangeResult<String> winner =
                    results.stream()
                            .filter(result -> result.getStatus().value() == 200)
                            .findFirst()
                            .orElseThrow();
            EntityExchangeResult<String> loser =
                    results.stream()
                            .filter(result -> result.getStatus().value() == 401)
                            .findFirst()
                            .orElseThrow();

            String rotatedToken = refreshCookie(winner).getValue();
            assertRejected(loser);

            StoredRefreshToken oldRow = storedTokenById(initialTokenId);
            StoredRefreshToken newRow = storedTokenByHash(sha256(rotatedToken));
            assertThat(activeCount(initialFamilyId)).isZero();
            assertThat(oldRow.revokedAt()).isNotNull();
            assertThat(oldRow.replacedBy()).isEqualTo(newRow.id());
            assertThat(newRow.revokedAt()).isNotNull();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void accountLockedWhileRefreshWaitsIsRejected() throws Exception {
        var response =
                refreshWhileAccountChanges(() ->
                        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", userId));

        assertRejected(response);
        assertThat(storedTokenById(initialTokenId).revokedAt()).isNull();
        assertThat(refreshTokenCount()).isEqualTo(1);
    }

    @Test
    void roleGrantedWhileRefreshWaitsAppearsInToken() throws Exception {
        var response =
                refreshWhileAccountChanges(() ->
                        jdbc.update(
                                "INSERT INTO user_roles (user_id, role) VALUES (?, 'ORGANIZER')",
                                userId));

        Jwt jwt = verifyJwt(accessToken(response));
        assertThat(jwt.getSubject()).isEqualTo(userId.toString());
        assertThat(jwt.getClaimAsStringList("roles"))
                .containsExactlyInAnyOrder("ATTENDEE", "ORGANIZER");
        assertThat(activeCount(initialFamilyId)).isEqualTo(1);
    }

    @Test
    void tokenRevokedWhileRefreshWaitsIsRejectedWithoutReuseLog(CapturedOutput output)
            throws Exception {
        var response =
                refreshWhileAccountChanges(() ->
                        jdbc.update(
                                "UPDATE refresh_tokens SET revoked_at = CURRENT_TIMESTAMP "
                                        + "WHERE id = ?",
                                initialTokenId));

        assertRejected(response);
        assertThat(output.getAll()).doesNotContainIgnoringCase("reuse detected");
    }

    private EntityExchangeResult<String> refreshAfterSignal(
            CountDownLatch ready, CountDownLatch start) throws InterruptedException {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Timed out waiting for concurrent refresh requests");
        }
        return refresh(initialRefreshToken);
    }

    private EntityExchangeResult<String> refreshWhileAccountChanges(Runnable change)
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
                        var refresh = executor.submit(() -> refresh(initialRefreshToken));

                        // Awaitility polls on a separate connection, so pg_stat_activity
                        // reflects the blocked refresh request.
                        await().atMost(Duration.ofSeconds(10))
                                .pollInterval(Duration.ofMillis(25))
                                .until(() -> refreshWaitsFor(blockerPid));
                        return refresh;
                    });
            return pending.get(20, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    private boolean refreshWaitsFor(int blockerPid) {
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

    private String loginAndExtractRefreshToken() {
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
        return refreshCookie(response).getValue();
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

    private int refreshTokenCount() {
        return jdbc.queryForObject("SELECT count(*) FROM refresh_tokens", Integer.class);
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

    private StoredRefreshToken storedTokenById(UUID tokenId) {
        return jdbc.queryForObject(
                """
                SELECT id, user_id, token_hash, family_id, created_at, expires_at,
                       family_expires_at, revoked_at, replaced_by,
                       row_to_json(t)::text AS row_json
                FROM refresh_tokens t
                WHERE id = ?
                """,
                RefreshIntegrationTests::mapStoredRefreshToken,
                tokenId);
    }

    private StoredRefreshToken storedTokenByHash(String tokenHash) {
        return jdbc.queryForObject(
                """
                SELECT id, user_id, token_hash, family_id, created_at, expires_at,
                       family_expires_at, revoked_at, replaced_by,
                       row_to_json(t)::text AS row_json
                FROM refresh_tokens t
                WHERE token_hash = ?
                """,
                RefreshIntegrationTests::mapStoredRefreshToken,
                tokenHash);
    }

    private static StoredRefreshToken mapStoredRefreshToken(java.sql.ResultSet rs, int rowNum)
            throws java.sql.SQLException {
        OffsetDateTime revokedAt = rs.getObject("revoked_at", OffsetDateTime.class);
        return new StoredRefreshToken(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getString("token_hash"),
                rs.getObject("family_id", UUID.class),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                rs.getObject("family_expires_at", OffsetDateTime.class).toInstant(),
                revokedAt == null ? null : revokedAt.toInstant(),
                rs.getObject("replaced_by", UUID.class),
                rs.getString("row_json"));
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

    private static void assertRejected(EntityExchangeResult<String> response) {
        assertThat(response.getStatus().value()).isEqualTo(401);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getResponseHeaders().getFirst(HttpHeaders.CACHE_CONTROL))
                .isEqualTo("no-store");
        assertThat(response.getResponseHeaders().containsHeader(HttpHeaders.WWW_AUTHENTICATE))
                .isFalse();
        String correlationId = assertValidCorrelationId(response);

        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body)
                .containsEntry("type", "https://qflow.local/problems/refresh-token-invalid")
                .containsEntry("title", "Unauthorized")
                .containsEntry("status", 401)
                .containsEntry("detail", "Refresh token is invalid or expired.")
                .containsEntry("instance", REFRESH_PATH)
                .containsEntry("correlationId", correlationId);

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

    private record LoginState(int failures, @Nullable Instant lockedUntil) {}

    private record StoredRefreshToken(
            UUID id,
            UUID userId,
            String tokenHash,
            UUID familyId,
            Instant createdAt,
            Instant expiresAt,
            Instant familyExpiresAt,
            @Nullable Instant revokedAt,
            @Nullable UUID replacedBy,
            String rowJson) {}
}
