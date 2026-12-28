package com.qflow.identity.api.organizer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.TestJwtProperties;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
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
class OrganizerIntegrationTests {

    private static final String REGISTER_PATH = "/api/v1/auth/register";
    private static final String LOGIN_PATH = "/api/v1/auth/login";
    private static final String REFRESH_PATH = "/api/v1/auth/refresh";
    private static final String SUBMIT_PATH = "/api/v1/organizers/profile";
    private static final String ME_PATH = "/api/v1/organizers/profile/me";
    private static final String ORIGIN = "http://localhost:3000";
    private static final String CSRF_HEADER = "X-QFlow-CSRF";
    private static final String COOKIE = "refresh_token";
    private static final String PASSWORD = "organizer-integration-password";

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
        jdbc.update("DELETE FROM organizer_profiles");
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
    void approvalGrantsOrganizerOnNextToken() {
        UserSession admin = loginAsAdmin("admin-approve@example.com");
        UserSession attendee = registerAndLogin("attendee-approve@example.com");

        var submitted = submitProfile(attendee.accessToken(), "QFlow Live");
        assertThat(submitted.getStatus().value()).isEqualTo(201);
        assertValidCorrelationId(submitted);
        Map<String, Object> submittedBody = JsonPath.read(submitted.getResponseBody(), "$");
        assertThat(submittedBody)
                .containsOnlyKeys("userId", "orgName", "status")
                .containsEntry("userId", attendee.userId().toString())
                .containsEntry("orgName", "QFlow Live")
                .containsEntry("status", "PENDING");

        var approved = approve(admin.accessToken(), attendee.userId());
        assertThat(approved.getStatus().value()).isEqualTo(200);
        assertValidCorrelationId(approved);
        String approvedVerifiedAt = JsonPath.read(approved.getResponseBody(), "$.verifiedAt");

        assertThat(profileStatusOf(attendee.userId())).isEqualTo("VERIFIED");
        assertThat(verifiedByOf(attendee.userId())).isEqualTo(admin.userId());
        assertThat(rolesOf(attendee.userId())).containsExactly("ATTENDEE", "ORGANIZER");

        assertThat(verifyJwt(attendee.accessToken()).getClaimAsStringList("roles"))
                .containsExactly("ATTENDEE");

        var refreshed = refresh(attendee.refreshToken());
        assertThat(refreshed.getStatus().value()).isEqualTo(200);
        String newAccessToken = JsonPath.read(refreshed.getResponseBody(), "$.accessToken");
        assertThat(verifyJwt(newAccessToken).getClaimAsStringList("roles"))
                .containsExactly("ATTENDEE", "ORGANIZER");

        var me = getMyProfile(attendee.accessToken());
        assertThat(me.getStatus().value()).isEqualTo(200);
        assertThat(JsonPath.<String>read(me.getResponseBody(), "$.verifiedAt"))
                .isEqualTo(approvedVerifiedAt);
    }

    @Test
    void secondApprovalConflicts() {
        UserSession adminA = loginAsAdmin("admin-a-dup@example.com");
        UserSession adminB = loginAsAdmin("admin-b-dup@example.com");
        UserSession attendee = registerAndLogin("attendee-dup@example.com");

        assertThat(submitProfile(attendee.accessToken(), "QFlow Live").getStatus().value())
                .isEqualTo(201);
        assertThat(approve(adminA.accessToken(), attendee.userId()).getStatus().value())
                .isEqualTo(200);
        UUID firstVerifier = verifiedByOf(attendee.userId());
        OffsetDateTime firstVerifiedAt = verifiedAtOf(attendee.userId());

        var second = approve(adminB.accessToken(), attendee.userId());
        assertConflict(second, "Organizer profile is not pending.");
        assertThat(verifiedByOf(attendee.userId())).isEqualTo(firstVerifier);
        assertThat(verifiedAtOf(attendee.userId())).isEqualTo(firstVerifiedAt);
    }

