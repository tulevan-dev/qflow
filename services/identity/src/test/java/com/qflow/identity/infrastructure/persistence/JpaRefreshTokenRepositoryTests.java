package com.qflow.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.qflow.identity.domain.Email;
import com.qflow.identity.domain.RefreshToken;
import com.qflow.identity.domain.RefreshTokenRepository;
import com.qflow.identity.domain.User;
import com.qflow.identity.domain.UserRepository;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@DataJpaTest(showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Testcontainers
@Import({JpaRefreshTokenRepository.class, JpaUserRepository.class})
class JpaRefreshTokenRepositoryTests {

    private static final Instant NOW = Instant.parse("2026-12-04T08:00:00.123456Z");

    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

    @Autowired private RefreshTokenRepository repository;
    @Autowired private UserRepository users;
    @Autowired private EntityManager entityManager;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void addPersistsHashFamilyAndExpiries() {
        User user =
                User.register(UUID.randomUUID(), Email.of("member@example.com"), "test-hash", NOW);
        users.add(user);
        RefreshToken token = newToken(user.getId());

        repository.add(token);
        entityManager.flush();
        entityManager.clear();

        RefreshToken stored =
                jdbc.queryForObject(
                        """
                        SELECT id, user_id, token_hash, family_id, created_at, expires_at, family_expires_at,
                               revoked_at, replaced_by, user_agent, ip
                        FROM refresh_tokens
                        WHERE id = ?
                        """,
                        (rs, row) -> {
                            assertThat(rs.getObject("revoked_at")).isNull();
                            assertThat(rs.getObject("replaced_by")).isNull();
                            assertThat(rs.getObject("user_agent")).isNull();
                            assertThat(rs.getObject("ip")).isNull();
                            return new RefreshToken(
                                    rs.getObject("id", UUID.class),
                                    rs.getObject("user_id", UUID.class),
                                    rs.getString("token_hash"),
                                    rs.getObject("family_id", UUID.class),
                                    rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                                    rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                                    rs.getObject("family_expires_at", OffsetDateTime.class)
                                            .toInstant(),
                                    null,
                                    null);
                        },
                        token.id());
        assertThat(stored).isEqualTo(token);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void addRequiresAnExistingTransaction() {
        RefreshToken token = newToken(UUID.randomUUID());
        assertThatThrownBy(() -> repository.add(token))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private static RefreshToken newToken(UUID userId) {
        return RefreshToken.startFamily(
                userId, "a".repeat(64), NOW, Duration.ofDays(7), Duration.ofDays(30));
    }
}
