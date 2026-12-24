package com.qflow.identity.application.usecase.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.qflow.identity.domain.exception.AccountUnavailableException;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import com.qflow.identity.domain.user.UserStatus;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class GetCurrentUserUseCaseTest {

    private static final UUID USER_ID = UUID.fromString("18d30f0f-5b3f-4eb1-bc8d-9359ef9425a7");
    private static final Instant NOW = Instant.parse("2026-12-23T12:00:00Z");

    private final UserRepository userRepository = mock(UserRepository.class);
    private final GetCurrentUserUseCase useCase = new GetCurrentUserUseCase(userRepository);

    @ParameterizedTest
    @EnumSource(
            value = UserStatus.class,
            names = {"ACTIVE", "LOCKED"})
    void returnsActiveAndLockedUsers(UserStatus status) {
        User user = userWithStatus(status);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        assertThat(useCase.get(USER_ID)).isSameAs(user);
    }

    @Test
    void rejectsMissingOrDeletedUser() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> useCase.get(USER_ID))
                .isInstanceOf(AccountUnavailableException.class);

        when(userRepository.findById(USER_ID))
                .thenReturn(Optional.of(userWithStatus(UserStatus.DELETED)));
        assertThatThrownBy(() -> useCase.get(USER_ID))
                .isInstanceOf(AccountUnavailableException.class);
    }

    private static User userWithStatus(UserStatus status) {
        return new User(
                USER_ID,
                Email.of("member@example.com"),
                "$2a$12$hash",
                status,
                Set.of(Role.ATTENDEE),
                0,
                null,
                NOW,
                NOW,
                status == UserStatus.DELETED ? NOW : null);
    }
}
