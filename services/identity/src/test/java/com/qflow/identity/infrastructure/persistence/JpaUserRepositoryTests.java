package com.qflow.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.qflow.identity.domain.Email;
import com.qflow.identity.domain.EmailAlreadyRegisteredException;
import com.qflow.identity.domain.User;
import com.qflow.identity.domain.UserRepository;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@DataJpaTest(showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Testcontainers
@Import(JpaUserRepository.class)
class JpaUserRepositoryTests {

    private static final Instant NOW = Instant.parse("2026-12-04T08:00:00.123456Z");
    private static final String EMAIL = "member@example.com";

    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

    @Autowired private UserRepository repository;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void addPersistsUserAndAttendeeRole() {
        User user = newUser();
        repository.add(user);

        assertThat(
                        jdbc.queryForObject(
                                "SELECT email FROM users WHERE id = ?", String.class, user.getId()))
                .isEqualTo(EMAIL);
        assertThat(
                        jdbc.queryForList(
                                "SELECT role FROM user_roles WHERE user_id = ?",
                                String.class,
                                user.getId()))
                .containsExactly("ATTENDEE");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM users WHERE id = ?",
                                String.class,
                                user.getId()))
                .isEqualTo("ACTIVE");
    }

    @Test
    void addRejectsEmailDifferingOnlyInCase() {
        User user = newUser();
        repository.add(user);
        jdbc.update("UPDATE users SET email = ? WHERE id = ?", "MEMBER@example.com", user.getId());

        assertThatThrownBy(() -> repository.add(newUser()))
                .isInstanceOf(EmailAlreadyRegisteredException.class);
    }

    @Test
    void addPersistsCreatedAtFromDomain() {
        User user = newUser();
        repository.add(user);

        assertThat(
                        jdbc.queryForObject(
                                        "SELECT created_at FROM users WHERE id = ?",
                                        OffsetDateTime.class,
                                        user.getId())
                                .toInstant())
                .isEqualTo(NOW);
    }

    private User newUser() {
        return User.register(UUID.randomUUID(), Email.of(EMAIL), "test-hash", NOW);
    }
}
