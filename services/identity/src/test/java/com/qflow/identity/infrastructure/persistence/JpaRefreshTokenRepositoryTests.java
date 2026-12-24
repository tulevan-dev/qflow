package com.qflow.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.qflow.identity.domain.token.RefreshToken;
import com.qflow.identity.domain.token.RefreshTokenRepository;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
    void findOwnerByHashReturnsUserIdOnlyForKnownHash() {
        User user = persistUser("owner@example.com");
        RefreshToken token = newToken(user.getId());
        repository.add(token);
        entityManager.flush();
        entityManager.clear();

        assertThat(repository.findOwnerByHash(token.tokenHash())).contains(user.getId());
        assertThat(repository.findOwnerByHash("b".repeat(64))).isEmpty();
    }

    @Test
    void findByHashSeesChangesMadeAfterOwnerLookup() {
        User user = persistUser("after-lookup@example.com");
        RefreshToken token = newToken(user.getId());
        repository.add(token);
        entityManager.flush();
        entityManager.clear();

        assertThat(repository.findOwnerByHash(token.tokenHash())).contains(user.getId());

        Instant revokedAt = NOW.plusSeconds(30);
        jdbc.update(
                "UPDATE refresh_tokens SET revoked_at = ? WHERE token_hash = ?",
                OffsetDateTime.ofInstant(revokedAt, ZoneOffset.UTC),
                token.tokenHash());

        assertThat(repository.findByHash(token.tokenHash()))
                .isPresent()
                .get()
                .satisfies(found -> assertThat(found.revokedAt()).isEqualTo(revokedAt));
    }

    @Test
    void findByHashReturnsEmptyForUnknownHash() {
        assertThat(repository.findByHash("b".repeat(64))).isEmpty();
    }

    @Test
    void findByHashSeesUpdatesMadeInSameTransaction() {
        User user = persistUser("same-tx-read@example.com");
        RefreshToken first = newToken(user.getId());
        repository.add(first);
        entityManager.flush();
        entityManager.clear();

        assertThat(repository.findByHash(first.tokenHash())).contains(first);

        Instant rotationTime = NOW.plusSeconds(25);
        RefreshToken second = first.next("b".repeat(64), rotationTime, Duration.ofDays(7));
        assertThat(repository.revokeIfActive(first.id(), rotationTime)).isTrue();
        repository.add(second);
        repository.linkReplacement(first.id(), second.id());

        assertThat(repository.findByHash(first.tokenHash()))
                .isPresent()
                .get()
                .satisfies(found -> {
                    assertThat(found.revokedAt()).isEqualTo(rotationTime);
                    assertThat(found.replacedBy()).isEqualTo(second.id());
                });
    }

    @Test
    void revokeIfActiveRevokesOnce() {
        User user = persistUser("revoke-once@example.com");
        RefreshToken token = newToken(user.getId());
        repository.add(token);
        entityManager.flush();
        entityManager.clear();

        Instant revokedAt = NOW.plusSeconds(10);
        assertThat(repository.revokeIfActive(token.id(), revokedAt)).isTrue();
        assertThat(repository.revokeIfActive(token.id(), revokedAt.plusSeconds(5))).isFalse();
        assertThat(repository.revokeIfActive(UUID.randomUUID(), revokedAt)).isFalse();

        Instant storedRevokedAt =
                jdbc.queryForObject(
                                "SELECT revoked_at FROM refresh_tokens WHERE id = ?",
                                OffsetDateTime.class,
                                token.id())
                        .toInstant();
        assertThat(storedRevokedAt).isEqualTo(revokedAt);
    }

    @Test
    void linkReplacementPointsToNewRow() {
        User user = persistUser("link-replacement@example.com");
        RefreshToken first = newToken(user.getId());
        repository.add(first);
        entityManager.flush();
        entityManager.clear();

        Instant rotationTime = NOW.plusSeconds(20);
        assertThat(repository.revokeIfActive(first.id(), rotationTime)).isTrue();
        RefreshToken second = first.next("b".repeat(64), rotationTime, Duration.ofDays(7));
        repository.add(second);

        repository.linkReplacement(first.id(), second.id());
        entityManager.flush();
        entityManager.clear();

        UUID replacedBy =
                jdbc.queryForObject(
                        "SELECT replaced_by FROM refresh_tokens WHERE id = ?",
                        UUID.class,
                        first.id());
        assertThat(replacedBy).isEqualTo(second.id());
    }

    @Test
    void linkReplacementFailsWhenRotatedTokenDoesNotExist() {
        User user = persistUser("link-missing@example.com");
        RefreshToken replacement = newToken(user.getId());
        repository.add(replacement);
        UUID missingId = UUID.randomUUID();

        assertThatThrownBy(() -> repository.linkReplacement(missingId, replacement.id()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Refresh token cannot be linked id=" + missingId);
    }

    @Test
    void linkReplacementFailsWhenTokenIsNotRevoked() {
        User user = persistUser("link-unrevoked@example.com");
        RefreshToken first = newToken(user.getId());
        RefreshToken second = first.next("b".repeat(64), NOW.plusSeconds(20), Duration.ofDays(7));
        repository.add(first);
        repository.add(second);

        assertThatThrownBy(() -> repository.linkReplacement(first.id(), second.id()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Refresh token cannot be linked id=" + first.id());
        assertThat(storedReplacedBy(first.id())).isNull();
    }

    @Test
    void linkReplacementFailsWhenTokenAlreadyLinked() {
        User user = persistUser("link-twice@example.com");
        RefreshToken first = newToken(user.getId());
        Instant rotationTime = NOW.plusSeconds(20);
        RefreshToken second = first.next("b".repeat(64), rotationTime, Duration.ofDays(7));
        RefreshToken third =
                first.next("c".repeat(64), rotationTime.plusSeconds(5), Duration.ofDays(7));
        repository.add(first);
        repository.revokeIfActive(first.id(), rotationTime);
        repository.add(second);
        repository.linkReplacement(first.id(), second.id());
        repository.add(third);

        assertThatThrownBy(() -> repository.linkReplacement(first.id(), third.id()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Refresh token cannot be linked id=" + first.id());
        assertThat(storedReplacedBy(first.id())).isEqualTo(second.id());
    }

    @Test
    void rejectsNullMutationArgumentsWithoutModifyingRows() {
        User user = persistUser("null-args@example.com");
        RefreshToken token = newToken(user.getId());
        repository.add(token);
        entityManager.flush();
        entityManager.clear();

        assertThatThrownBy(() -> repository.revokeIfActive(token.id(), null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> repository.revokeActiveInFamily(token.familyId(), null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> repository.linkReplacement(token.id(), null))
                .isInstanceOf(NullPointerException.class);

        assertThat(storedRevokedAt(token.id())).isNull();
        assertThat(storedReplacedBy(token.id())).isNull();
    }

    @Test
    void revokeActiveInFamilyLeavesOtherRowsUntouched() {
        User user = persistUser("revoke-family@example.com");
        Instant previousRevoke = NOW.minusSeconds(3600);
        RefreshToken alreadyRevoked =
                new RefreshToken(
                        UUID.randomUUID(),
                        user.getId(),
                        "1".repeat(64),
                        UUID.randomUUID(),
                        NOW.minusSeconds(7200),
                        NOW.plus(Duration.ofDays(7)),
                        NOW.plus(Duration.ofDays(30)),
                        previousRevoke,
                        null);
        RefreshToken activeInSameFamily =
                alreadyRevoked.next("2".repeat(64), NOW.minusSeconds(1800), Duration.ofDays(7));
        RefreshToken otherFamily =
                RefreshToken.startFamily(
                        user.getId(), "3".repeat(64), NOW, Duration.ofDays(7), Duration.ofDays(30));
        repository.add(alreadyRevoked);
        repository.add(activeInSameFamily);
        repository.add(otherFamily);
        entityManager.flush();
        entityManager.clear();

        int revokedCount = repository.revokeActiveInFamily(alreadyRevoked.familyId(), NOW);

        assertThat(revokedCount).isEqualTo(1);
        assertThat(storedRevokedAt(activeInSameFamily.id())).isEqualTo(NOW);
        assertThat(storedRevokedAt(alreadyRevoked.id())).isEqualTo(previousRevoke);
        assertThat(storedRevokedAt(otherFamily.id())).isNull();
    }

    @Test
    void findByHashMapsAllColumns() {
        User user = persistUser("map-columns@example.com");
        RefreshToken first = newToken(user.getId());
        Instant rotationTime = NOW.plusSeconds(45);
        RefreshToken second = first.next("b".repeat(64), rotationTime, Duration.ofDays(7));
        repository.add(first);
        repository.revokeIfActive(first.id(), rotationTime);
        repository.add(second);
        repository.linkReplacement(first.id(), second.id());
        entityManager.flush();
        entityManager.clear();

        RefreshToken expected =
                new RefreshToken(
                        first.id(),
                        first.userId(),
                        first.tokenHash(),
                        first.familyId(),
                        first.createdAt(),
                        first.expiresAt(),
                        first.familyExpiresAt(),
                        rotationTime,
                        second.id());
        assertThat(repository.findByHash(first.tokenHash())).contains(expected);
    }

    @Test
    void revokeActiveByUserKeepsOtherUsersAndEarlierRevocations() {
        User target = persistUser("revoke-target@example.com");
        User other = persistUser("revoke-other@example.com");
        Instant previousRevoke = NOW.minusSeconds(3600);
        RefreshToken alreadyRevoked =
                new RefreshToken(
                        UUID.randomUUID(),
                        target.getId(),
                        "1".repeat(64),
                        UUID.randomUUID(),
                        NOW.minusSeconds(7200),
                        NOW.plus(Duration.ofDays(7)),
                        NOW.plus(Duration.ofDays(30)),
                        previousRevoke,
                        null);
        RefreshToken activeFamilyOne =
                RefreshToken.startFamily(
                        target.getId(),
                        "2".repeat(64),
                        NOW.minusSeconds(1800),
                        Duration.ofDays(7),
                        Duration.ofDays(30));
        RefreshToken activeFamilyTwo =
                RefreshToken.startFamily(
                        target.getId(),
                        "3".repeat(64),
                        NOW.minusSeconds(900),
                        Duration.ofDays(7),
                        Duration.ofDays(30));
        RefreshToken otherUserActive =
                RefreshToken.startFamily(
                        other.getId(),
                        "4".repeat(64),
                        NOW,
                        Duration.ofDays(7),
                        Duration.ofDays(30));
        repository.add(alreadyRevoked);
        repository.add(activeFamilyOne);
        repository.add(activeFamilyTwo);
        repository.add(otherUserActive);
        entityManager.flush();
        entityManager.clear();

        int revokedCount = repository.revokeActiveByUser(target.getId(), NOW);

        assertThat(revokedCount).isEqualTo(2);
        assertThat(storedRevokedAt(alreadyRevoked.id())).isEqualTo(previousRevoke);
        assertThat(storedRevokedAt(activeFamilyOne.id())).isEqualTo(NOW);
        assertThat(storedRevokedAt(activeFamilyTwo.id())).isEqualTo(NOW);
        assertThat(storedRevokedAt(otherUserActive.id())).isNull();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void allMethodsRequireAnExistingTransaction() {
        RefreshToken token = newToken(UUID.randomUUID());
        assertThatThrownBy(() -> repository.add(token))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> repository.findOwnerByHash(token.tokenHash()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> repository.findByHash(token.tokenHash()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> repository.revokeIfActive(token.id(), NOW))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> repository.linkReplacement(token.id(), UUID.randomUUID()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> repository.revokeActiveInFamily(token.familyId(), NOW))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> repository.revokeActiveByUser(token.userId(), NOW))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private User persistUser(String email) {
        User user = User.register(UUID.randomUUID(), Email.of(email), "test-hash", NOW);
        users.add(user);
        return user;
    }

    private Instant storedRevokedAt(UUID tokenId) {
        OffsetDateTime timestamp =
                jdbc.queryForObject(
                        "SELECT revoked_at FROM refresh_tokens WHERE id = ?",
                        OffsetDateTime.class,
                        tokenId);
        return timestamp == null ? null : timestamp.toInstant();
    }

    private UUID storedReplacedBy(UUID tokenId) {
        return jdbc.queryForObject(
                "SELECT replaced_by FROM refresh_tokens WHERE id = ?", UUID.class, tokenId);
    }

    private static RefreshToken newToken(UUID userId) {
        return RefreshToken.startFamily(
                userId, "a".repeat(64), NOW, Duration.ofDays(7), Duration.ofDays(30));
    }
}
