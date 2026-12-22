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
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

class LoginTxTest {

    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");
    private static final UUID USER_ID = UUID.randomUUID();
    private static final Duration TTL = Duration.ofDays(7);
    private static final Duration FAMILY_TTL = Duration.ofDays(30);
    private static final String TOKEN = "refresh-token-value";
    private static final String HASH = "refresh-token-hash";
    private static final AuthProperties PROPERTIES =
            new AuthProperties(
                    new AuthProperties.Login(5, Duration.ofMinutes(15)),
                    new AuthProperties.RefreshToken(TTL, FAMILY_TTL));

    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenRepository refreshTokens = mock(RefreshTokenRepository.class);
    private final RefreshTokenGenerator generator = mock(RefreshTokenGenerator.class);
    private final LoginTx transactions =
            new LoginTx(
                    users, refreshTokens, generator, PROPERTIES, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void recordsFailureUnderRowLock() {
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenReturn(NOW);
        when(users.findByIdForUpdate(USER_ID))
                .thenReturn(Optional.of(user(UserStatus.ACTIVE, 3, null)));
        var login = new LoginTx(users, refreshTokens, generator, PROPERTIES, clock);

        login.recordFailedLogin(USER_ID);

        var updated = ArgumentCaptor.forClass(User.class);
        var order = inOrder(users, clock);
        order.verify(users).findByIdForUpdate(USER_ID);
        order.verify(clock).instant();
        order.verify(users).updateLoginState(updated.capture());
        assertThat(updated.getValue().getFailedLoginCount()).isEqualTo(4);
        assertThat(updated.getValue().getUpdatedAt()).isEqualTo(NOW);
        verify(clock).instant();
        verifyNoInteractions(refreshTokens, generator);
    }

    @Test
    void startsSessionWithFreshFamilyAndResetsCounter() {
        when(users.findByIdForUpdate(USER_ID))
                .thenReturn(Optional.of(user(UserStatus.ACTIVE, 3, null)));
        when(generator.generate()).thenReturn(new GeneratedRefreshToken(TOKEN, HASH));

        CommittedSession session = transactions.startSession(USER_ID).orElseThrow();

        var updated = ArgumentCaptor.forClass(User.class);
        var persisted = ArgumentCaptor.forClass(RefreshToken.class);
        var order = inOrder(users, refreshTokens);
        order.verify(users).findByIdForUpdate(USER_ID);
        order.verify(users).updateLoginState(updated.capture());
        order.verify(refreshTokens).add(persisted.capture());
        assertThat(updated.getValue().getFailedLoginCount()).isZero();
        assertThat(updated.getValue().getLockedUntil()).isNull();
        assertThat(session.user()).isSameAs(updated.getValue());
        assertThat(session.refreshToken()).isEqualTo(TOKEN);
        assertThat(session.refreshTokenTtl()).isEqualTo(TTL);
        assertThat(session.toString()).doesNotContain(TOKEN, HASH);
        RefreshToken token = persisted.getValue();
        assertThat(token.userId()).isEqualTo(USER_ID);
        assertThat(token.tokenHash()).isEqualTo(HASH);
        assertThat(token.createdAt()).isEqualTo(NOW);
        assertThat(token.expiresAt()).isEqualTo(NOW.plus(TTL));
        assertThat(token.familyExpiresAt()).isEqualTo(NOW.plus(FAMILY_TTL));
    }

    @ParameterizedTest
    @MethodSource("unavailableAccounts")
    void doesNotStartSessionWhenAccountBecameUnavailable(Optional<User> account) {
        when(users.findByIdForUpdate(USER_ID)).thenReturn(account);

        assertThat(transactions.startSession(USER_ID)).isEmpty();

        verify(users, never()).updateLoginState(any());
        verifyNoInteractions(refreshTokens, generator);
    }

    @ParameterizedTest
    @MethodSource("unavailableAccounts")
    void doesNotRecordFailureWhenAccountBecameUnavailable(Optional<User> account) {
        when(users.findByIdForUpdate(USER_ID)).thenReturn(account);

        transactions.recordFailedLogin(USER_ID);

        verify(users, never()).updateLoginState(any());
        verifyNoInteractions(refreshTokens, generator);
    }

    private static Stream<Optional<User>> unavailableAccounts() {
        return Stream.of(
                Optional.of(user(UserStatus.LOCKED, 0, null)),
                Optional.of(user(UserStatus.DELETED, 0, null)),
                Optional.of(user(UserStatus.ACTIVE, 5, NOW.plusSeconds(1))),
                Optional.empty());
    }

    private static User user(UserStatus status, int failures, Instant lockedUntil) {
        return new User(
                USER_ID,
                Email.of("member@example.com"),
                "password-hash",
                status,
                Set.of(Role.ATTENDEE),
                failures,
                lockedUntil,
                NOW.minusSeconds(60),
                NOW.minusSeconds(60),
                status == UserStatus.DELETED ? NOW : null);
    }
}
