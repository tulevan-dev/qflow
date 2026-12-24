package com.qflow.identity.application.usecase.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserStatus;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class ReplaceUserRolesUseCaseTest {

    private static final UUID ACTOR_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID USER_ID = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");

    private final ManageUserTx manageUserTx = mock(ManageUserTx.class);
    private final ReplaceUserRolesUseCase useCase = new ReplaceUserRolesUseCase(manageUserTx);

    @Test
    void logsSortedRolesAfterCommitWhenChanged(CapturedOutput output) {
        User before = user(Set.of(Role.MODERATOR, Role.ATTENDEE));
        User after = before.changeRoles(Set.of(Role.ADMIN, Role.ATTENDEE), NOW);
        when(manageUserTx.replaceRoles(USER_ID, Set.of(Role.ADMIN, Role.ATTENDEE)))
                .thenReturn(new CommittedUserChange(before, after, 0));

        User result = useCase.replace(ACTOR_ID, USER_ID, Set.of(Role.ADMIN, Role.ATTENDEE));

        assertThat(result).isSameAs(after);
        assertThat(output.getOut())
                .contains(
                        "User roles changed actorId="
                                + ACTOR_ID
                                + " userId="
                                + USER_ID
                                + " from=[ATTENDEE, MODERATOR] to=[ADMIN, ATTENDEE]");
        assertThat(output.getAll()).doesNotContain("member@example.com");
    }

    @Test
    void doesNotLogWhenRolesUnchanged(CapturedOutput output) {
        User before = user(Set.of(Role.ATTENDEE));
        when(manageUserTx.replaceRoles(USER_ID, Set.of(Role.ATTENDEE)))
                .thenReturn(new CommittedUserChange(before, before, 0));

        User result = useCase.replace(ACTOR_ID, USER_ID, Set.of(Role.ATTENDEE));

        assertThat(result).isSameAs(before);
        assertThat(output.getAll()).doesNotContain("User roles changed");
    }

    private static User user(Set<Role> roles) {
        Instant created = NOW.minusSeconds(60);
        return new User(
                USER_ID,
                Email.of("member@example.com"),
                "$2a$12$hash",
                UserStatus.ACTIVE,
                roles,
                0,
                null,
                created,
                created,
                null);
    }
}
