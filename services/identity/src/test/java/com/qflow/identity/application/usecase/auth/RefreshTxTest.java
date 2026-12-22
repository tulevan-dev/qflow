package com.qflow.identity.application.usecase.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.qflow.identity.application.port.RefreshTokenGenerator;
import com.qflow.identity.application.result.GeneratedRefreshToken;
import com.qflow.identity.config.AuthProperties;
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
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

class RefreshTxTest {

    private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID TOKEN_ID = UUID.randomUUID();
    private static final UUID FAMILY_ID = UUID.randomUUID();
    private static final Duration TTL = Duration.ofDays(7);
    private static final Duration FAMILY_TTL = Duration.ofDays(30);
    private static final String HASH = "a".repeat(64);
    private static final String NEW_TOKEN = "new-refresh-token-value";
    private static final String NEW_HASH = "b".repeat(64);
    private static final AuthProperties PROPERTIES =
            new AuthProperties(
                    new AuthProperties.Login(5, Duration.ofMinutes(15)),
                    new AuthProperties.RefreshToken(TTL, FAMILY_TTL));

    private final RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenGenerator generator = mock(RefreshTokenGenerator.class);
    private final RefreshTx transactions =
            new RefreshTx(tokens, users, generator, PROPERTIES, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void rotatesActiveTokenUnderUserLock() {
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenReturn(NOW);
        var refresh = new RefreshTx(tokens, users, generator, PROPERTIES, clock);
        User lockedUser = user(UserStatus.ACTIVE, Set.of(Role.ATTENDEE, Role.ORGANIZER), 0, null);
        RefreshToken current = token(NOW.plus(TTL), NOW.plus(FAMILY_TTL), null, null);
        when(tokens.findOwnerByHash(HASH)).thenReturn(Optional.of(USER_ID));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(lockedUser));
        when(tokens.findByHash(HASH)).thenReturn(Optional.of(current));
        when(tokens.revokeIfActive(TOKEN_ID, NOW)).thenReturn(true);
        when(generator.generate()).thenReturn(new GeneratedRefreshToken(NEW_TOKEN, NEW_HASH));

        CommittedSession session = refresh.rotate(HASH).orElseThrow();

        var nextCaptor = ArgumentCaptor.forClass(RefreshToken.class);
        var order = inOrder(tokens, users, clock, generator);
        order.verify(tokens).findOwnerByHash(HASH);
        order.verify(users).findByIdForUpdate(USER_ID);
        order.verify(clock).instant();
        order.verify(tokens).findByHash(HASH);
        order.verify(tokens).revokeIfActive(TOKEN_ID, NOW);
        order.verify(generator).generate();
        order.verify(tokens).add(nextCaptor.capture());
        RefreshToken next = nextCaptor.getValue();
        order.verify(tokens).linkReplacement(TOKEN_ID, next.id());
        verify(clock).instant();

        assertThat(next.id()).isNotEqualTo(TOKEN_ID);
        assertThat(next.userId()).isEqualTo(USER_ID);
        assertThat(next.familyId()).isEqualTo(FAMILY_ID);
        assertThat(next.familyExpiresAt()).isEqualTo(current.familyExpiresAt());
        assertThat(next.tokenHash()).isEqualTo(NEW_HASH);
        assertThat(next.createdAt()).isEqualTo(NOW);
        assertThat(next.expiresAt()).isEqualTo(NOW.plus(TTL));
        assertThat(next.revokedAt()).isNull();
        assertThat(next.replacedBy()).isNull();
        assertThat(session.user()).isSameAs(lockedUser);
        assertThat(session.refreshToken()).isEqualTo(NEW_TOKEN);
        assertThat(session.refreshTokenTtl()).isEqualTo(TTL);
    }