    @Test
    void rejectedProfileCanBeResubmitted() {
        UserSession admin = loginAsAdmin("admin-reject@example.com");
        UserSession attendee = registerAndLogin("attendee-reject@example.com");

        assertThat(submitProfile(attendee.accessToken(), "Initial Org").getStatus().value())
                .isEqualTo(201);
        var rejected = reject(admin.accessToken(), attendee.userId(), "Missing documents");
        assertThat(rejected.getStatus().value()).isEqualTo(200);
        assertThat(rolesOf(attendee.userId())).containsExactly("ATTENDEE");

        var meRejected = getMyProfile(attendee.accessToken());
        assertThat(meRejected.getStatus().value()).isEqualTo(200);
        Map<String, Object> rejectedBody = JsonPath.read(meRejected.getResponseBody(), "$");
        assertThat(rejectedBody)
                .containsOnlyKeys("userId", "orgName", "status", "rejectionReason")
                .containsEntry("status", "REJECTED")
                .containsEntry("rejectionReason", "Missing documents");

        var resubmitted = submitProfile(attendee.accessToken(), "Verified Org Name");
        assertThat(resubmitted.getStatus().value()).isEqualTo(201);
        Map<String, Object> resubmittedBody = JsonPath.read(resubmitted.getResponseBody(), "$");
        assertThat(resubmittedBody)
                .containsOnlyKeys("userId", "orgName", "status")
                .containsEntry("orgName", "Verified Org Name")
                .containsEntry("status", "PENDING");

        var approved = approve(admin.accessToken(), attendee.userId());
        assertThat(approved.getStatus().value()).isEqualTo(200);
        assertThat(profileStatusOf(attendee.userId())).isEqualTo("VERIFIED");
        assertThat(rolesOf(attendee.userId())).containsExactly("ATTENDEE", "ORGANIZER");
    }

    @Test
    void openProfileCannotBeSubmittedAgain() {
        UserSession admin = loginAsAdmin("admin-open@example.com");
        UserSession attendee = registerAndLogin("attendee-open@example.com");

        assertThat(submitProfile(attendee.accessToken(), "Original Org").getStatus().value())
                .isEqualTo(201);

        var whilePending = submitProfile(attendee.accessToken(), "Changed While Pending");
        assertConflict(whilePending, "An organizer profile is already pending or verified.");
        assertThat(orgNameOf(attendee.userId())).isEqualTo("Original Org");

        assertThat(approve(admin.accessToken(), attendee.userId()).getStatus().value())
                .isEqualTo(200);

        var whileVerified = submitProfile(attendee.accessToken(), "Changed While Verified");
        assertConflict(whileVerified, "An organizer profile is already pending or verified.");
        assertThat(orgNameOf(attendee.userId())).isEqualTo("Original Org");
    }

    @Test
    void attendeeCannotReview() {
        UserSession attendee = registerAndLogin("attendee-sec08@example.com");
        assertThat(submitProfile(attendee.accessToken(), "Self Org").getStatus().value())
                .isEqualTo(201);

        var response = approve(attendee.accessToken(), attendee.userId());
        assertForbidden(response);
        assertThat(profileStatusOf(attendee.userId())).isEqualTo("PENDING");
        assertThat(rolesOf(attendee.userId())).containsExactly("ATTENDEE");
    }

