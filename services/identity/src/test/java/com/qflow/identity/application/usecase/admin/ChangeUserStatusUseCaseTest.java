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
class ChangeUserStatusUseCaseTest {

    private static final UUID ACTOR_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID USER_ID = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");

    private final ManageUserTx manageUserTx = mock(ManageUserTx.class);
    private final ChangeUserStatusUseCase useCase = new ChangeUserStatusUseCase(manageUserTx);

    @Test
    void logsStatusChangeAndRevokedSessionsAfterCommitWhenChanged(CapturedOutput output) {
        User before = user(UserStatus.ACTIVE);
        User after = before.changeStatus(UserStatus.LOCKED, NOW);
        when(manageUserTx.changeStatus(USER_ID, UserStatus.LOCKED))
                .thenReturn(new CommittedUserChange(before, after, 2));

        User result = useCase.change(ACTOR_ID, USER_ID, UserStatus.LOCKED);

        assertThat(result).isSameAs(after);
        assertThat(output.getOut())
                .contains(
                        "User status changed actorId="
                                + ACTOR_ID
                                + " userId="
                                + USER_ID
                                + " from=ACTIVE to=LOCKED revokedSessions=2");
        assertThat(output.getAll()).doesNotContain("member@example.com");
    }

    @Test
    void doesNotLogWhenStatusUnchanged(CapturedOutput output) {
        User before = user(UserStatus.LOCKED);
        when(manageUserTx.changeStatus(USER_ID, UserStatus.LOCKED))
                .thenReturn(new CommittedUserChange(before, before, 1));

        User result = useCase.change(ACTOR_ID, USER_ID, UserStatus.LOCKED);

        assertThat(result).isSameAs(before);
        assertThat(output.getAll()).doesNotContain("User status changed");
    }

    private static User user(UserStatus status) {
        Instant created = NOW.minusSeconds(60);
        return new User(
                USER_ID,
                Email.of("member@example.com"),
                "$2a$12$hash",
                status,
                Set.of(Role.ATTENDEE),
                0,
                null,
                created,
                created,
                null);
    }
}
