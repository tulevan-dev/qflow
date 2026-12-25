package com.qflow.identity.domain.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.qflow.identity.domain.exception.OrganizerRoleChangeException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class UserTest {

    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-12-02T12:30:00Z"), ZoneOffset.UTC);
    private static final Duration LOCK = Duration.ofMinutes(15);

    @Test
    void registersActiveAttendeeWithImmutableRolesAndHiddenHashInToString() {
        Instant now = FIXED_CLOCK.instant();
        UUID id = UUID.randomUUID();
        Email email = Email.of("Attendee@Example.com");
        String hash = "$2a$12$examplehashvalue";

        User user = User.register(id, email, hash, now);

        assertThat(user.getId()).isEqualTo(id);
        assertThat(user.getEmail()).isEqualTo(Email.of("attendee@example.com"));
        assertThat(user.getPasswordHash()).isEqualTo(hash);
        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(user.getRoles()).containsExactly(Role.ATTENDEE);
        assertThat(user.getFailedLoginCount()).isZero();
        assertThat(user.getLockedUntil()).isNull();
        assertThat(user.getCreatedAt()).isEqualTo(now);
        assertThat(user.getUpdatedAt()).isEqualTo(now);
        assertThat(user.getDeletedAt()).isNull();
        assertThat(user.toString()).doesNotContain(email.value(), hash);
        assertThatThrownBy(() -> user.getRoles().add(Role.ADMIN))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void temporaryLockExpiresAtExactLockedUntilTimestamp() {
        Instant now = FIXED_CLOCK.instant();
        Instant lockedUntil = now.plus(Duration.ofMinutes(15));
        User user =
                new User(
                        UUID.randomUUID(),
                        Email.of("user@example.com"),
                        "$2a$12$hash",
                        UserStatus.ACTIVE,
                        Set.of(Role.ATTENDEE),
                        5,
                        lockedUntil,
                        now,
                        now,
                        null);

        assertThat(user.isTemporarilyLocked(lockedUntil.minusNanos(1))).isTrue();
        assertThat(user.canAuthenticate(lockedUntil.minusNanos(1))).isFalse();

        assertThat(user.isTemporarilyLocked(lockedUntil)).isFalse();
        assertThat(user.canAuthenticate(lockedUntil)).isTrue();
    }

    @Test
    void locksAfterFifthConsecutiveFailure() {
        Instant now = FIXED_CLOCK.instant();
        User fourth = user(UserStatus.ACTIVE, 3, null).recordFailedLogin(5, LOCK, now);
        assertThat(fourth.getFailedLoginCount()).isEqualTo(4);
        assertThat(fourth.getLockedUntil()).isNull();

        User fifth = fourth.recordFailedLogin(5, LOCK, now);
        assertThat(fifth.getFailedLoginCount()).isEqualTo(5);
        assertThat(fifth.getLockedUntil()).isEqualTo(now.plus(LOCK));
        assertThat(fifth.getUpdatedAt()).isEqualTo(now);
    }

    @Test
    void failureDuringLockDoesNotExtendIt() {
        Instant now = FIXED_CLOCK.instant();
        User locked = user(UserStatus.ACTIVE, 5, now.plusSeconds(1));
        assertThat(locked.recordFailedLogin(5, LOCK, now)).isSameAs(locked);
    }

    @Test
    void firstFailureAtLockExpiryRestartsCounter() {
        Instant now = FIXED_CLOCK.instant();
        User retried = user(UserStatus.ACTIVE, 5, now).recordFailedLogin(5, LOCK, now);
        assertThat(retried.getFailedLoginCount()).isEqualTo(1);
        assertThat(retried.getLockedUntil()).isNull();
    }

    @Test
    void singleAttemptPolicyLocksAgainAfterExpiry() {
        Instant now = FIXED_CLOCK.instant();
        assertThat(user(UserStatus.ACTIVE, 1, now).recordFailedLogin(1, LOCK, now).getLockedUntil())
                .isEqualTo(now.plus(LOCK));
    }

    @ParameterizedTest
    @EnumSource(
            value = UserStatus.class,
            names = {"LOCKED", "DELETED"})
    void unavailableAccountDoesNotCountFailures(UserStatus status) {
        User unavailable = user(status, 2, null);
        assertThat(unavailable.recordFailedLogin(5, LOCK, FIXED_CLOCK.instant()))
                .isSameAs(unavailable);
    }

    @Test
    void successClearsCounterAndExpiredLock() {
        Instant now = FIXED_CLOCK.instant();
        User cleared = user(UserStatus.ACTIVE, 5, now).recordSuccessfulLogin(now);
        assertThat(cleared.getFailedLoginCount()).isZero();
        assertThat(cleared.getLockedUntil()).isNull();
        assertThat(cleared.getUpdatedAt()).isEqualTo(now);

        User clean = user(UserStatus.ACTIVE, 0, null);
        assertThat(clean.recordSuccessfulLogin(now)).isSameAs(clean);
    }

    @Test
    void temporarilyLockedUserIsStillActive() {
        Instant now = FIXED_CLOCK.instant();
        assertThat(user(UserStatus.ACTIVE, 5, now.plusSeconds(60)).isActive()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(
            value = UserStatus.class,
            names = {"LOCKED", "DELETED"})
    void lockedAndDeletedUsersAreNotActive(UserStatus status) {
        assertThat(user(status, 0, null).isActive()).isFalse();
    }

    @Test
    void changeRolesReplacesRolesAndUpdatesTimestamp() {
        Instant now = FIXED_CLOCK.instant();
        Instant lockedUntil = now.plusSeconds(300);
        User original = user(UserStatus.ACTIVE, 4, lockedUntil);

        User updated = original.changeRoles(Set.of(Role.ATTENDEE, Role.MODERATOR), now);

        assertThat(updated.getRoles()).containsExactlyInAnyOrder(Role.ATTENDEE, Role.MODERATOR);
        assertThat(updated.getUpdatedAt()).isEqualTo(now);
        assertThat(updated.getId()).isEqualTo(original.getId());
        assertThat(updated.getEmail()).isEqualTo(original.getEmail());
        assertThat(updated.getPasswordHash()).isEqualTo(original.getPasswordHash());
        assertThat(updated.getStatus()).isEqualTo(original.getStatus());
        assertThat(updated.getFailedLoginCount()).isEqualTo(4);
        assertThat(updated.getLockedUntil()).isEqualTo(lockedUntil);
        assertThat(updated.getCreatedAt()).isEqualTo(original.getCreatedAt());
        assertThat(updated.getDeletedAt()).isEqualTo(original.getDeletedAt());
    }

    @ParameterizedTest
    @MethodSource("invalidOrganizerChanges")
    void changeRolesRejectsAddingOrRemovingOrganizer(Set<Role> currentRoles, Set<Role> newRoles) {
        User original = userWithRoles(UserStatus.ACTIVE, currentRoles);

        assertThatThrownBy(() -> original.changeRoles(newRoles, FIXED_CLOCK.instant()))
                .isInstanceOf(OrganizerRoleChangeException.class);
    }

    private static Stream<Arguments> invalidOrganizerChanges() {
        return Stream.of(
                Arguments.of(Set.of(Role.ATTENDEE), Set.of(Role.ATTENDEE, Role.ORGANIZER)),
                Arguments.of(Set.of(Role.ATTENDEE, Role.ORGANIZER), Set.of(Role.ATTENDEE)));
    }

    @Test
    void changeRolesKeepsExistingOrganizer() {
        Instant now = FIXED_CLOCK.instant();
        User original = userWithRoles(UserStatus.ACTIVE, Set.of(Role.ORGANIZER, Role.ATTENDEE));

        User updated = original.changeRoles(Set.of(Role.ORGANIZER, Role.MODERATOR), now);

        assertThat(updated.getRoles()).containsExactlyInAnyOrder(Role.ORGANIZER, Role.MODERATOR);
        assertThat(updated.getUpdatedAt()).isEqualTo(now);
    }

    @Test
    void changeStatusLocksAndActivates() {
        Instant now = FIXED_CLOCK.instant();
        Instant lockedUntil = now.plusSeconds(300);
        User active = user(UserStatus.ACTIVE, 3, lockedUntil);

        User locked = active.changeStatus(UserStatus.LOCKED, now);
        assertThat(locked.getStatus()).isEqualTo(UserStatus.LOCKED);
        assertThat(locked.getUpdatedAt()).isEqualTo(now);
        assertThat(locked.getFailedLoginCount()).isEqualTo(3);
        assertThat(locked.getLockedUntil()).isEqualTo(lockedUntil);

        Instant reactivatedAt = now.plusSeconds(60);
        User reactivated = locked.changeStatus(UserStatus.ACTIVE, reactivatedAt);
        assertThat(reactivated.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(reactivated.getUpdatedAt()).isEqualTo(reactivatedAt);
        assertThat(reactivated.getFailedLoginCount()).isEqualTo(3);
        assertThat(reactivated.getLockedUntil()).isEqualTo(lockedUntil);
    }

    @Test
    void changeStatusRejectsDeleted() {
        User active = user(UserStatus.ACTIVE, 0, null);

        assertThatThrownBy(() -> active.changeStatus(UserStatus.DELETED, FIXED_CLOCK.instant()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unchangedAccessReturnsSameInstance() {
        Instant now = FIXED_CLOCK.instant();
        User active = userWithRoles(UserStatus.ACTIVE, Set.of(Role.ATTENDEE, Role.MODERATOR));

        assertThat(active.changeRoles(Set.of(Role.MODERATOR, Role.ATTENDEE), now)).isSameAs(active);
        assertThat(active.changeStatus(UserStatus.ACTIVE, now)).isSameAs(active);
    }

    @Test
    void grantOrganizerAddsRoleAndKeepsOthers() {
        Instant now = FIXED_CLOCK.instant();
        Instant previousUpdate = now.minusSeconds(60);
        Instant lockedUntil = now.plusSeconds(300);
        User original =
                new User(
                        UUID.randomUUID(),
                        Email.of("user@example.com"),
                        "$2a$12$hash",
                        UserStatus.ACTIVE,
                        Set.of(Role.ATTENDEE, Role.MODERATOR),
                        4,
                        lockedUntil,
                        previousUpdate,
                        previousUpdate,
                        null);

        User granted = original.grantOrganizer(now);

        assertThat(granted.getRoles())
                .containsExactlyInAnyOrder(Role.ATTENDEE, Role.MODERATOR, Role.ORGANIZER);
        assertThat(granted.getUpdatedAt()).isEqualTo(now);
        assertThat(granted.getId()).isEqualTo(original.getId());
        assertThat(granted.getEmail()).isEqualTo(original.getEmail());
        assertThat(granted.getPasswordHash()).isEqualTo(original.getPasswordHash());
        assertThat(granted.getStatus()).isEqualTo(original.getStatus());
        assertThat(granted.getFailedLoginCount()).isEqualTo(4);
        assertThat(granted.getLockedUntil()).isEqualTo(lockedUntil);
        assertThat(granted.getCreatedAt()).isEqualTo(original.getCreatedAt());
        assertThat(granted.getDeletedAt()).isEqualTo(original.getDeletedAt());
    }

    @Test
    void grantOrganizerIsNoOpWhenPresent() {
        Instant now = FIXED_CLOCK.instant();
        User organizer = userWithRoles(UserStatus.ACTIVE, Set.of(Role.ATTENDEE, Role.ORGANIZER));

        assertThat(organizer.grantOrganizer(now)).isSameAs(organizer);
    }

    @Test
    void isActiveAdminRequiresBothRoleAndStatus() {
        assertThat(userWithRoles(UserStatus.ACTIVE, Set.of(Role.ADMIN)).isActiveAdmin()).isTrue();
        assertThat(userWithRoles(UserStatus.LOCKED, Set.of(Role.ADMIN)).isActiveAdmin()).isFalse();
        assertThat(userWithRoles(UserStatus.DELETED, Set.of(Role.ADMIN)).isActiveAdmin()).isFalse();
        assertThat(userWithRoles(UserStatus.ACTIVE, Set.of(Role.ATTENDEE)).isActiveAdmin())
                .isFalse();
    }

    private static User userWithRoles(UserStatus status, Set<Role> roles) {
        Instant previousUpdate = FIXED_CLOCK.instant().minusSeconds(60);
        return new User(
                UUID.randomUUID(),
                Email.of("user@example.com"),
                "$2a$12$hash",
                status,
                roles,
                0,
                null,
                previousUpdate,
                previousUpdate,
                status == UserStatus.DELETED ? previousUpdate : null);
    }

    private static User user(UserStatus status, int failures, Instant lockedUntil) {
        Instant previousUpdate = FIXED_CLOCK.instant().minusSeconds(60);
        return new User(
                UUID.randomUUID(),
                Email.of("user@example.com"),
                "$2a$12$hash",
                status,
                Set.of(Role.ATTENDEE),
                failures,
                lockedUntil,
                previousUpdate,
                previousUpdate,
                status == UserStatus.DELETED ? previousUpdate : null);
    }
}
