package com.qflow.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.qflow.identity.support.TestJwtProperties;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
@Transactional
class IdentityApplicationTests {

    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16")
                    .withDatabaseName("identity_db")
                    .withUsername("identity_app");

    @LocalServerPort private int port;

    @Autowired private JdbcTemplate jdbc;

    @Autowired private EntityManager entityManager;

    @DynamicPropertySource
    static void jwtProperties(DynamicPropertyRegistry registry) {
        TestJwtProperties.register(registry);
    }

    @Test
    void appliesIdentityBaseline() {
        assertThat(
                        jdbc.queryForList(
                                """
                                SELECT table_name
                                FROM information_schema.tables
                                WHERE table_schema = 'public'
                                  AND table_name IN (
                                      'users', 'user_roles', 'organizer_profiles', 'refresh_tokens'
                                  )
                                """,
                                String.class))
                .containsExactlyInAnyOrder(
                        "users", "user_roles", "organizer_profiles", "refresh_tokens");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT success FROM flyway_schema_history WHERE version = '1'",
                                Boolean.class))
                .isTrue();
    }

    @Test
    void rejectsEmailThatDiffersOnlyInCase() {
        insertUser(UUID.randomUUID(), "member@example.test");

        assertThatThrownBy(() -> insertUser(UUID.randomUUID(), "MEMBER@example.test"))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("ux_users_email_lower");
    }

    @Test
    void rejectsDuplicateRefreshTokenHash() {
        UUID userId = UUID.randomUUID();
        insertUser(userId, "member@example.test");
        UUID familyId = UUID.randomUUID();
        String hash = "a".repeat(64);
        insertRefreshToken(userId, familyId, hash);

        assertThatThrownBy(() -> insertRefreshToken(userId, familyId, hash))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("uq_refresh_tokens_token_hash");
    }

    @Test
    void usesUtcForPostgresSessionAndJpa() {
        assertThat(jdbc.queryForObject("SHOW TimeZone", String.class)).isEqualTo("UTC");
        assertThat(
                        entityManager
                                .createNativeQuery("SELECT current_setting('TIMEZONE')")
                                .getSingleResult())
                .isEqualTo("UTC");
    }

    @Test
    void actuatorHealthIsUp() {
        RestTestClient.bindToServer()
                .baseUrl("http://localhost:" + port)
                .build()
                .get()
                .uri("/actuator/health")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("UP");
    }

    private void insertUser(UUID id, String email) {
        jdbc.update(
                "INSERT INTO users (id, email, password_hash) VALUES (?, ?, ?)",
                id,
                email,
                "test-hash");
    }

    private void insertRefreshToken(UUID userId, UUID familyId, String hash) {
        jdbc.update(
                """
                INSERT INTO refresh_tokens (
                    id, user_id, token_hash, family_id, expires_at, family_expires_at
                ) VALUES (
                    ?, ?, ?, ?, CURRENT_TIMESTAMP + INTERVAL '7 days',
                    CURRENT_TIMESTAMP + INTERVAL '30 days'
                )
                """,
                UUID.randomUUID(),
                userId,
                hash,
                familyId);
    }
}
