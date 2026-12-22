package com.qflow.identity.application.usecase.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.qflow.identity.application.port.AccessTokenIssuer;
import com.qflow.identity.application.port.PasswordHasher;
import com.qflow.identity.application.result.AuthenticatedSession;
import com.qflow.identity.application.result.IssuedAccessToken;
import com.qflow.identity.domain.exception.InvalidCredentialsException;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import com.qflow.identity.domain.user.UserStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LoginUseCaseTest {

    private static final String RAW_EMAIL = "  MEMBER@example.com ";
    private static final Email EMAIL = Email.of("member@example.com");
    private static final String PASSWORD = "  correct horse battery staple  ";
    private static final String HASH = "password-hash";
    private static final String DUMMY = "dummy-hash";
    private static final UUID USER_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");

    private final UserRepository users = mock(UserRepository.class);
    private final PasswordHasher hasher = mock(PasswordHasher.class);
    private final LoginTx transactions = mock(LoginTx.class);
    private final AccessTokenIssuer accessTokens = mock(AccessTokenIssuer.class);
    private LoginUseCase authenticate;

    @BeforeEach
    void setUp() {
        when(hasher.hash(anyString())).thenReturn(DUMMY);
        authenticate = new LoginUseCase(users, hasher, transactions, accessTokens);
    }

    @Test
    void unknownEmailHashesAgainstDummyOnce() {
        when(users.findByEmail(EMAIL)).thenReturn(Optional.empty());
        when(hasher.matches(PASSWORD, DUMMY)).thenReturn(true);

        assertThatThrownBy(() -> authenticate.login(RAW_EMAIL, PASSWORD))
                .isInstanceOf(InvalidCredentialsException.class)
                .hasMessage("Email or password is incorrect.");

        verify(hasher).matches(PASSWORD, DUMMY);
        verify(hasher, times(1)).matches(any(), any());
        verifyNoInteractions(transactions, accessTokens);
    }

    @Test
    void wrongPasswordRecordsFailureThenRejects() {
        when(users.findByEmail(EMAIL))
                .thenReturn(Optional.of(user(UserStatus.ACTIVE, Set.of(Role.ATTENDEE))));
        when(hasher.matches(PASSWORD, HASH)).thenReturn(false);

        assertThatThrownBy(() -> authenticate.login(RAW_EMAIL, PASSWORD))
                .isInstanceOf(InvalidCredentialsException.class)
                .hasMessage("Email or password is incorrect.");

        var order = inOrder(hasher, transactions);
        order.verify(hasher).matches(PASSWORD, HASH);
        order.verify(transactions).recordFailedLogin(USER_ID);
        verify(hasher, times(1)).matches(any(), any());
        verify(transactions, never()).startSession(any());
        verifyNoInteractions(accessTokens);
    }

    @Test
    void unavailableAccountStillHashesAndGetsSameError() {
        when(users.findByEmail(EMAIL))
                .thenReturn(Optional.of(user(UserStatus.LOCKED, Set.of(Role.ATTENDEE))));
        when(hasher.matches(PASSWORD, HASH)).thenReturn(true);
        when(transactions.startSession(USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authenticate.login(RAW_EMAIL, PASSWORD))
                .isInstanceOf(InvalidCredentialsException.class)
                .hasMessage("Email or password is incorrect.");

        verify(hasher).matches(PASSWORD, HASH);
        verify(hasher, times(1)).matches(any(), any());
        verify(transactions).startSession(USER_ID);
        verify(transactions, never()).recordFailedLogin(any());
        verifyNoInteractions(accessTokens);
    }

    @Test
    void issuesAccessTokenFromRolesReadUnderLock() {
        Set<Role> currentRoles = Set.of(Role.ATTENDEE, Role.ORGANIZER);
        var issued =
                new IssuedAccessToken(
                        "access-token",
                        "key-id",
                        UUID.randomUUID(),
                        NOW,
                        NOW.plusSeconds(600),
                        600);
        when(users.findByEmail(EMAIL))
                .thenReturn(Optional.of(user(UserStatus.ACTIVE, Set.of(Role.ATTENDEE))));
        when(hasher.matches(PASSWORD, HASH)).thenReturn(true);
        when(transactions.startSession(USER_ID))
                .thenReturn(
                        Optional.of(
                                new CommittedSession(
                                        user(UserStatus.ACTIVE, currentRoles),
                                        "refresh-token",
                                        Duration.ofDays(7))));
        when(accessTokens.issue(USER_ID, currentRoles)).thenReturn(issued);

        AuthenticatedSession session = authenticate.login(RAW_EMAIL, PASSWORD);

        var order = inOrder(hasher, transactions, accessTokens);
        order.verify(hasher).matches(PASSWORD, HASH);
        order.verify(transactions).startSession(USER_ID);
        order.verify(accessTokens).issue(USER_ID, currentRoles);
        verify(hasher, times(1)).matches(any(), any());
        verify(transactions, never()).recordFailedLogin(any());
        assertThat(session.accessToken()).isSameAs(issued);
        assertThat(session.refreshToken()).isEqualTo("refresh-token");
        assertThat(session.refreshTokenTtl()).isEqualTo(Duration.ofDays(7));
        assertThat(session.toString()).doesNotContain(issued.token(), session.refreshToken());
    }

    @Test
    void invalidPasswordDoesNotCountAsFailure() {
        assertThatThrownBy(() -> authenticate.login(RAW_EMAIL, "short"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(users, transactions, accessTokens);
        verify(hasher, never()).matches(any(), any());
    }

    @Test
    void invalidEmailDoesNotCountAsFailure() {
        assertThatThrownBy(() -> authenticate.login("not-an-email", PASSWORD))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(users, transactions, accessTokens);
        verify(hasher, never()).matches(any(), any());
    }

    private static User user(UserStatus status, Set<Role> roles) {
        return new User(USER_ID, EMAIL, HASH, status, roles, 0, null, NOW, NOW, null);
    }
}
