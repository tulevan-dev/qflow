package com.qflow.identity.api.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.jayway.jsonpath.JsonPath;
import com.qflow.identity.application.port.AccessTokenIssuer;
import com.qflow.identity.config.JwtProperties;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.infrastructure.observability.IdentityCorrelationFilter;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.infrastructure.security.JwtIssuer;
import com.qflow.identity.infrastructure.security.RsaKeyRing;
import com.qflow.identity.support.TestJwtProperties;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.slf4j.event.KeyValuePair;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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

@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class SecurityIntegrationTests {

    private static final String REGISTER_PATH = "/api/v1/auth/register";
    private static final String LOGIN_PATH = "/api/v1/auth/login";
    private static final String REFRESH_PATH = "/api/v1/auth/refresh";
    private static final String LOGOUT_PATH = "/api/v1/auth/logout";
    private static final String JWKS_PATH = "/.well-known/jwks.json";
    private static final String HEALTH_PATH = "/actuator/health";
    private static final String ORIGIN = "http://localhost:3000";
    private static final String CSRF_HEADER = "X-QFlow-CSRF";

    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AccessTokenIssuer accessTokenIssuer;
    @Autowired private RsaKeyRing keyRing;
    @Autowired private JwtProperties jwtProperties;
    @Autowired private Clock clock;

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
        client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void unknownPathRequiresToken() {
        var unauthenticated =
                client.get()
                        .uri("/api/v1/does-not-exist")
                        .exchange()
                        .expectBody(String.class)
                        .returnResult();

        assertThat(unauthenticated.getStatus().value()).isEqualTo(401);
        assertThat(unauthenticated.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(unauthenticated.getResponseHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE))
                .isEqualTo("Bearer");
        String unauthCorrelationId = assertValidCorrelationId(unauthenticated);
        Map<String, Object> unauthBody = JsonPath.read(unauthenticated.getResponseBody(), "$");
        assertThat(unauthBody)
                .containsEntry("type", "https://qflow.local/problems/invalid-token")
                .containsEntry("title", "Unauthorized")
                .containsEntry("status", 401)
                .containsEntry("detail", "Access token is missing or invalid.")
                .containsEntry("instance", "/api/v1/does-not-exist")
                .containsEntry("correlationId", unauthCorrelationId);

        String validToken = issueToken(Set.of(Role.ATTENDEE));
        var authenticated =
                client.get()
                        .uri("/api/v1/does-not-exist")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken)
                        .exchange()
                        .expectBody(String.class)
                        .returnResult();

        assertThat(authenticated.getStatus().value()).isEqualTo(404);
        assertThat(authenticated.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        String authCorrelationId = assertValidCorrelationId(authenticated);
        Map<String, Object> authBody = JsonPath.read(authenticated.getResponseBody(), "$");
        assertThat(authBody)
                .containsEntry("type", "https://qflow.local/problems/not-found")
                .containsEntry("status", 404)
                .containsEntry("correlationId", authCorrelationId);
    }

    @Test
    void expiredTokenReturnsTokenExpired() {
        String expiredToken = issueExpiredToken(Set.of(Role.ATTENDEE));

        var response =
                client.get()
                        .uri("/api/v1/does-not-exist")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken)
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
                .containsEntry("type", "https://qflow.local/problems/token-expired")
                .containsEntry("title", "Unauthorized")
                .containsEntry("status", 401)
                .containsEntry("detail", "Access token has expired.")
                .containsEntry("instance", "/api/v1/does-not-exist")
                .containsEntry("correlationId", correlationId);
    }

    @ParameterizedTest
    @MethodSource("malformedAuthorizations")
    void malformedAuthorizationReturns401(String headerValue, String expectedChallenge) {
        var response =
                client.get()
                        .uri("/api/v1/does-not-exist")
                        .header(HttpHeaders.AUTHORIZATION, headerValue)
                        .exchange()
                        .expectBody(String.class)
                        .returnResult();

        assertThat(response.getStatus().value()).isEqualTo(401);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getResponseHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE))
                .isEqualTo(expectedChallenge);
        String correlationId = assertValidCorrelationId(response);
        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body)
                .containsEntry("type", "https://qflow.local/problems/invalid-token")
                .containsEntry("status", 401)
                .containsEntry("correlationId", correlationId);
    }

    private static Stream<Arguments> malformedAuthorizations() {
        String invalidToken = "Bearer error=\"invalid_token\"";
        return Stream.of(
                Arguments.of("Basic abc", "Bearer"),
                Arguments.of("Bearer", invalidToken),
                Arguments.of("Bearer @@", invalidToken),
                Arguments.of("Bearer " + "a".repeat(6000), invalidToken));
    }

    @Test
    void attendeeCannotReachAdminPath() {
        String attendeeToken = issueToken(Set.of(Role.ATTENDEE));

        var response =
                client.get()
                        .uri("/api/v1/admin/anything")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + attendeeToken)
                        .exchange()
                        .expectBody(String.class)
                        .returnResult();

        assertThat(response.getStatus().value()).isEqualTo(403);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getResponseHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isNull();
        String correlationId = assertValidCorrelationId(response);
        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body)
                .containsEntry("type", "https://qflow.local/problems/forbidden")
                .containsEntry("title", "Forbidden")
                .containsEntry("status", 403)
                .containsEntry("detail", "You do not have permission to perform this operation.")
                .containsEntry("instance", "/api/v1/admin/anything")
                .containsEntry("correlationId", correlationId);
    }

    @Test
    void publicEndpointsIgnoreInvalidBearer() {
        String expiredBearer = "Bearer " + issueExpiredToken(Set.of(Role.ATTENDEE));

        client.get()
                .uri(JWKS_PATH)
                .header(HttpHeaders.AUTHORIZATION, expiredBearer)
                .exchange()
                .expectStatus()
                .isOk();

        client.get()
                .uri(HEALTH_PATH)
                .header(HttpHeaders.AUTHORIZATION, expiredBearer)
                .exchange()
                .expectStatus()
                .isOk();

        client.post()
                .uri(LOGOUT_PATH)
                .header(HttpHeaders.AUTHORIZATION, expiredBearer)
                .header(HttpHeaders.ORIGIN, ORIGIN)
                .header(CSRF_HEADER, "1")
                .exchange()
                .expectStatus()
                .isNoContent();

        String email = "public-bearer@example.com";
        String password = "public-bearer-test-password";
        client.post()
                .uri(REGISTER_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("email", email, "password", password))
                .exchange()
                .expectStatus()
                .isCreated();

        var loginResponse =
                client.post()
                        .uri(LOGIN_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("email", email, "password", password))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(String.class)
                        .returnResult();
        String refreshCookie =
                loginResponse.getResponseCookies().getFirst("refresh_token").getValue();

        client.post()
                .uri(REFRESH_PATH)
                .header(HttpHeaders.AUTHORIZATION, expiredBearer)
                .header(HttpHeaders.ORIGIN, ORIGIN)
                .header(CSRF_HEADER, "1")
                .header(HttpHeaders.COOKIE, "refresh_token=" + refreshCookie)
                .exchange()
                .expectStatus()
                .isOk();
    }

    @Test
    void wrongMethodOnPublicPathStays405() {
        var response =
                client.get().uri(LOGOUT_PATH).exchange().expectBody(String.class).returnResult();

        assertThat(response.getStatus().value()).isEqualTo(405);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        String correlationId = assertValidCorrelationId(response);
        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body)
                .containsEntry("type", "https://qflow.local/problems/method-not-allowed")
                .containsEntry("status", 405)
                .containsEntry("correlationId", correlationId);
    }

    @Test
    void firewallRejectionUsesProblemDetails() {
        var response =
                client.get()
                        .uri("/api/v1/users/me;x=1")
                        .exchange()
                        .expectBody(String.class)
                        .returnResult();

        assertThat(response.getStatus().value()).isEqualTo(400);
        assertThat(response.getResponseHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        String correlationId = assertValidCorrelationId(response);
        Map<String, Object> body = JsonPath.read(response.getResponseBody(), "$");
        assertThat(body).containsEntry("status", 400).containsEntry("correlationId", correlationId);
    }

    @Test
    void rejectedRequestIsLoggedWithCorrelationId() {
        String correlationId = UUID.randomUUID().toString();
        Logger filterLogger = (Logger) LoggerFactory.getLogger(IdentityCorrelationFilter.class);
        var appender = new CapturingAppender();
        appender.setContext(filterLogger.getLoggerContext());
        appender.start();
        filterLogger.addAppender(appender);

        try {
            var response =
                    client.get()
                            .uri("/api/v1/does-not-exist")
                            .header(RequestCorrelation.HEADER, correlationId)
                            .exchange()
                            .expectBody(String.class)
                            .returnResult();

            assertThat(response.getStatus().value()).isEqualTo(401);
            assertThat(response.getResponseHeaders().getFirst(RequestCorrelation.HEADER))
                    .isEqualTo(correlationId);
            // The filter logs on the server thread, possibly after the client has the response.
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() ->
                            assertThat(appender.events)
                                    .filteredOn(event ->
                                            correlationId.equals(
                                                    event.getMDCPropertyMap().get("correlationId")))
                                    .singleElement()
                                    .satisfies(event -> {
                                        assertThat(event.getFormattedMessage())
                                                .isEqualTo("request completed");
                                        assertThat(event.getKeyValuePairs())
                                                .contains(new KeyValuePair("status", 401));
                                    }));
        } finally {
            filterLogger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void noGeneratedPassword(CapturedOutput output) {
        assertThat(output.getAll()).doesNotContainIgnoringCase("generated security password");
    }

    private String issueToken(Set<Role> roles) {
        return accessTokenIssuer.issue(UUID.randomUUID(), roles).token();
    }

    private String issueExpiredToken(Set<Role> roles) {
        JwtIssuer expiredIssuer =
                new JwtIssuer(keyRing, jwtProperties, Clock.offset(clock, Duration.ofHours(-1)));
        return expiredIssuer.issue(UUID.randomUUID(), roles).token();
    }

    private static String assertValidCorrelationId(EntityExchangeResult<String> response) {
        String correlationId = response.getResponseHeaders().getFirst(RequestCorrelation.HEADER);
        assertThat(correlationId).isNotNull();
        assertThat(UUID.fromString(correlationId).toString()).isEqualTo(correlationId);
        return correlationId;
    }

    private static final class CapturingAppender extends AppenderBase<ILoggingEvent> {

        private final List<ILoggingEvent> events = new CopyOnWriteArrayList<>();

        @Override
        protected void append(ILoggingEvent event) {
            // Snapshots the MDC while still on the request thread.
            event.prepareForDeferredProcessing();
            events.add(event);
        }
    }
}
