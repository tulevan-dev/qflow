package com.qflow.identity.application.usecase.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.qflow.identity.domain.exception.OrganizerProfileStateException;
import com.qflow.identity.domain.organizer.OrganizerProfile;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class ApproveOrganizerProfileUseCaseTest {

    private static final UUID ACTOR_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID USER_ID = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00.123456Z");
    private static final String ORG_NAME = "Secret Summit Org";

    private final ReviewOrganizerProfileTx tx = mock(ReviewOrganizerProfileTx.class);
    private final ApproveOrganizerProfileUseCase useCase = new ApproveOrganizerProfileUseCase(tx);

    @Test
    void logsAfterCommitWithoutOrgName(CapturedOutput output) {
        OrganizerProfile verified =
                OrganizerProfile.submit(USER_ID, ORG_NAME).approve(ACTOR_ID, NOW);
        when(tx.approve(ACTOR_ID, USER_ID)).thenReturn(verified);

        OrganizerProfile result = useCase.approve(ACTOR_ID, USER_ID);

        assertThat(result).isSameAs(verified);
        String expected = "Organizer profile approved actorId=" + ACTOR_ID + " userId=" + USER_ID;
        assertThat(output.getOut()).containsOnlyOnce(expected);
        assertThat(output.getAll()).doesNotContain(ORG_NAME);
    }

    @Test
    void doesNotLogWhenTransactionFails(CapturedOutput output) {
        when(tx.approve(ACTOR_ID, USER_ID))
                .thenThrow(new OrganizerProfileStateException("not pending"));

        assertThatThrownBy(() -> useCase.approve(ACTOR_ID, USER_ID))
                .isInstanceOf(OrganizerProfileStateException.class);

        assertThat(output.getAll()).doesNotContain("Organizer profile approved");
    }
}
