package com.qflow.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UserTest {

    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-12-02T12:30:00Z"), ZoneOffset.UTC);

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
        assertThat(user.toString()).doesNotContain(hash);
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
}
