package com.qflow.identity.application.usecase.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.qflow.identity.application.port.AccessTokenIssuer;
import com.qflow.identity.application.port.RefreshTokenGenerator;
import com.qflow.identity.application.result.AuthenticatedSession;
import com.qflow.identity.application.result.IssuedAccessToken;
import com.qflow.identity.domain.exception.InvalidRefreshTokenException;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class RefreshTokenUseCaseTest {

    private static final String COOKIE = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-AbCdE";
    private static final String HASH = "a".repeat(64);
    private static final UUID USER_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");

    private final RefreshTokenGenerator generator = mock(RefreshTokenGenerator.class);
    private final RefreshTx transactions = mock(RefreshTx.class);
    private final AccessTokenIssuer accessTokens = mock(AccessTokenIssuer.class);
    private final RefreshTokenUseCase refreshSession =
            new RefreshTokenUseCase(generator, transactions, accessTokens);

    @ParameterizedTest
    @MethodSource("malformedCookies")
    void malformedCookieIsRejectedWithoutDatabase(String cookieValue) {
        assertThatThrownBy(() -> refreshSession.refresh(cookieValue))
                .isInstanceOf(InvalidRefreshTokenException.class)
                .hasMessage("Refresh token is invalid or expired.");

        verifyNoInteractions(transactions, accessTokens);
        verify(generator, never()).hash(any());
    }

    @Test
    void hashesCookieAndIssuesTokenFromLockedUserRoles() {
        Set<Role> currentRoles = Set.of(Role.ATTENDEE, Role.ORGANIZER);
        var issued =
                new IssuedAccessToken(
                        "access-token",
                        "key-id",
                        UUID.randomUUID(),
                        NOW,
                        NOW.plusSeconds(600),
                        600);
        when(generator.hash(COOKIE)).thenReturn(HASH);
        when(transactions.rotate(HASH))
                .thenReturn(
                        Optional.of(
                                new CommittedSession(
                                        user(currentRoles),
                                        "rotated-refresh-token",
                                        Duration.ofDays(7))));
        when(accessTokens.issue(USER_ID, currentRoles)).thenReturn(issued);

        AuthenticatedSession session = refreshSession.refresh(COOKIE);

        var order = inOrder(generator, transactions, accessTokens);
        order.verify(generator).hash(COOKIE);
        order.verify(transactions).rotate(HASH);
        order.verify(accessTokens).issue(USER_ID, currentRoles);
        assertThat(session.accessToken()).isSameAs(issued);
        assertThat(session.refreshToken()).isEqualTo("rotated-refresh-token");
        assertThat(session.refreshTokenTtl()).isEqualTo(Duration.ofDays(7));
        assertThat(session.toString()).doesNotContain(issued.token(), session.refreshToken());
    }

    @Test
    void rejectedRotationThrowsAfterTransaction() {
        when(generator.hash(COOKIE)).thenReturn(HASH);
        when(transactions.rotate(HASH)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> refreshSession.refresh(COOKIE))
                .isInstanceOf(InvalidRefreshTokenException.class)
                .hasMessage("Refresh token is invalid or expired.");

        verifyNoInteractions(accessTokens);
    }

    @Test
    void exceptionDoesNotExposeCookie() {
        when(generator.hash(COOKIE)).thenReturn(HASH);
        when(transactions.rotate(HASH)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> refreshSession.refresh(COOKIE))
                .isInstanceOf(InvalidRefreshTokenException.class)
                .satisfies(ex -> {
                    assertThat(ex.getMessage()).doesNotContain(COOKIE);
                    assertThat(ex.toString()).doesNotContain(COOKIE);
                });

        String malformed = "malformed-secret-cookie-value";
        assertThatThrownBy(() -> refreshSession.refresh(malformed))
                .isInstanceOf(InvalidRefreshTokenException.class)
                .satisfies(ex -> {
                    assertThat(ex.getMessage()).doesNotContain(malformed);
                    assertThat(ex.toString()).doesNotContain(malformed);
                });
    }

    private static Stream<String> malformedCookies() {
        return Stream.of(
                null,
                "",
                " ",
                "a".repeat(42),
                "a".repeat(44),
                "a".repeat(42) + "+",
                "a".repeat(42) + "=",
                "a".repeat(42) + "é",
                "a".repeat(43) + "\n");
    }

    private static User user(Set<Role> roles) {
        return new User(
                USER_ID,
                Email.of("member@example.com"),
                "password-hash",
                UserStatus.ACTIVE,
                roles,
                0,
                null,
                NOW,
                NOW,
                null);
    }
}
