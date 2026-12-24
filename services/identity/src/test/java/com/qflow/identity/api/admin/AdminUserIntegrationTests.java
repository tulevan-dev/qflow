package com.qflow.identity.api.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.TestJwtProperties;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
class AdminUserIntegrationTests {

    private static final String REGISTER_PATH = "/api/v1/auth/register";
    private static final String LOGIN_PATH = "/api/v1/auth/login";
    private static final String REFRESH_PATH = "/api/v1/auth/refresh";
    private static final String ORIGIN = "http://localhost:3000";
    private static final String CSRF_HEADER = "X-QFlow-CSRF";
    private static final String COOKIE = "refresh_token";
    private static final String PASSWORD = "admin-integration-password";

    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactions;

    private RestTestClient client;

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
    }

    @Test
    void adminChangesRolesAndNextTokenCarriesThem(CapturedOutput output) {
        UserSession admin = loginAsAdmin("admin-roles@example.com");
        UserSession target = registerAndLogin("member-roles@example.com");

        var response =
                replaceRoles(
                        admin.accessToken(), target.userId(), List.of("ATTENDEE", "MODERATOR"));

        assertThat(response.getStatus().value()).isEqualTo(200);
        assertValidCorrelationId(response);
        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body)
                .containsOnlyKeys("id", "email", "roles", "status")
                .containsEntry("id", target.userId().toString())
                .containsEntry("roles", List.of("ATTENDEE", "MODERATOR"))
                .containsEntry("status", "ACTIVE");

        assertThat(output.getOut())
                .contains(
                        "User roles changed actorId="
                                + admin.userId()
                                + " userId="
                                + target.userId()
                                + " from=[ATTENDEE] to=[ATTENDEE, MODERATOR]");

        assertThat(verifyJwt(target.accessToken()).getClaimAsStringList("roles"))
                .containsExactly("ATTENDEE");

        var refreshed = refresh(target.refreshToken());
        assertThat(refreshed.getStatus().value()).isEqualTo(200);
        String newAccessToken = JsonPath.read(refreshed.getResponseBody(), "$.accessToken");
        assertThat(verifyJwt(newAccessToken).getClaimAsStringList("roles"))
                .containsExactly("ATTENDEE", "MODERATOR");
    }

    @Test
    void attendeeCannotPromoteSelf() {
        UserSession attendee = registerAndLogin("self-promote@example.com");

        var response =
                replaceRoles(
                        attendee.accessToken(), attendee.userId(), List.of("ATTENDEE", "ADMIN"));

        assertThat(response.getStatus().value()).isEqualTo(403);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(JsonPath.<String>read(response.getResponseBody(), "$.type"))
                .isEqualTo("https://qflow.local/problems/forbidden");
        assertThat(rolesOf(attendee.userId())).containsExactly("ATTENDEE");
    }

    @Test
    void lastActiveAdminCannotBeDemotedOrLocked() {
        UserSession soleAdmin = loginAsAdmin("sole-admin@example.com");
        UserSession lockedAdmin = loginAsAdmin("locked-admin@example.com");
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", lockedAdmin.userId());

        var demote = replaceRoles(soleAdmin.accessToken(), soleAdmin.userId(), List.of("ATTENDEE"));
        assertConflict(demote, "At least one active ADMIN is required.");

        var lock = changeStatus(soleAdmin.accessToken(), soleAdmin.userId(), "LOCKED");
        assertConflict(lock, "At least one active ADMIN is required.");

        assertThat(rolesOf(soleAdmin.userId())).containsExactlyInAnyOrder("ADMIN", "ATTENDEE");
        assertThat(statusOf(soleAdmin.userId())).isEqualTo("ACTIVE");
        assertThat(activeTokenCount(soleAdmin.userId())).isEqualTo(1);
        assertThat(refresh(soleAdmin.refreshToken()).getStatus().value()).isEqualTo(200);
    }

    @Test
    void organizerRoleCannotBeGrantedOrRemoved() {
        UserSession admin = loginAsAdmin("admin-org@example.com");
        UserSession member = registerAndLogin("member-org@example.com");

        var grant =
                replaceRoles(
                        admin.accessToken(), member.userId(), List.of("ATTENDEE", "ORGANIZER"));
        assertConflict(grant, "ORGANIZER can only be changed through organizer approval.");
        assertThat(rolesOf(member.userId())).containsExactly("ATTENDEE");

        jdbc.update(
                "INSERT INTO user_roles (user_id, role) VALUES (?, 'ORGANIZER')", member.userId());

        var remove = replaceRoles(admin.accessToken(), member.userId(), List.of("ATTENDEE"));
        assertConflict(remove, "ORGANIZER can only be changed through organizer approval.");
        assertThat(rolesOf(member.userId())).containsExactlyInAnyOrder("ATTENDEE", "ORGANIZER");
    }

    @Test
    void lockingEndsEverySession() {
        UserSession admin = loginAsAdmin("admin-lock@example.com");
        UserSession firstSession = registerAndLogin("locked-member@example.com");
        UserSession secondSession = login("locked-member@example.com", firstSession.userId());
        UserSession otherUser = registerAndLogin("other-member@example.com");

        var locked = changeStatus(admin.accessToken(), firstSession.userId(), "LOCKED");

        assertThat(locked.getStatus().value()).isEqualTo(200);
        assertThat(JsonPath.<String>read(locked.getResponseBody(), "$.status")).isEqualTo("LOCKED");
        assertThat(activeTokenCount(firstSession.userId())).isZero();

        assertThat(refresh(firstSession.refreshToken()).getStatus().value()).isEqualTo(401);
        assertThat(refresh(secondSession.refreshToken()).getStatus().value()).isEqualTo(401);

        var failedLogin =
                client.post()
                        .uri(LOGIN_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("email", "locked-member@example.com", "password", PASSWORD))
                        .exchange()
                        .expectBody(String.class)
                        .returnResult();
        assertThat(failedLogin.getStatus().value()).isEqualTo(401);
        assertThat(JsonPath.<String>read(failedLogin.getResponseBody(), "$.type"))
                .isEqualTo("https://qflow.local/problems/invalid-credentials");

        assertThat(refresh(otherUser.refreshToken()).getStatus().value()).isEqualTo(200);
    }

    @Test
    void reactivatingDoesNotRestoreSessions() {
        UserSession admin = loginAsAdmin("admin-reactivate@example.com");
        UserSession member = registerAndLogin("reactivate-member@example.com");

        assertThat(changeStatus(admin.accessToken(), member.userId(), "LOCKED").getStatus().value())
                .isEqualTo(200);
        assertThat(changeStatus(admin.accessToken(), member.userId(), "ACTIVE").getStatus().value())
                .isEqualTo(200);

        assertThat(refresh(member.refreshToken()).getStatus().value()).isEqualTo(401);

        var freshLogin =
                client.post()
                        .uri(LOGIN_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(
                                Map.of(
                                        "email",
                                        "reactivate-member@example.com",
                                        "password",
                                        PASSWORD))
                        .exchange()
                        .expectBody(String.class)
                        .returnResult();
        assertThat(freshLogin.getStatus().value()).isEqualTo(200);
    }

    @Test
    void repeatedRequestIsIdempotent(CapturedOutput output) {
        UserSession admin = loginAsAdmin("admin-idempotent@example.com");
        UserSession member = registerAndLogin("idempotent-member@example.com");

        assertThat(
                        replaceRoles(
                                        admin.accessToken(),
                                        member.userId(),
                                        List.of("ATTENDEE", "MODERATOR"))
                                .getStatus()
                                .value())
                .isEqualTo(200);
        Instant rolesUpdatedAt = updatedAtOf(member.userId());

        assertThat(
                        replaceRoles(
                                        admin.accessToken(),
                                        member.userId(),
                                        List.of("MODERATOR", "ATTENDEE"))
                                .getStatus()
                                .value())
                .isEqualTo(200);
        assertThat(updatedAtOf(member.userId())).isEqualTo(rolesUpdatedAt);
        assertThat(
                        output.getAll()
                                .lines()
                                .filter(line -> line.contains("User roles changed"))
                                .count())
                .isEqualTo(1);

        assertThat(changeStatus(admin.accessToken(), member.userId(), "LOCKED").getStatus().value())
                .isEqualTo(200);
        Instant statusUpdatedAt = updatedAtOf(member.userId());

        assertThat(changeStatus(admin.accessToken(), member.userId(), "LOCKED").getStatus().value())
                .isEqualTo(200);
        assertThat(updatedAtOf(member.userId())).isEqualTo(statusUpdatedAt);
        assertThat(
                        output.getAll()
                                .lines()
                                .filter(line -> line.contains("User status changed"))
                                .count())
                .isEqualTo(1);
    }

    @Test
    void unknownOrDeletedUserReturns404() {
        UserSession admin = loginAsAdmin("admin-404@example.com");
        UserSession deleted = registerAndLogin("deleted-member@example.com");
        jdbc.update(
                "UPDATE users SET status = 'DELETED', deleted_at = CURRENT_TIMESTAMP WHERE id = ?",
                deleted.userId());
        UUID missingId = UUID.randomUUID();

        assertNotFound(replaceRoles(admin.accessToken(), missingId, List.of("ATTENDEE")));
        assertNotFound(changeStatus(admin.accessToken(), missingId, "LOCKED"));
        assertNotFound(replaceRoles(admin.accessToken(), deleted.userId(), List.of("ATTENDEE")));
        assertNotFound(changeStatus(admin.accessToken(), deleted.userId(), "ACTIVE"));
    }

    @Test
    void demotedAdminKeepsAccessUntilTokenExpires() {
        // Accepted trade-off from P1-T01 design
        // (docs/diagrams/phase-1-identity-gateway/07-t01-design.md):
        // authorization relies on claims inside the verified stateless access JWT until exp + skew,
        // so a demoted admin can still call admin endpoints until their current token expires.
        UserSession adminA = loginAsAdmin("admin-a-tradeoff@example.com");
        UserSession adminB = loginAsAdmin("admin-b-tradeoff@example.com");

        assertThat(
                        replaceRoles(adminA.accessToken(), adminB.userId(), List.of("ATTENDEE"))
                                .getStatus()
                                .value())
                .isEqualTo(200);
        assertThat(rolesOf(adminB.userId())).containsExactly("ATTENDEE");

        var selfRestore =
                replaceRoles(adminB.accessToken(), adminB.userId(), List.of("ATTENDEE", "ADMIN"));
        assertThat(selfRestore.getStatus().value()).isEqualTo(200);
        assertThat(rolesOf(adminB.userId())).containsExactlyInAnyOrder("ADMIN", "ATTENDEE");
    }

    @Test
    void logsDoNotContainTokensOrEmails(CapturedOutput output) {
        String adminEmail = "admin-log-check@example.com";
        String targetEmail = "target-log-check@example.com";
        UserSession admin = loginAsAdmin(adminEmail);
        UserSession target = registerAndLogin(targetEmail);

        assertThat(
                        replaceRoles(
                                        admin.accessToken(),
                                        target.userId(),
                                        List.of("ATTENDEE", "MODERATOR"))
                                .getStatus()
                                .value())
                .isEqualTo(200);
        assertThat(changeStatus(admin.accessToken(), target.userId(), "LOCKED").getStatus().value())
                .isEqualTo(200);

        assertThat(output.getAll())
                .contains("User roles changed")
                .contains("User status changed")
                .doesNotContain(
                        adminEmail,
                        targetEmail,
                        admin.accessToken(),
                        admin.refreshToken(),
                        target.accessToken(),
                        target.refreshToken());
    }

    @Test
    void demotionWaitsForConcurrentAdminChange() throws Exception {
        UserSession adminA = loginAsAdmin("admin-a-wait@example.com");
        UserSession adminB = loginAsAdmin("admin-b-wait@example.com");
        var executor = Executors.newSingleThreadExecutor();
        try {
            var pending =
                    transactions.execute(status -> {
                        Integer blockerPid =
                                jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                        jdbc.queryForObject(
                                "SELECT 1 FROM pg_advisory_xact_lock(1009001)", Integer.class);
                        jdbc.update(
                                "DELETE FROM user_roles WHERE user_id = ? AND role = 'ADMIN'",
                                adminA.userId());

                        var pendingDemotion =
                                executor.submit(() ->
                                        replaceRoles(
                                                adminA.accessToken(),
                                                adminB.userId(),
                                                List.of("ATTENDEE")));

                        await().atMost(Duration.ofSeconds(5))
                                .pollInterval(Duration.ofMillis(25))
                                .until(() -> requestWaitsForAdvisoryLock(blockerPid));
                        return pendingDemotion;
                    });

            var response = pending.get(20, TimeUnit.SECONDS);
            assertConflict(response, "At least one active ADMIN is required.");
            assertThat(rolesOf(adminB.userId())).containsExactlyInAnyOrder("ADMIN", "ATTENDEE");
        } finally {
            executor.shutdownNow();
        }
    }

    @RepeatedTest(20)
    void adminsRemovingEachOtherLeaveOneActive() throws Exception {
        UserSession adminA = loginAsAdmin("admin-a-race@example.com");
        UserSession adminB = loginAsAdmin("admin-b-race@example.com");
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var demoteB =
                    executor.submit(() -> {
                        awaitStart(ready, start);
                        return replaceRoles(
                                adminA.accessToken(), adminB.userId(), List.of("ATTENDEE"));
                    });
            var lockA =
                    executor.submit(() -> {
                        awaitStart(ready, start);
                        return changeStatus(adminB.accessToken(), adminA.userId(), "LOCKED");
                    });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            var demoteResponse = demoteB.get(20, TimeUnit.SECONDS);
            var lockResponse = lockA.get(20, TimeUnit.SECONDS);

            assertThat(
                            List.of(
                                    demoteResponse.getStatus().value(),
                                    lockResponse.getStatus().value()))
                    .containsExactlyInAnyOrder(200, 409);
            assertThat(activeAdminCount()).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @RepeatedTest(20)
    void refreshRacingWithLockLeavesNoActiveSession() throws Exception {
        UserSession admin = loginAsAdmin("admin-lock-race@example.com");
        UserSession member = registerAndLogin("member-lock-race@example.com");
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var lockFuture =
                    executor.submit(() -> {
                        awaitStart(ready, start);
                        return changeStatus(admin.accessToken(), member.userId(), "LOCKED");
                    });
            var refreshFuture =
                    executor.submit(() -> {
                        awaitStart(ready, start);
                        return refresh(member.refreshToken());
                    });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            var lockResponse = lockFuture.get(20, TimeUnit.SECONDS);
            var refreshResponse = refreshFuture.get(20, TimeUnit.SECONDS);

            assertThat(lockResponse.getStatus().value()).isEqualTo(200);
            assertThat(refreshResponse.getStatus().value()).isIn(200, 401);
            assertThat(activeTokenCount(member.userId())).isZero();
        } finally {
            executor.shutdownNow();
        }
    }

    private UserSession loginAsAdmin(String email) {
        UUID userId = register(email);
        jdbc.update("INSERT INTO user_roles (user_id, role) VALUES (?, 'ADMIN')", userId);
        return login(email, userId);
    }

    private UserSession registerAndLogin(String email) {
        UUID userId = register(email);
        return login(email, userId);
    }

    private UUID register(String email) {
        String body =
                client.post()
                        .uri(REGISTER_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("email", email, "password", PASSWORD))
                        .exchange()
                        .expectStatus()
                        .isCreated()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private UserSession login(String email, UUID userId) {
        var response =
                client.post()
                        .uri(LOGIN_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("email", email, "password", PASSWORD))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(String.class)
                        .returnResult();
        String accessToken = JsonPath.read(response.getResponseBody(), "$.accessToken");
        String refreshToken = response.getResponseCookies().getFirst(COOKIE).getValue();
        return new UserSession(userId, accessToken, refreshToken);
    }

    private EntityExchangeResult<String> replaceRoles(
            String accessToken, UUID userId, List<String> roles) {
        return client.put()
                .uri("/api/v1/admin/users/{userId}/roles", userId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("roles", roles))
                .exchange()
                .expectBody(String.class)
                .returnResult();
    }

    private EntityExchangeResult<String> changeStatus(
            String accessToken, UUID userId, String status) {
        return client.patch()
                .uri("/api/v1/admin/users/{userId}/status", userId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("status", status))
                .exchange()
                .expectBody(String.class)
                .returnResult();
    }

    private EntityExchangeResult<String> refresh(String refreshCookie) {
        return client.post()
                .uri(REFRESH_PATH)
                .header(HttpHeaders.ORIGIN, ORIGIN)
                .header(CSRF_HEADER, "1")
                .header(HttpHeaders.COOKIE, COOKIE + "=" + refreshCookie)
                .exchange()
                .expectBody(String.class)
                .returnResult();
    }

    private boolean requestWaitsForAdvisoryLock(int blockerPid) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        """
                        SELECT EXISTS (
                            SELECT 1 FROM pg_stat_activity
                            WHERE datname = current_database()
                              AND wait_event_type = 'Lock'
                              AND wait_event = 'advisory'
                              AND ? = ANY(pg_blocking_pids(pid))
                        )
                        """,
                        Boolean.class,
                        blockerPid));
    }

    private List<String> rolesOf(UUID userId) {
        return jdbc.queryForList(
                "SELECT role FROM user_roles WHERE user_id = ? ORDER BY role",
                String.class,
                userId);
    }

    private String statusOf(UUID userId) {
        return jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, userId);
    }

    private Instant updatedAtOf(UUID userId) {
        return jdbc.queryForObject(
                        "SELECT updated_at FROM users WHERE id = ?", OffsetDateTime.class, userId)
                .toInstant();
    }

    private int activeTokenCount(UUID userId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL",
                Integer.class,
                userId);
    }

    private int activeAdminCount() {
        return jdbc.queryForObject(
                """
                SELECT count(*)
                FROM users u
                JOIN user_roles r ON r.user_id = u.id
                WHERE u.status = 'ACTIVE'
                  AND r.role = 'ADMIN'
                """,
                Integer.class);
    }

    private Jwt verifyJwt(String accessToken) {
        return NimbusJwtDecoder.withJwkSetUri("http://localhost:" + port + "/.well-known/jwks.json")
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build()
                .decode(accessToken);
    }

    private static void awaitStart(CountDownLatch ready, CountDownLatch start)
            throws InterruptedException {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Timed out waiting for concurrent requests");
        }
    }

    private static void assertConflict(
            EntityExchangeResult<String> response, String expectedDetail) {
        assertThat(response.getStatus().value()).isEqualTo(409);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        String correlationId = assertValidCorrelationId(response);
        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body)
                .containsEntry("type", "https://qflow.local/problems/invalid-state-transition")
                .containsEntry("status", 409)
                .containsEntry("detail", expectedDetail)
                .containsEntry("correlationId", correlationId);
    }

    private static void assertNotFound(EntityExchangeResult<String> response) {
        assertThat(response.getStatus().value()).isEqualTo(404);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        String correlationId = assertValidCorrelationId(response);
        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body)
                .containsEntry("type", "https://qflow.local/problems/not-found")
                .containsEntry("status", 404)
                .containsEntry("detail", "User was not found.")
                .containsEntry("correlationId", correlationId);
    }

    private static String assertValidCorrelationId(EntityExchangeResult<String> response) {
        String correlationId = response.getResponseHeaders().getFirst(RequestCorrelation.HEADER);
        assertThat(correlationId).isNotNull();
        assertThat(UUID.fromString(correlationId).toString()).isEqualTo(correlationId);
        return correlationId;
    }

    private record UserSession(UUID userId, String accessToken, String refreshToken) {}
}
