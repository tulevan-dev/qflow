package com.qflow.identity.application.usecase.organizer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.qflow.identity.domain.exception.AccountUnavailableException;
import com.qflow.identity.domain.exception.OrganizerProfileNotFoundException;
import com.qflow.identity.domain.organizer.OrganizerProfile;
import com.qflow.identity.domain.organizer.OrganizerProfileRepository;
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

class GetMyOrganizerProfileUseCaseTest {

    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");
    private static final UUID USER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

    private final UserRepository users = mock(UserRepository.class);
    private final OrganizerProfileRepository profiles = mock(OrganizerProfileRepository.class);
    private final GetMyOrganizerProfileUseCase useCase =
            new GetMyOrganizerProfileUseCase(users, profiles);

    @Test
    void returnsProfileForAvailableUser() {
        OrganizerProfile profile = OrganizerProfile.submit(USER_ID, "QFlow Events");
        when(users.findById(USER_ID)).thenReturn(Optional.of(user(UserStatus.ACTIVE)));
        when(profiles.findByUserId(USER_ID)).thenReturn(Optional.of(profile));

        assertThat(useCase.get(USER_ID)).isSameAs(profile);
    }

    @Test
    void throwsNotFoundWhenProfileIsMissing() {
        when(users.findById(USER_ID)).thenReturn(Optional.of(user(UserStatus.ACTIVE)));
        when(profiles.findByUserId(USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.get(USER_ID))
                .isInstanceOf(OrganizerProfileNotFoundException.class)
                .hasMessage("Organizer profile was not found.");
    }

    @Test
    void throwsUnavailableWhenUserIsMissingOrDeleted() {
        when(users.findById(USER_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> useCase.get(USER_ID))
                .isInstanceOf(AccountUnavailableException.class);

        when(users.findById(USER_ID)).thenReturn(Optional.of(user(UserStatus.DELETED)));
        assertThatThrownBy(() -> useCase.get(USER_ID))
                .isInstanceOf(AccountUnavailableException.class);

        verifyNoInteractions(profiles);
    }

    private static User user(UserStatus status) {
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