    @Test
    void capsRotatedLifetimeAtFamilyExpiry() {
        Duration remaining = Duration.ofDays(2);
        Instant familyExpiry = NOW.plus(remaining);
        RefreshToken current = token(familyExpiry, familyExpiry, null, null);
        when(tokens.findOwnerByHash(HASH)).thenReturn(Optional.of(USER_ID));
        when(users.findByIdForUpdate(USER_ID))
                .thenReturn(Optional.of(user(UserStatus.ACTIVE, 0, null)));
        when(tokens.findByHash(HASH)).thenReturn(Optional.of(current));
        when(tokens.revokeIfActive(TOKEN_ID, NOW)).thenReturn(true);
        when(generator.generate()).thenReturn(new GeneratedRefreshToken(NEW_TOKEN, NEW_HASH));

        CommittedSession session = transactions.rotate(HASH).orElseThrow();

        var nextCaptor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(tokens).add(nextCaptor.capture());
        assertThat(nextCaptor.getValue().expiresAt()).isEqualTo(familyExpiry);
        assertThat(session.refreshTokenTtl()).isEqualTo(remaining);
    }

    @Test
    void reuseOfRotatedTokenRevokesFamily() {
        RefreshToken rotated =
                token(
                        NOW.plusSeconds(3600),
                        NOW.plus(FAMILY_TTL),
                        NOW.minusSeconds(30),
                        UUID.randomUUID());
        when(tokens.findOwnerByHash(HASH)).thenReturn(Optional.of(USER_ID));
        when(users.findByIdForUpdate(USER_ID))
                .thenReturn(Optional.of(user(UserStatus.ACTIVE, 0, null)));
        when(tokens.findByHash(HASH)).thenReturn(Optional.of(rotated));

        assertThat(transactions.rotate(HASH)).isEmpty();

        verify(tokens).revokeActiveInFamily(FAMILY_ID, NOW);
        verify(tokens, never()).revokeIfActive(any(), any());
        verify(tokens, never()).add(any());
        verify(tokens, never()).linkReplacement(any(), any());
        verifyNoInteractions(generator);
    }

    @Test
    void lostConditionalUpdateIsTreatedAsReuse() {
        RefreshToken active = token(NOW.plus(TTL), NOW.plus(FAMILY_TTL), null, null);
        when(tokens.findOwnerByHash(HASH)).thenReturn(Optional.of(USER_ID));
        when(users.findByIdForUpdate(USER_ID))
                .thenReturn(Optional.of(user(UserStatus.ACTIVE, 0, null)));
        when(tokens.findByHash(HASH)).thenReturn(Optional.of(active));
        when(tokens.revokeIfActive(TOKEN_ID, NOW)).thenReturn(false);

        assertThat(transactions.rotate(HASH)).isEmpty();

        verify(tokens).revokeActiveInFamily(FAMILY_ID, NOW);
        verify(tokens, never()).add(any());
        verify(tokens, never()).linkReplacement(any(), any());
        verifyNoInteractions(generator);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedWithoutReuse")
    void rejectsWithoutRevokingFamily(
            String description,
            Optional<UUID> ownerId,
            Optional<User> lockedUser,
            Optional<RefreshToken> foundToken) {
        when(tokens.findOwnerByHash(HASH)).thenReturn(ownerId);
        when(users.findByIdForUpdate(USER_ID)).thenReturn(lockedUser);
        when(tokens.findByHash(HASH)).thenReturn(foundToken);

        assertThat(transactions.rotate(HASH)).isEmpty();

        if (ownerId.isEmpty()) {
            verify(users, never()).findByIdForUpdate(any());
        }
        verify(tokens, never()).revokeActiveInFamily(any(), any());
        verify(tokens, never()).revokeIfActive(any(), any());
        verify(tokens, never()).add(any());
        verifyNoInteractions(generator);
    }

    @ParameterizedTest
    @EnumSource(
            value = UserStatus.class,
            names = {"LOCKED", "DELETED"})
    void rejectsInactiveUserWithoutTouchingTokens(UserStatus status) {
        RefreshToken active = token(NOW.plus(TTL), NOW.plus(FAMILY_TTL), null, null);
        when(tokens.findOwnerByHash(HASH)).thenReturn(Optional.of(USER_ID));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user(status, 0, null)));
        when(tokens.findByHash(HASH)).thenReturn(Optional.of(active));

        assertThat(transactions.rotate(HASH)).isEmpty();