    @Test
    void adminCannotApproveOwnProfile() {
        UserSession adminA = loginAsAdmin("admin-a-self@example.com");
        UserSession adminB = loginAsAdmin("admin-b-self@example.com");

        assertThat(submitProfile(adminA.accessToken(), "Admin A Org").getStatus().value())
                .isEqualTo(201);

        var selfApprove = approve(adminA.accessToken(), adminA.userId());
        assertThat(selfApprove.getStatus().value()).isEqualTo(403);
        assertThat(selfApprove.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(JsonPath.<String>read(selfApprove.getResponseBody(), "$.type"))
                .isEqualTo("https://qflow.local/problems/forbidden");
        assertThat(JsonPath.<String>read(selfApprove.getResponseBody(), "$.detail"))
                .isEqualTo("Organizer profiles must be approved by another administrator.");
        assertThat(profileStatusOf(adminA.userId())).isEqualTo("PENDING");
        assertThat(verifiedByOf(adminA.userId())).isNull();
        assertThat(rolesOf(adminA.userId())).doesNotContain("ORGANIZER");

        var peerApprove = approve(adminB.accessToken(), adminA.userId());
        assertThat(peerApprove.getStatus().value()).isEqualTo(200);
        assertThat(profileStatusOf(adminA.userId())).isEqualTo("VERIFIED");
        assertThat(rolesOf(adminA.userId())).contains("ORGANIZER");
    }

    @Test
    void unknownUserOrProfileReturns404() {
        UserSession admin = loginAsAdmin("admin-404@example.com");
        UserSession noProfile = registerAndLogin("no-profile@example.com");
        UserSession deletedWithProfile = registerAndLogin("deleted-profile@example.com");
        assertThat(
                        submitProfile(deletedWithProfile.accessToken(), "Deleted Org")
                                .getStatus()
                                .value())
                .isEqualTo(201);
        jdbc.update(
                "UPDATE users SET status = 'DELETED', deleted_at = CURRENT_TIMESTAMP WHERE id = ?",
                deletedWithProfile.userId());
        UUID missingId = UUID.randomUUID();

        assertNotFound(approve(admin.accessToken(), missingId), "User was not found.");
        assertNotFound(reject(admin.accessToken(), missingId, "Reason"), "User was not found.");

        assertNotFound(
                approve(admin.accessToken(), noProfile.userId()),
                "Organizer profile was not found.");
        assertNotFound(
                reject(admin.accessToken(), noProfile.userId(), "Reason"),
                "Organizer profile was not found.");

        assertNotFound(
                approve(admin.accessToken(), deletedWithProfile.userId()), "User was not found.");
        assertNotFound(
                reject(admin.accessToken(), deletedWithProfile.userId(), "Reason"),
                "User was not found.");
    }

    @Test
    void listPagesPendingProfiles() {
        UserSession admin = loginAsAdmin("admin-list@example.com");
        UserSession u1 = registerAndLogin("list-1@example.com");
        UserSession u2 = registerAndLogin("list-2@example.com");
        UserSession u3 = registerAndLogin("list-3@example.com");

        assertThat(submitProfile(u1.accessToken(), "Org 1").getStatus().value()).isEqualTo(201);
        assertThat(submitProfile(u2.accessToken(), "Org 2").getStatus().value()).isEqualTo(201);
        assertThat(submitProfile(u3.accessToken(), "Org 3").getStatus().value()).isEqualTo(201);

        List<String> expectedOrder =
                Stream.of(u1.userId(), u2.userId(), u3.userId())
                        .sorted(Comparator.comparing(UUID::toString))
                        .map(UUID::toString)
                        .toList();

        var firstPage = listOrganizers(admin.accessToken(), "?size=2");
        assertThat(firstPage.getStatus().value()).isEqualTo(200);
        assertThat(JsonPath.<List<String>>read(firstPage.getResponseBody(), "$.items[*].userId"))
                .containsExactly(expectedOrder.get(0), expectedOrder.get(1));
        assertThat(JsonPath.<Boolean>read(firstPage.getResponseBody(), "$.hasNext")).isTrue();

        var secondPage = listOrganizers(admin.accessToken(), "?page=1&size=2");
        assertThat(secondPage.getStatus().value()).isEqualTo(200);
        assertThat(JsonPath.<List<String>>read(secondPage.getResponseBody(), "$.items[*].userId"))
                .containsExactly(expectedOrder.get(2));
        assertThat(JsonPath.<Boolean>read(secondPage.getResponseBody(), "$.hasNext")).isFalse();

        var extremePage = listOrganizers(admin.accessToken(), "?page=2147483647&size=100");
        assertThat(extremePage.getStatus().value()).isEqualTo(200);
        assertThat(JsonPath.<List<Object>>read(extremePage.getResponseBody(), "$.items")).isEmpty();
        assertThat(JsonPath.<Boolean>read(extremePage.getResponseBody(), "$.hasNext")).isFalse();
    }

    @Test
    void rolesEndpointStillCannotTouchOrganizer() {
        UserSession admin = loginAsAdmin("admin-roles-org@example.com");
        UserSession attendee = registerAndLogin("attendee-roles-org@example.com");

        assertThat(submitProfile(attendee.accessToken(), "QFlow Org").getStatus().value())
                .isEqualTo(201);
        assertThat(approve(admin.accessToken(), attendee.userId()).getStatus().value())
                .isEqualTo(200);

        var stripOrganizer =
                replaceRoles(admin.accessToken(), attendee.userId(), List.of("ATTENDEE"));
        assertConflict(stripOrganizer, "ORGANIZER can only be changed through organizer approval.");

        var keepOrganizer =
                replaceRoles(
                        admin.accessToken(),
                        attendee.userId(),
                        List.of("ATTENDEE", "ORGANIZER", "MODERATOR"));
        assertThat(keepOrganizer.getStatus().value()).isEqualTo(200);
        assertThat(rolesOf(attendee.userId()))
                .containsExactly("ATTENDEE", "MODERATOR", "ORGANIZER");
    }

    @Test
    void logsReviewWithoutPersonalText(CapturedOutput output) {
        String adminEmail = "admin-log@example.com";
        String attendeeEmail = "attendee-log@example.com";
        String orgName = "Private Org Name 98765";
        String reason = "Private Rejection Reason 54321";

        UserSession admin = loginAsAdmin(adminEmail);
        UserSession attendee = registerAndLogin(attendeeEmail);

        assertThat(submitProfile(attendee.accessToken(), orgName).getStatus().value())
                .isEqualTo(201);
        assertThat(reject(admin.accessToken(), attendee.userId(), reason).getStatus().value())
                .isEqualTo(200);
        assertThat(submitProfile(attendee.accessToken(), orgName).getStatus().value())
                .isEqualTo(201);
        assertThat(approve(admin.accessToken(), attendee.userId()).getStatus().value())
                .isEqualTo(200);

        assertThat(output.getAll())
                .contains("Organizer profile submitted userId=" + attendee.userId())
                .contains(
                        "Organizer profile rejected actorId="
                                + admin.userId()
                                + " userId="
                                + attendee.userId())
                .contains(
                        "Organizer profile approved actorId="
                                + admin.userId()
                                + " userId="
                                + attendee.userId())
                .doesNotContain(
                        orgName,
                        reason,
                        adminEmail,
                        attendeeEmail,
                        admin.accessToken(),
                        admin.refreshToken(),
                        attendee.accessToken(),
                        attendee.refreshToken());
    }

    @Test
    void roleFailureRollsBackVerification() {
        UserSession admin = loginAsAdmin("admin-rb-role@example.com");
        UserSession attendee = registerAndLogin("attendee-rb-role@example.com");
        assertThat(submitProfile(attendee.accessToken(), "Rollback Org").getStatus().value())
                .isEqualTo(201);

        jdbc.execute(
                "ALTER TABLE user_roles ADD CONSTRAINT ck_test_fail CHECK (role <> 'ORGANIZER')");
        try {
            var response = approve(admin.accessToken(), attendee.userId());
            assertThat(response.getStatus().value()).isEqualTo(500);
        } finally {
            jdbc.execute("ALTER TABLE user_roles DROP CONSTRAINT IF EXISTS ck_test_fail");
        }

        assertThat(profileStatusOf(attendee.userId())).isEqualTo("PENDING");
        assertThat(verifiedByOf(attendee.userId())).isNull();
        assertThat(verifiedAtOf(attendee.userId())).isNull();
        assertThat(rolesOf(attendee.userId())).containsExactly("ATTENDEE");
    }

    @Test
    void verificationFailureRollsBackRole() {
        UserSession admin = loginAsAdmin("admin-rb-prof@example.com");
        UserSession attendee = registerAndLogin("attendee-rb-prof@example.com");
        assertThat(submitProfile(attendee.accessToken(), "Rollback Org").getStatus().value())
                .isEqualTo(201);

        jdbc.execute(
                "ALTER TABLE organizer_profiles ADD CONSTRAINT ck_test_fail"
                        + " CHECK (status <> 'VERIFIED')");
        try {
            var response = approve(admin.accessToken(), attendee.userId());
            assertThat(response.getStatus().value()).isEqualTo(500);
        } finally {
            jdbc.execute("ALTER TABLE organizer_profiles DROP CONSTRAINT IF EXISTS ck_test_fail");
        }

        assertThat(rolesOf(attendee.userId())).containsExactly("ATTENDEE");
        assertThat(profileStatusOf(attendee.userId())).isEqualTo("PENDING");
    }

    @Test
    void approvalWaitsForAdvisoryLock() throws Exception {
        UserSession admin = loginAsAdmin("admin-lock-wait@example.com");
        UserSession attendee = registerAndLogin("attendee-lock-wait@example.com");
        assertThat(submitProfile(attendee.accessToken(), "Lock Wait Org").getStatus().value())
                .isEqualTo(201);

        var executor = Executors.newSingleThreadExecutor();
        try {
            var pending =
                    transactions.execute(status -> {
                        Integer blockerPid =
                                jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                        jdbc.queryForObject(
                                "SELECT 1 FROM pg_advisory_xact_lock(1009001)", Integer.class);

                        var future =
                                executor.submit(
                                        () -> approve(admin.accessToken(), attendee.userId()));

                        await().atMost(Duration.ofSeconds(5))
                                .pollInterval(Duration.ofMillis(25))
                                .until(() -> requestWaitsForAdvisoryLock(blockerPid));
                        return future;
                    });

            var response = pending.get(20, TimeUnit.SECONDS);
            assertThat(response.getStatus().value()).isEqualTo(200);
            assertThat(profileStatusOf(attendee.userId())).isEqualTo("VERIFIED");
            assertThat(rolesOf(attendee.userId())).contains("ORGANIZER");
        } finally {
            executor.shutdownNow();
        }
    }

    @RepeatedTest(10)
    void crossApprovalsDoNotDeadlock() throws Exception {
        UserSession adminA = loginAsAdmin("admin-a-cross@example.com");
        UserSession adminB = loginAsAdmin("admin-b-cross@example.com");
        assertThat(submitProfile(adminA.accessToken(), "Admin A Org").getStatus().value())
                .isEqualTo(201);
        assertThat(submitProfile(adminB.accessToken(), "Admin B Org").getStatus().value())
                .isEqualTo(201);

        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var approveB =
                    executor.submit(() -> {
                        awaitStart(ready, start);
                        return approve(adminA.accessToken(), adminB.userId());
                    });
            var approveA =
                    executor.submit(() -> {
                        awaitStart(ready, start);
                        return approve(adminB.accessToken(), adminA.userId());
                    });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            var responseB = approveB.get(20, TimeUnit.SECONDS);
            var responseA = approveA.get(20, TimeUnit.SECONDS);

            assertThat(responseB.getStatus().value()).isEqualTo(200);
            assertThat(responseA.getStatus().value()).isEqualTo(200);
            assertThat(profileStatusOf(adminA.userId())).isEqualTo("VERIFIED");
            assertThat(profileStatusOf(adminB.userId())).isEqualTo("VERIFIED");
        } finally {
            executor.shutdownNow();
        }
    }

