package com.qflow.identity.application.usecase.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.qflow.identity.domain.token.RefreshToken;
import com.qflow.identity.domain.token.RefreshTokenRepository;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import com.qflow.identity.domain.user.UserStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class LogoutTxTest {

    private static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID TOKEN_ID = UUID.randomUUID();
    private static final UUID FAMILY_ID = UUID.randomUUID();
    private static final Duration TTL = Duration.ofDays(7);
    private static final Duration FAMILY_TTL = Duration.ofDays(30);
    private static final String HASH = "a".repeat(64);

    private final RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final LogoutTx logoutTx = new LogoutTx(tokens, users, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void revokesFamilyUnderUserLock() {
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenReturn(NOW);
        var tx = new LogoutTx(tokens, users, clock);
        RefreshToken active = token(NOW.plus(TTL), null, null);
        when(tokens.findOwnerByHash(HASH)).thenReturn(Optional.of(USER_ID));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user(UserStatus.ACTIVE)));
        when(tokens.findByHash(HASH)).thenReturn(Optional.of(active));
        when(tokens.revokeActiveInFamily(FAMILY_ID, NOW)).thenReturn(1);

        Optional<UUID> loggedOutUser = tx.revokeFamily(HASH);

        assertThat(loggedOutUser).contains(USER_ID);
        var order = inOrder(tokens, users, clock);
        order.verify(tokens).findOwnerByHash(HASH);
        order.verify(users).findByIdForUpdate(USER_ID);
        order.verify(clock).instant();
        order.verify(tokens).findByHash(HASH);
        order.verify(tokens).revokeActiveInFamily(FAMILY_ID, NOW);
        verify(clock).instant();
        verify(users, never()).updateLoginState(any());
    }

    @Test
    void rotatedTokenStillRevokesFamily() {
        RefreshToken rotated =
                token(NOW.plusSeconds(3600), NOW.minusSeconds(30), UUID.randomUUID());
        when(tokens.findOwnerByHash(HASH)).thenReturn(Optional.of(USER_ID));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user(UserStatus.ACTIVE)));
        when(tokens.findByHash(HASH)).thenReturn(Optional.of(rotated));
        when(tokens.revokeActiveInFamily(FAMILY_ID, NOW)).thenReturn(1);

        assertThat(logoutTx.revokeFamily(HASH)).contains(USER_ID);

        verify(tokens).revokeActiveInFamily(FAMILY_ID, NOW);
    }

    @Test
    void alreadyRevokedFamilyReturnsEmpty() {
        RefreshToken revoked = token(NOW.plusSeconds(3600), NOW.minusSeconds(30), null);
        when(tokens.findOwnerByHash(HASH)).thenReturn(Optional.of(USER_ID));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user(UserStatus.ACTIVE)));
        when(tokens.findByHash(HASH)).thenReturn(Optional.of(revoked));
        when(tokens.revokeActiveInFamily(FAMILY_ID, NOW)).thenReturn(0);

        assertThat(logoutTx.revokeFamily(HASH)).isEmpty();

        verify(tokens).revokeActiveInFamily(FAMILY_ID, NOW);
    }

    @Test
    void expiredTokenChangesNothing() {
        RefreshToken expired = token(NOW, null, null);
        when(tokens.findOwnerByHash(HASH)).thenReturn(Optional.of(USER_ID));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user(UserStatus.ACTIVE)));
        when(tokens.findByHash(HASH)).thenReturn(Optional.of(expired));

        assertThat(logoutTx.revokeFamily(HASH)).isEmpty();

        verify(tokens, never()).revokeActiveInFamily(any(), any());
    }

    @Test
    void unknownTokenDoesNotLockUser() {
        when(tokens.findOwnerByHash(HASH)).thenReturn(Optional.empty());

        assertThat(logoutTx.revokeFamily(HASH)).isEmpty();

        verifyNoInteractions(users);
        verify(tokens, never()).findByHash(any());
        verify(tokens, never()).revokeActiveInFamily(any(), any());
    }

    @ParameterizedTest
    @EnumSource(
            value = UserStatus.class,
            names = {"LOCKED", "DELETED"})
    void inactiveUserCanStillLogOut(UserStatus status) {
        RefreshToken active = token(NOW.plus(TTL), null, null);
        when(tokens.findOwnerByHash(HASH)).thenReturn(Optional.of(USER_ID));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user(status)));
        when(tokens.findByHash(HASH)).thenReturn(Optional.of(active));
        when(tokens.revokeActiveInFamily(FAMILY_ID, NOW)).thenReturn(1);

        assertThat(logoutTx.revokeFamily(HASH)).contains(USER_ID);

        verify(tokens).revokeActiveInFamily(FAMILY_ID, NOW);
    }

    private static User user(UserStatus status) {
        return new User(
                USER_ID,
                Email.of("member@example.com"),
                "password-hash",
                status,
                Set.of(Role.ATTENDEE),
                0,
                null,
                NOW.minusSeconds(60),
                NOW.minusSeconds(60),
                status == UserStatus.DELETED ? NOW : null);
    }

    private static RefreshToken token(Instant expiresAt, Instant revokedAt, UUID replacedBy) {
        return new RefreshToken(
                TOKEN_ID,
                USER_ID,
                HASH,
                FAMILY_ID,
                NOW.minusSeconds(60),
                expiresAt,
                NOW.plus(FAMILY_TTL),
                revokedAt,
                replacedBy);
    }
}
