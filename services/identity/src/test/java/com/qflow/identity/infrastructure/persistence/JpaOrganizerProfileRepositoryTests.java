package com.qflow.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.qflow.identity.domain.organizer.OrganizerProfile;
import com.qflow.identity.domain.organizer.OrganizerProfileRepository;
import com.qflow.identity.domain.organizer.OrganizerStatus;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import com.qflow.identity.domain.user.UserStatus;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@DataJpaTest(showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Testcontainers
@Import({JpaOrganizerProfileRepository.class, JpaUserRepository.class})
class JpaOrganizerProfileRepositoryTests {

    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00.123456Z");

    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

    @Autowired private OrganizerProfileRepository repository;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    @Test
    void savesAndReadsEveryState() {
        User admin = persistUser(UUID.randomUUID(), "admin@example.com", UserStatus.ACTIVE);
        User pendingUser = persistUser(UUID.randomUUID(), "pending@example.com", UserStatus.ACTIVE);
        User verifiedUser =
                persistUser(UUID.randomUUID(), "verified@example.com", UserStatus.ACTIVE);
        User rejectedUser =
                persistUser(UUID.randomUUID(), "rejected@example.com", UserStatus.ACTIVE);

        OrganizerProfile pending = OrganizerProfile.submit(pendingUser.getId(), "Pending Org");
        OrganizerProfile verified =
                OrganizerProfile.submit(verifiedUser.getId(), "Verified Org")
                        .approve(admin.getId(), NOW);
        OrganizerProfile rejected =
                OrganizerProfile.submit(rejectedUser.getId(), "Rejected Org")
                        .reject("Missing business license");

        repository.save(pending);
        repository.save(verified);
        repository.save(rejected);
        entityManager.flush();
        entityManager.clear();

        assertThat(repository.findByUserId(pendingUser.getId()))
                .hasValueSatisfying(found -> {
                    assertThat(found.getUserId()).isEqualTo(pendingUser.getId());
                    assertThat(found.getOrgName()).isEqualTo("Pending Org");
                    assertThat(found.getStatus()).isEqualTo(OrganizerStatus.PENDING);
                    assertThat(found.getVerifiedBy()).isNull();
                    assertThat(found.getVerifiedAt()).isNull();
                    assertThat(found.getRejectionReason()).isNull();
                });

        assertThat(repository.findByUserId(verifiedUser.getId()))
                .hasValueSatisfying(found -> {
                    assertThat(found.getUserId()).isEqualTo(verifiedUser.getId());
                    assertThat(found.getOrgName()).isEqualTo("Verified Org");
                    assertThat(found.getStatus()).isEqualTo(OrganizerStatus.VERIFIED);
                    assertThat(found.getVerifiedBy()).isEqualTo(admin.getId());
                    assertThat(found.getVerifiedAt()).isEqualTo(NOW);
                    assertThat(found.getRejectionReason()).isNull();
                });

        assertThat(repository.findByUserId(rejectedUser.getId()))
                .hasValueSatisfying(found -> {
                    assertThat(found.getUserId()).isEqualTo(rejectedUser.getId());
                    assertThat(found.getOrgName()).isEqualTo("Rejected Org");
                    assertThat(found.getStatus()).isEqualTo(OrganizerStatus.REJECTED);
                    assertThat(found.getVerifiedBy()).isNull();
                    assertThat(found.getVerifiedAt()).isNull();
                    assertThat(found.getRejectionReason()).isEqualTo("Missing business license");
                });
    }

    @Test
    void saveUpdatesExistingRow() {
        User user = persistUser(UUID.randomUUID(), "resubmit@example.com", UserStatus.ACTIVE);
        OrganizerProfile rejected =
                OrganizerProfile.submit(user.getId(), "Old Org").reject("Incomplete profile");
        repository.save(rejected);
        entityManager.flush();
        entityManager.clear();

        OrganizerProfile resubmitted = rejected.resubmit("New Org");
        repository.save(resubmitted);
        entityManager.flush();
        entityManager.clear();

        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM organizer_profiles WHERE user_id = ?",
                                Integer.class,
                                user.getId()))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT rejection_reason FROM organizer_profiles WHERE user_id = ?",
                                String.class,
                                user.getId()))
                .isNull();
        assertThat(repository.findByUserId(user.getId()))
                .hasValueSatisfying(found -> {
                    assertThat(found.getOrgName()).isEqualTo("New Org");
                    assertThat(found.getStatus()).isEqualTo(OrganizerStatus.PENDING);
                    assertThat(found.getRejectionReason()).isNull();
                });
    }

    @Test
    void findByUserIdReturnsEmptyWhenMissing() {
        assertThat(repository.findByUserId(UUID.randomUUID())).isEmpty();
    }

    @Test
    void findByStatusFiltersSortsAndPages() {
        User admin =
                persistUser(
                        UUID.fromString("99999999-9999-9999-9999-999999999999"),
                        "admin-page@example.com",
                        UserStatus.ACTIVE);
        UUID id1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID id2 = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID id3 = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID id4 = UUID.fromString("00000000-0000-0000-0000-000000000004");
        UUID id5 = UUID.fromString("00000000-0000-0000-0000-000000000005");

        // Insert in reverse UUID order to prove sorting is by user_id ascending.
        persistUser(id5, "u5@example.com", UserStatus.ACTIVE);
        persistUser(id4, "u4@example.com", UserStatus.ACTIVE);
        persistUser(id3, "u3@example.com", UserStatus.ACTIVE);
        persistUser(id2, "u2@example.com", UserStatus.ACTIVE);
        persistUser(id1, "u1@example.com", UserStatus.ACTIVE);

        repository.save(OrganizerProfile.submit(id5, "Org 5"));
        repository.save(OrganizerProfile.submit(id4, "Org 4").reject("Rejected"));
        repository.save(OrganizerProfile.submit(id3, "Org 3"));
        repository.save(OrganizerProfile.submit(id2, "Org 2").approve(admin.getId(), NOW));
        repository.save(OrganizerProfile.submit(id1, "Org 1"));
        entityManager.flush();
        entityManager.clear();

        List<OrganizerProfile> firstPage = repository.findByStatus(OrganizerStatus.PENDING, 0, 2);
        List<OrganizerProfile> secondPage = repository.findByStatus(OrganizerStatus.PENDING, 2, 2);

        assertThat(firstPage).extracting(OrganizerProfile::getUserId).containsExactly(id1, id3);
        assertThat(secondPage).extracting(OrganizerProfile::getUserId).containsExactly(id5);
    }

    @Test
    void findByStatusSkipsDeletedAccounts() {
        User deleted = persistUser(UUID.randomUUID(), "deleted@example.com", UserStatus.DELETED);
        User locked = persistUser(UUID.randomUUID(), "locked@example.com", UserStatus.LOCKED);

        repository.save(OrganizerProfile.submit(deleted.getId(), "Deleted Org"));
        repository.save(OrganizerProfile.submit(locked.getId(), "Locked Org"));
        entityManager.flush();
        entityManager.clear();

        List<OrganizerProfile> pending = repository.findByStatus(OrganizerStatus.PENDING, 0, 10);

        assertThat(pending).extracting(OrganizerProfile::getUserId).containsExactly(locked.getId());
    }

    @Test
    void findByStatusAcceptsOffsetBeyondInt() {
        User user = persistUser(UUID.randomUUID(), "offset@example.com", UserStatus.ACTIVE);
        repository.save(OrganizerProfile.submit(user.getId(), "Offset Org"));
        entityManager.flush();
        entityManager.clear();

        assertThat(repository.findByStatus(OrganizerStatus.PENDING, 214_748_364_700L, 101))
                .isEmpty();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void saveRequiresTransaction() {
        OrganizerProfile profile = OrganizerProfile.submit(UUID.randomUUID(), "QFlow Events");

        assertThatThrownBy(() -> repository.save(profile))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private User persistUser(UUID id, String email, UserStatus status) {
        User user =
                new User(
                        id,
                        Email.of(email),
                        "test-hash",
                        status,
                        Set.of(Role.ATTENDEE),
                        0,
                        null,
                        NOW,
                        NOW,
                        status == UserStatus.DELETED ? NOW : null);
        userRepository.add(user);
        return user;
    }
}