    @RepeatedTest(10)
    void concurrentSubmissionsCreateOneProfile() throws Exception {
        UserSession attendee = registerAndLogin("attendee-race-submit@example.com");
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first =
                    executor.submit(() -> {
                        awaitStart(ready, start);
                        return submitProfile(attendee.accessToken(), "Concurrent Org 1");
                    });
            var second =
                    executor.submit(() -> {
                        awaitStart(ready, start);
                        return submitProfile(attendee.accessToken(), "Concurrent Org 2");
                    });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            var r1 = first.get(20, TimeUnit.SECONDS);
            var r2 = second.get(20, TimeUnit.SECONDS);

            assertThat(List.of(r1.getStatus().value(), r2.getStatus().value()))
                    .containsExactlyInAnyOrder(201, 409);
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM organizer_profiles WHERE user_id = ?",
                                    Integer.class,
                                    attendee.userId()))
                    .isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @RepeatedTest(10)
    void approveRacingRejectHasOneWinner() throws Exception {
        UserSession adminA = loginAsAdmin("admin-a-race@example.com");
        UserSession adminB = loginAsAdmin("admin-b-race@example.com");
        UserSession attendee = registerAndLogin("attendee-race-review@example.com");
        assertThat(submitProfile(attendee.accessToken(), "Race Org").getStatus().value())
                .isEqualTo(201);

        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var approveFuture =
                    executor.submit(() -> {
                        awaitStart(ready, start);
                        return approve(adminA.accessToken(), attendee.userId());
                    });
            var rejectFuture =
                    executor.submit(() -> {
                        awaitStart(ready, start);
                        return reject(adminB.accessToken(), attendee.userId(), "Missing ID");
                    });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            var approveResponse = approveFuture.get(20, TimeUnit.SECONDS);
            var rejectResponse = rejectFuture.get(20, TimeUnit.SECONDS);

            assertThat(
                            List.of(
                                    approveResponse.getStatus().value(),
                                    rejectResponse.getStatus().value()))
                    .containsExactlyInAnyOrder(200, 409);
            boolean verified = "VERIFIED".equals(profileStatusOf(attendee.userId()));
            boolean hasOrganizer = rolesOf(attendee.userId()).contains("ORGANIZER");
            assertThat(hasOrganizer).isEqualTo(verified);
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

    private EntityExchangeResult<String> submitProfile(String accessToken, String orgName) {
        return client.post()
                .uri(SUBMIT_PATH)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("orgName", orgName))
                .exchange()
                .expectBody(String.class)
                .returnResult();
    }

    private EntityExchangeResult<String> getMyProfile(String accessToken) {
        return client.get()
                .uri(ME_PATH)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .exchange()
                .expectBody(String.class)
                .returnResult();
    }

    private EntityExchangeResult<String> listOrganizers(String accessToken, String query) {
        return client.get()
                .uri("/api/v1/admin/organizers" + query)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .exchange()
                .expectBody(String.class)
                .returnResult();
    }

    private EntityExchangeResult<String> approve(String accessToken, UUID userId) {
        return client.post()
                .uri("/api/v1/admin/organizers/{userId}/approve", userId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .exchange()
                .expectBody(String.class)
                .returnResult();
    }

    private EntityExchangeResult<String> reject(String accessToken, UUID userId, String reason) {
        return client.post()
                .uri("/api/v1/admin/organizers/{userId}/reject", userId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("reason", reason))
                .exchange()
                .expectBody(String.class)
                .returnResult();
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

    private String profileStatusOf(UUID userId) {
        return jdbc.queryForObject(
                "SELECT status FROM organizer_profiles WHERE user_id = ?", String.class, userId);
    }

    private String orgNameOf(UUID userId) {
        return jdbc.queryForObject(
                "SELECT org_name FROM organizer_profiles WHERE user_id = ?", String.class, userId);
    }

    private UUID verifiedByOf(UUID userId) {
        return jdbc.queryForObject(
                "SELECT verified_by FROM organizer_profiles WHERE user_id = ?", UUID.class, userId);
    }

    private OffsetDateTime verifiedAtOf(UUID userId) {
        return jdbc.queryForObject(
                "SELECT verified_at FROM organizer_profiles WHERE user_id = ?",
                OffsetDateTime.class,
                userId);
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

    private static void assertForbidden(EntityExchangeResult<String> response) {
        assertThat(response.getStatus().value()).isEqualTo(403);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        String correlationId = assertValidCorrelationId(response);
        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body)
                .containsEntry("type", "https://qflow.local/problems/forbidden")
                .containsEntry("status", 403)
                .containsEntry("correlationId", correlationId);
    }

    private static void assertNotFound(
            EntityExchangeResult<String> response, String expectedDetail) {
        assertThat(response.getStatus().value()).isEqualTo(404);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        String correlationId = assertValidCorrelationId(response);
        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body)
                .containsEntry("type", "https://qflow.local/problems/not-found")
                .containsEntry("status", 404)
                .containsEntry("detail", expectedDetail)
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
