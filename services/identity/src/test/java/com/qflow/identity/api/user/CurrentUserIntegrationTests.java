package com.qflow.identity.api.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.TestJwtProperties;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class CurrentUserIntegrationTests {

    private static final String REGISTER_PATH = "/api/v1/auth/register";
    private static final String LOGIN_PATH = "/api/v1/auth/login";
    private static final String ME_PATH = "/api/v1/users/me";
    private static final String EMAIL = "current-user@example.com";
    private static final String PASSWORD = "current-user-test-password";

    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;

    private RestTestClient client;
    private UUID userId;
    private String accessToken;

    @DynamicPropertySource
    static void jwtProperties(DynamicPropertyRegistry registry) {
        TestJwtProperties.register(registry);
    }

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM refresh_tokens");
        jdbc.update("DELETE FROM user_roles");
        jdbc.update("DELETE FROM users");
        client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();

        String registeredBody =
                client.post()
                        .uri(REGISTER_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("email", EMAIL, "password", PASSWORD))
                        .exchange()
                        .expectStatus()
                        .isCreated()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody();
        userId = UUID.fromString(JsonPath.read(registeredBody, "$.id"));

        String loginBody =
                client.post()
                        .uri(LOGIN_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("email", EMAIL, "password", PASSWORD))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody();
        accessToken = JsonPath.read(loginBody, "$.accessToken");
    }

    @Test
    void returnsAccountForValidToken() {
        var response =
                client.get()
                        .uri(ME_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .exchange()
                        .expectBody(String.class)
                        .returnResult();

        assertThat(response.getStatus().value()).isEqualTo(200);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_JSON);
        assertValidCorrelationId(response);

        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body)
                .containsOnlyKeys("id", "email", "roles", "status")
                .containsEntry("id", userId.toString())
                .containsEntry("email", EMAIL)
                .containsEntry("roles", List.of("ATTENDEE"))
                .containsEntry("status", "ACTIVE");
    }

    @Test
    void missingTokenReturns401() {
        var response = client.get().uri(ME_PATH).exchange().expectBody(String.class).returnResult();

        assertThat(response.getStatus().value()).isEqualTo(401);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getResponseHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE))
                .isEqualTo("Bearer");
        String correlationId = assertValidCorrelationId(response);

        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body)
                .containsEntry("type", "https://qflow.local/problems/invalid-token")
                .containsEntry("title", "Unauthorized")
                .containsEntry("status", 401)
                .containsEntry("detail", "Access token is missing or invalid.")
                .containsEntry("instance", ME_PATH)
                .containsEntry("correlationId", correlationId);
    }

    @Test
    void readsRolesAndStatusFromDatabase() {
        jdbc.update("INSERT INTO user_roles (user_id, role) VALUES (?, 'MODERATOR')", userId);
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", userId);

        var response =
                client.get()
                        .uri(ME_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .exchange()
                        .expectBody(String.class)
                        .returnResult();

        assertThat(response.getStatus().value()).isEqualTo(200);
        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body)
                .containsEntry("id", userId.toString())
                .containsEntry("email", EMAIL)
                .containsEntry("roles", List.of("ATTENDEE", "MODERATOR"))
                .containsEntry("status", "LOCKED");
    }

    @Test
    void deletedAccountReturns401() {
        jdbc.update(
                "UPDATE users SET status = 'DELETED', deleted_at = CURRENT_TIMESTAMP WHERE id = ?",
                userId);

        var response =
                client.get()
                        .uri(ME_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .exchange()
                        .expectBody(String.class)
                        .returnResult();

        assertThat(response.getStatus().value()).isEqualTo(401);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getResponseHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE))
                .isEqualTo("Bearer error=\"invalid_token\"");
        String correlationId = assertValidCorrelationId(response);

        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body)
                .containsEntry("type", "https://qflow.local/problems/invalid-token")
                .containsEntry("status", 401)
                .containsEntry("detail", "Access token is missing or invalid.")
                .containsEntry("instance", ME_PATH)
                .containsEntry("correlationId", correlationId);
    }

    @Test
    void responseIsNotCacheable() {
        var response =
                client.get()
                        .uri(ME_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .exchange()
                        .expectBody(String.class)
                        .returnResult();

        assertThat(response.getStatus().value()).isEqualTo(200);
        assertThat(response.getResponseHeaders().getFirst(HttpHeaders.CACHE_CONTROL))
                .contains("no-store");
    }

    private static String assertValidCorrelationId(EntityExchangeResult<String> response) {
        String correlationId = response.getResponseHeaders().getFirst(RequestCorrelation.HEADER);
        assertThat(correlationId).isNotNull();
        assertThat(UUID.fromString(correlationId).toString()).isEqualTo(correlationId);
        return correlationId;
    }
}
