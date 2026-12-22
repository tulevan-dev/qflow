package com.qflow.identity.api.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.TestJwtProperties;
import java.nio.charset.StandardCharsets;
import java.util.Map;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class RegisterIntegrationTests {

    private static final String PATH = "/api/v1/auth/register";
    private static final String EMAIL = "registration-it@example.com";
    private static final String UPPERCASE_EMAIL = "REGISTRATION-IT@Example.COM";
    private static final String PASSWORD = "  registration test password  ";

    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;

    private RestTestClient client;

    @DynamicPropertySource
    static void jwtProperties(DynamicPropertyRegistry registry) {
        TestJwtProperties.register(registry);
    }

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM user_roles");
        jdbc.update("DELETE FROM users");
        client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void registersUserWithAttendeeRoleAndBcryptHash() {
        register(credentials(EMAIL))
                .expectStatus()
                .isCreated()
                .expectHeader()
                .exists(RequestCorrelation.HEADER)
                .expectBody()
                .jsonPath("$.email")
                .isEqualTo(EMAIL)
                .jsonPath("$.roles[0]")
                .isEqualTo("ATTENDEE")
                .jsonPath("$.passwordHash")
                .doesNotExist();

        assertThat(countRegistrations()).isEqualTo(1);
        assertActiveAttendee();
        String hash = jdbc.queryForObject("SELECT password_hash FROM users", String.class);
        assertThat(hash).startsWith("$2a$12$").isNotEqualTo(PASSWORD);
    }

    @Test
    void duplicateEmailDifferingInCaseReturns409(CapturedOutput output) {
        register(credentials(EMAIL)).expectStatus().isCreated();
        expectDuplicate(UPPERCASE_EMAIL);

        assertThat(countRegistrations()).isEqualTo(1);
        assertThat(output.getAll()).doesNotContain(EMAIL, UPPERCASE_EMAIL, PASSWORD, "$2a$");
    }

    @Test
    void normalizesEmailBeforeUniquenessCheck() {
        register(credentials("  " + UPPERCASE_EMAIL + " "))
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.email")
                .isEqualTo(EMAIL);

        assertThat(jdbc.queryForObject("SELECT email FROM users", String.class)).isEqualTo(EMAIL);
        expectDuplicate(EMAIL);
    }

    @Test
    void ignoresClientSuppliedIdStatusAndRoles() {
        String suppliedId = "00000000-0000-0000-0000-000000000001";
        register(
                        Map.of(
                                "email", EMAIL,
                                "password", PASSWORD,
                                "id", suppliedId,
                                "status", "LOCKED",
                                "roles", new String[] {"ADMIN"}))
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.roles[0]")
                .isEqualTo("ATTENDEE")
                .jsonPath("$.id")
                .value(id -> {
                    assertThat(id).isNotEqualTo(suppliedId);
                    assertThat(jdbc.queryForObject("SELECT id::text FROM users", String.class))
                            .isEqualTo(id);
                });
        assertActiveAttendee();
    }

    @RepeatedTest(5)
    void concurrentRegistrationsWithSameEmailCreateExactlyOneUser() throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> registerAfterSignal(EMAIL, ready, start));
            var second = executor.submit(() -> registerAfterSignal(UPPERCASE_EMAIL, ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            assertThat(
                            new int[] {
                                first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)
                            })
                    .containsExactlyInAnyOrder(201, 409);
            assertThat(countRegistrations()).isEqualTo(1);
            assertActiveAttendee();
        } finally {
            executor.shutdownNow();
        }
    }

    private int registerAfterSignal(String email, CountDownLatch ready, CountDownLatch start)
            throws InterruptedException {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Timed out waiting for both registration requests");
        }
        return register(credentials(email)).expectBody().returnResult().getStatus().value();
    }

    private void expectDuplicate(String email) {
        register(credentials(email))
                .expectStatus()
                .isEqualTo(409)
                .expectHeader()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader()
                .exists(RequestCorrelation.HEADER)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo("https://qflow.local/problems/email-already-registered")
                .consumeWith(result ->
                        assertThat(new String(result.getResponseBody(), StandardCharsets.UTF_8))
                                .doesNotContain(email));
    }

    private int countRegistrations() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM users WHERE lower(email) = ?", Integer.class, EMAIL);
    }

    private void assertActiveAttendee() {
        assertThat(jdbc.queryForObject("SELECT status FROM users", String.class))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForList("SELECT role FROM user_roles", String.class))
                .containsExactly("ATTENDEE");
    }

    private Map<String, String> credentials(String email) {
        return Map.of("email", email, "password", PASSWORD);
    }

    private RestTestClient.ResponseSpec register(Map<String, ?> request) {
        return client.post()
                .uri(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange();
    }
}
