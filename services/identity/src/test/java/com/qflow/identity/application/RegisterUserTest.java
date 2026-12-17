package com.qflow.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.qflow.identity.domain.EmailAlreadyRegisteredException;
import com.qflow.identity.domain.PasswordHasher;
import com.qflow.identity.domain.Role;
import com.qflow.identity.domain.User;
import com.qflow.identity.domain.UserRepository;
import com.qflow.identity.domain.UserStatus;
import com.qflow.identity.infrastructure.security.BcryptPasswordHasher;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class RegisterUserTest {

    private static final Instant NOW = Instant.parse("2026-12-04T08:00:00Z");
    private static final String EMAIL = "member@example.com";
    private static final String PASSWORD = "  correct horse battery staple  ";
    private static final String HASH = "test-hash";

    private final UserRepository repository = mock(UserRepository.class);
    private final PasswordHasher hasher = mock(PasswordHasher.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void registersActiveAttendeeWithNormalizedEmailHashAndClockTime() {
        Clock registrationClock = mock(Clock.class);
        when(registrationClock.instant()).thenReturn(NOW);
        when(hasher.hash(PASSWORD)).thenReturn(HASH);
        var registerUser = new RegisterUser(repository, hasher, registrationClock);

        User user = registerUser.register("  Member@Example.COM ", PASSWORD);

        assertThat(user.getEmail().value()).isEqualTo(EMAIL);
        assertThat(user.getRoles()).containsExactly(Role.ATTENDEE);
        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(user.getPasswordHash()).isEqualTo(HASH);
        assertThat(user.getCreatedAt()).isEqualTo(NOW);
        assertThat(user.getUpdatedAt()).isEqualTo(NOW);
        verify(repository).add(user);
        verify(registrationClock).instant();
    }

    @Test
    void propagatesDuplicateEmailConflict() {
        doThrow(new EmailAlreadyRegisteredException()).when(repository).add(any());
        when(hasher.hash(PASSWORD)).thenReturn(HASH);
        var registerUser = new RegisterUser(repository, hasher, clock);

        assertThatThrownBy(() -> registerUser.register(EMAIL, PASSWORD))
                .isInstanceOf(EmailAlreadyRegisteredException.class);
    }

    @Test
    void doesNotPersistWhenPasswordPolicyFails() {
        var registerUser = new RegisterUser(repository, new BcryptPasswordHasher(), clock);

        assertThatThrownBy(() -> registerUser.register(EMAIL, "short-password"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(repository);
    }
}
