package com.qflow.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.qflow.identity.domain.exception.EmailAlreadyRegisteredException;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import com.qflow.identity.domain.user.UserStatus;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Set;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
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
    @Autowired private EntityManager entityManager;
    @Autowired private PlatformTransactionManager transactionManager;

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

    @Test
    void findByEmailReturnsUserWithRolesRegardlessOfStoredCase() {
        User user = newUser();
        repository.add(user);
        jdbc.update("UPDATE users SET email = ? WHERE id = ?", "MEMBER@example.com", user.getId());
        jdbc.update("INSERT INTO user_roles (user_id, role) VALUES (?, 'ORGANIZER')", user.getId());
        entityManager.clear();

        assertThat(repository.findByEmail(Email.of(EMAIL)))
                .hasValueSatisfying(found -> {
                    assertThat(found.getId()).isEqualTo(user.getId());
                    assertThat(found.getEmail()).isEqualTo(Email.of(EMAIL));
                    assertThat(found.getRoles())
                            .containsExactlyInAnyOrder(Role.ATTENDEE, Role.ORGANIZER);
                });
    }

    @Test
    void findByEmailReturnsEmptyForUnknownEmail() {
        assertThat(repository.findByEmail(Email.of("unknown@example.com"))).isEmpty();
    }

    @Test
    void findByIdReturnsUserWithRoles() {
        User user = newUser();
        repository.add(user);
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", user.getId());
        jdbc.update("INSERT INTO user_roles (user_id, role) VALUES (?, 'MODERATOR')", user.getId());
        entityManager.clear();

        assertThat(repository.findById(user.getId()))
                .hasValueSatisfying(found -> {
                    assertThat(found.getId()).isEqualTo(user.getId());
                    assertThat(found.getEmail()).isEqualTo(Email.of(EMAIL));
                    assertThat(found.getStatus()).isEqualTo(UserStatus.LOCKED);
                    assertThat(found.getRoles())
                            .containsExactlyInAnyOrder(Role.ATTENDEE, Role.MODERATOR);
                });
    }

    @Test
    void findByIdReturnsEmptyForUnknownId() {
        assertThat(repository.findById(UUID.randomUUID())).isEmpty();
    }

    @Test
    void findByIdForUpdateReturnsCurrentUser() {
        User user = newUser();
        repository.add(user);
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", user.getId());
        jdbc.update("INSERT INTO user_roles (user_id, role) VALUES (?, 'ADMIN')", user.getId());
        entityManager.clear();

        assertThat(repository.findByIdForUpdate(user.getId()))
                .hasValueSatisfying(found -> {
                    assertThat(found.getStatus()).isEqualTo(UserStatus.LOCKED);
                    assertThat(found.getRoles())
                            .containsExactlyInAnyOrder(Role.ATTENDEE, Role.ADMIN);
                });
        assertThat(repository.findByIdForUpdate(UUID.randomUUID())).isEmpty();
    }

    @Test
    void updateLoginStatePersistsOnlyLoginFields() {
        User user = newUser();
        repository.add(user);
        entityManager.clear();
        assertThat(repository.findByIdForUpdate(user.getId())).isPresent();
        Instant updatedAt = NOW.plusSeconds(60);
        Instant lockedUntil = updatedAt.plusSeconds(900);
        User loginState =
                new User(
                        user.getId(),
                        Email.of("different@example.com"),
                        "different-hash",
                        UserStatus.LOCKED,
                        Set.of(Role.ADMIN),
                        5,
                        lockedUntil,
                        updatedAt,
                        updatedAt,
                        null);

        repository.updateLoginState(loginState);
        entityManager.flush();
        entityManager.clear();

        assertThat(repository.findByEmail(user.getEmail()))
                .hasValueSatisfying(found -> {
                    assertThat(found.getFailedLoginCount()).isEqualTo(5);
                    assertThat(found.getLockedUntil()).isEqualTo(lockedUntil);
                    assertThat(found.getUpdatedAt()).isEqualTo(updatedAt);
                    assertThat(found.getCreatedAt()).isEqualTo(user.getCreatedAt());
                    assertThat(found.getPasswordHash()).isEqualTo(user.getPasswordHash());
                    assertThat(found.getStatus()).isEqualTo(user.getStatus());
                    assertThat(found.getRoles()).isEqualTo(user.getRoles());
                });
    }

    @Test
    void updateAccessPersistsRolesAndStatusOnly() {
        User user = newUser();
        repository.add(user);
        Instant lockedUntil = NOW.plusSeconds(900);
        jdbc.update(
                "UPDATE users SET failed_login_count = 4, locked_until = ? WHERE id = ?",
                OffsetDateTime.ofInstant(lockedUntil, java.time.ZoneOffset.UTC),
                user.getId());
        entityManager.clear();

        assertThat(repository.findByIdForUpdate(user.getId())).isPresent();
        Instant updatedAt = NOW.plusSeconds(120);
        User updated =
                new User(
                        user.getId(),
                        Email.of("different@example.com"),
                        "different-hash",
                        UserStatus.LOCKED,
                        Set.of(Role.MODERATOR, Role.ADMIN),
                        0,
                        null,
                        updatedAt,
                        updatedAt,
                        null);

        repository.updateAccess(updated);
        entityManager.flush();
        entityManager.clear();

        assertThat(repository.findById(user.getId()))
                .hasValueSatisfying(found -> {
                    assertThat(found.getStatus()).isEqualTo(UserStatus.LOCKED);
                    assertThat(found.getRoles())
                            .containsExactlyInAnyOrder(Role.MODERATOR, Role.ADMIN);
                    assertThat(found.getUpdatedAt()).isEqualTo(updatedAt);
                    assertThat(found.getEmail()).isEqualTo(user.getEmail());
                    assertThat(found.getPasswordHash()).isEqualTo(user.getPasswordHash());
                    assertThat(found.getFailedLoginCount()).isEqualTo(4);
                    assertThat(found.getLockedUntil()).isEqualTo(lockedUntil);
                    assertThat(found.getCreatedAt()).isEqualTo(user.getCreatedAt());
                });
    }

    @Test
    void existsOtherActiveAdminIgnoresSelfLockedDeletedAndNonAdmins() {
        User targetAdmin =
                persistUserWith("target-admin@example.com", UserStatus.ACTIVE, Set.of(Role.ADMIN));
        persistUserWith("locked-admin@example.com", UserStatus.LOCKED, Set.of(Role.ADMIN));
        persistUserWith("deleted-admin@example.com", UserStatus.DELETED, Set.of(Role.ADMIN));
        persistUserWith("active-attendee@example.com", UserStatus.ACTIVE, Set.of(Role.ATTENDEE));
        entityManager.flush();
        entityManager.clear();

        assertThat(repository.existsOtherActiveAdmin(targetAdmin.getId())).isFalse();

        persistUserWith("other-admin@example.com", UserStatus.ACTIVE, Set.of(Role.ADMIN));
        entityManager.flush();
        entityManager.clear();

        assertThat(repository.existsOtherActiveAdmin(targetAdmin.getId())).isTrue();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void adminInvariantLockIsHeldUntilTransactionEnds() {
        TransactionTemplate outerTx = new TransactionTemplate(transactionManager);
        TransactionTemplate probeTx = new TransactionTemplate(transactionManager);
        probeTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        outerTx.executeWithoutResult(status -> {
            repository.lockAdminInvariant();
            Boolean acquiredWhileHeld =
                    probeTx.execute(probeStatus ->
                            jdbc.queryForObject(
                                    "SELECT pg_try_advisory_xact_lock(1009001)", Boolean.class));
            assertThat(acquiredWhileHeld).isFalse();
        });

        Boolean acquiredAfterCommit =
                probeTx.execute(probeStatus ->
                        jdbc.queryForObject(
                                "SELECT pg_try_advisory_xact_lock(1009001)", Boolean.class));
        assertThat(acquiredAfterCommit).isTrue();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void loginLockAndUpdateRequireAnExistingTransaction() {
        User user = newUser();
        assertThatThrownBy(() -> repository.findByIdForUpdate(user.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> repository.updateLoginState(user))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> repository.lockAdminInvariant())
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> repository.existsOtherActiveAdmin(user.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> repository.updateAccess(user))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private User persistUserWith(String email, UserStatus status, Set<Role> roles) {
        User user =
                new User(
                        UUID.randomUUID(),
                        Email.of(email),
                        "test-hash",
                        status,
                        roles,
                        0,
                        null,
                        NOW,
                        NOW,
                        status == UserStatus.DELETED ? NOW : null);
        repository.add(user);
        return user;
    }

    private User newUser() {
        return User.register(UUID.randomUUID(), Email.of(EMAIL), "test-hash", NOW);
    }
}