        verify(tokens, never()).revokeIfActive(any(), any());
        verify(tokens, never()).revokeActiveInFamily(any(), any());
        verifyNoInteractions(generator);
    }

    @ParameterizedTest
    @EnumSource(
            value = UserStatus.class,
            names = {"LOCKED", "DELETED"})
    void reuseRevokesFamilyEvenWhenUserIsInactive(UserStatus status) {
        RefreshToken rotated =
                token(
                        NOW.plusSeconds(3600),
                        NOW.plus(FAMILY_TTL),
                        NOW.minusSeconds(30),
                        UUID.randomUUID());
        when(tokens.findOwnerByHash(HASH)).thenReturn(Optional.of(USER_ID));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user(status, 0, null)));
        when(tokens.findByHash(HASH)).thenReturn(Optional.of(rotated));

        assertThat(transactions.rotate(HASH)).isEmpty();

        verify(tokens).revokeActiveInFamily(FAMILY_ID, NOW);
        verifyNoInteractions(generator);
    }

    @Test
    void temporaryLoginLockDoesNotBlockRefresh() {
        User temporarilyLocked = user(UserStatus.ACTIVE, 5, NOW.plus(Duration.ofMinutes(10)));
        RefreshToken active = token(NOW.plus(TTL), NOW.plus(FAMILY_TTL), null, null);
        when(tokens.findOwnerByHash(HASH)).thenReturn(Optional.of(USER_ID));
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(temporarilyLocked));
        when(tokens.findByHash(HASH)).thenReturn(Optional.of(active));
        when(tokens.revokeIfActive(TOKEN_ID, NOW)).thenReturn(true);
        when(generator.generate()).thenReturn(new GeneratedRefreshToken(NEW_TOKEN, NEW_HASH));

        assertThat(transactions.rotate(HASH)).isPresent();
        verify(users, never()).updateLoginState(any());
    }

    private static Stream<Arguments> rejectedWithoutReuse() {
        Optional<UUID> owner = Optional.of(USER_ID);
        Optional<User> activeUser = Optional.of(user(UserStatus.ACTIVE, 0, null));
        return Stream.of(
                Arguments.of(
                        "no token owner", Optional.empty(), Optional.empty(), Optional.empty()),
                Arguments.of("missing user row", owner, Optional.empty(), Optional.empty()),
                Arguments.of("token missing after lock", owner, activeUser, Optional.empty()),
                Arguments.of(
                        "expired active token",
                        owner,
                        activeUser,
                        Optional.of(token(NOW, NOW.plus(FAMILY_TTL), null, null))),
                Arguments.of(
                        "expired rotated token",
                        owner,
                        activeUser,
                        Optional.of(
                                token(
                                        NOW.minusSeconds(1),
                                        NOW.plus(FAMILY_TTL),
                                        NOW.minusSeconds(10),
                                        UUID.randomUUID()))),
                Arguments.of(
                        "revoked without replacement",
                        owner,
                        activeUser,
                        Optional.of(
                                token(
                                        NOW.plusSeconds(3600),
                                        NOW.plus(FAMILY_TTL),
                                        NOW.minusSeconds(10),
                                        null))));
    }

    private static User user(UserStatus status, int failures, Instant lockedUntil) {
        return user(status, Set.of(Role.ATTENDEE), failures, lockedUntil);
    }

    private static User user(
            UserStatus status, Set<Role> roles, int failures, Instant lockedUntil) {
        return new User(
                USER_ID,
                Email.of("member@example.com"),
                "password-hash",
                status,
                roles,
                failures,
                lockedUntil,
                NOW.minusSeconds(60),
                NOW.minusSeconds(60),
                status == UserStatus.DELETED ? NOW : null);
    }

    private static RefreshToken token(
            Instant expiresAt, Instant familyExpiresAt, Instant revokedAt, UUID replacedBy) {
        return new RefreshToken(
                TOKEN_ID,
                USER_ID,
                HASH,
                FAMILY_ID,
                NOW.minusSeconds(60),
                expiresAt,
                familyExpiresAt,
                revokedAt,
                replacedBy);
    }
}
