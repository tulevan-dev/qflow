package com.qflow.identity.application.usecase.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.qflow.identity.domain.exception.LastActiveAdminException;
import com.qflow.identity.domain.exception.UserNotFoundException;
import com.qflow.identity.domain.token.RefreshTokenRepository;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import com.qflow.identity.domain.user.UserStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ManageUserTxTest {

    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");
    private static final UUID USER_ID = UUID.fromString("2b9f0b0e-2a58-4a34-9c4c-2a4a7b8e1111");

    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenRepository refreshTokens = mock(RefreshTokenRepository.class);
    private final Clock clock = mock(Clock.class);
    private final ManageUserTx tx = new ManageUserTx(users, refreshTokens, clock);

    ManageUserTxTest() {
        when(clock.instant()).thenReturn(NOW);
    }

    @Test
    void locksInvariantThenUserBeforeChecking() {
        User admin = user(UserStatus.ACTIVE, Set.of(Role.ADMIN, Role.ATTENDEE));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(admin));
        when(users.existsOtherActiveAdmin(USER_ID)).thenReturn(true);

        CommittedUserChange result = tx.replaceRoles(USER_ID, Set.of(Role.ATTENDEE));

        assertThat(result.changed()).isTrue();
        assertThat(result.before()).isSameAs(admin);
        assertThat(result.after().getRoles()).containsExactly(Role.ATTENDEE);
        assertThat(result.revokedSessions()).isZero();

        var order = inOrder(users, clock);
        order.verify(users).lockAdminInvariant();
        order.verify(users).findByIdForUpdate(USER_ID);
        order.verify(clock).instant();
        order.verify(users).existsOtherActiveAdmin(USER_ID);
        order.verify(users).updateAccess(result.after());
        verifyNoInteractions(refreshTokens);
    }

    @Test
    void missingOrDeletedUserIsNotFound() {
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> tx.replaceRoles(USER_ID, Set.of(Role.ATTENDEE)))
                .isInstanceOf(UserNotFoundException.class);
        assertThatThrownBy(() -> tx.changeStatus(USER_ID, UserStatus.LOCKED))
                .isInstanceOf(UserNotFoundException.class);

        when(users.findByIdForUpdate(USER_ID))
                .thenReturn(Optional.of(user(UserStatus.DELETED, Set.of(Role.ATTENDEE))));
        assertThatThrownBy(() -> tx.replaceRoles(USER_ID, Set.of(Role.MODERATOR)))
                .isInstanceOf(UserNotFoundException.class);
        assertThatThrownBy(() -> tx.changeStatus(USER_ID, UserStatus.ACTIVE))
                .isInstanceOf(UserNotFoundException.class);

        verify(users, never()).updateAccess(any());
        verifyNoInteractions(refreshTokens);
    }

    @Test
    void removingLastActiveAdminIsRejected() {
        User admin = user(UserStatus.ACTIVE, Set.of(Role.ADMIN, Role.ATTENDEE));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(admin));
        when(users.existsOtherActiveAdmin(USER_ID)).thenReturn(false);

        assertThatThrownBy(() -> tx.replaceRoles(USER_ID, Set.of(Role.ATTENDEE)))
                .isInstanceOf(LastActiveAdminException.class);

        verify(users, never()).updateAccess(any());
        verifyNoInteractions(refreshTokens);
    }

    @Test
    void lockingLastActiveAdminIsRejected() {
        User admin = user(UserStatus.ACTIVE, Set.of(Role.ADMIN));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(admin));
        when(users.existsOtherActiveAdmin(USER_ID)).thenReturn(false);

        assertThatThrownBy(() -> tx.changeStatus(USER_ID, UserStatus.LOCKED))
                .isInstanceOf(LastActiveAdminException.class);

        verify(users, never()).updateAccess(any());
        verifyNoInteractions(refreshTokens);
    }

    @Test
    void demotingLockedAdminDoesNotNeedAnotherAdmin() {
        User lockedAdmin = user(UserStatus.LOCKED, Set.of(Role.ADMIN, Role.ATTENDEE));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(lockedAdmin));

        CommittedUserChange result = tx.replaceRoles(USER_ID, Set.of(Role.ATTENDEE));

        assertThat(result.changed()).isTrue();
        assertThat(result.after().getRoles()).containsExactly(Role.ATTENDEE);
        verify(users, never()).existsOtherActiveAdmin(any());
        verify(users).updateAccess(result.after());
    }

    @Test
    void lockingRevokesAllSessions() {
        User attendee = user(UserStatus.ACTIVE, Set.of(Role.ATTENDEE));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(attendee));
        when(refreshTokens.revokeActiveByUser(USER_ID, NOW)).thenReturn(3);

        CommittedUserChange result = tx.changeStatus(USER_ID, UserStatus.LOCKED);

        assertThat(result.changed()).isTrue();
        assertThat(result.after().getStatus()).isEqualTo(UserStatus.LOCKED);
        assertThat(result.revokedSessions()).isEqualTo(3);

        var order = inOrder(users, refreshTokens);
        order.verify(users).lockAdminInvariant();
        order.verify(users).findByIdForUpdate(USER_ID);
        order.verify(users).updateAccess(result.after());
        order.verify(refreshTokens).revokeActiveByUser(USER_ID, NOW);
    }

    @Test
    void lockingAlreadyLockedUserStillRevokesSessions() {
        User locked = user(UserStatus.LOCKED, Set.of(Role.ATTENDEE));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(locked));
        when(refreshTokens.revokeActiveByUser(USER_ID, NOW)).thenReturn(2);

        CommittedUserChange result = tx.changeStatus(USER_ID, UserStatus.LOCKED);

        assertThat(result.changed()).isFalse();
        assertThat(result.after()).isSameAs(locked);
        assertThat(result.revokedSessions()).isEqualTo(2);

        verify(users, never()).updateAccess(any());
        verify(refreshTokens).revokeActiveByUser(USER_ID, NOW);
    }

    @Test
    void activatingDoesNotTouchSessions() {
        User locked = user(UserStatus.LOCKED, Set.of(Role.ATTENDEE));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(locked));

        CommittedUserChange result = tx.changeStatus(USER_ID, UserStatus.ACTIVE);

        assertThat(result.changed()).isTrue();
        assertThat(result.after().getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(result.revokedSessions()).isZero();
        verify(users).updateAccess(result.after());
        verifyNoInteractions(refreshTokens);
    }

    @Test
    void sameRolesWriteNothing() {
        var fixedTx = new ManageUserTx(users, refreshTokens, Clock.fixed(NOW, ZoneOffset.UTC));
        User attendee = user(UserStatus.ACTIVE, Set.of(Role.ATTENDEE, Role.MODERATOR));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(attendee));

        CommittedUserChange result =
                fixedTx.replaceRoles(USER_ID, Set.of(Role.MODERATOR, Role.ATTENDEE));

        assertThat(result.changed()).isFalse();
        assertThat(result.after()).isSameAs(attendee);
        verify(users, never()).existsOtherActiveAdmin(any());
        verify(users, never()).updateAccess(any());
        verifyNoInteractions(refreshTokens);
    }

    private static User user(UserStatus status, Set<Role> roles) {
        Instant created = NOW.minusSeconds(120);
        return new User(
                USER_ID,
                Email.of("member@example.com"),
                "$2a$12$hash",
                status,
                roles,
                0,
                null,
                created,
                created,
                status == UserStatus.DELETED ? created : null);
    }
}
