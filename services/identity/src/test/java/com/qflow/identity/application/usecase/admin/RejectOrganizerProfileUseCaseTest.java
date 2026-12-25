package com.qflow.identity.application.usecase.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.qflow.identity.domain.exception.OrganizerProfileStateException;
import com.qflow.identity.domain.organizer.OrganizerProfile;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class RejectOrganizerProfileUseCaseTest {

    private static final UUID ACTOR_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID USER_ID = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final String REASON = "Sensitive rejection reason";

    private final ReviewOrganizerProfileTx tx = mock(ReviewOrganizerProfileTx.class);
    private final RejectOrganizerProfileUseCase useCase = new RejectOrganizerProfileUseCase(tx);

    @Test
    void logsAfterCommitWithoutReason(CapturedOutput output) {
        OrganizerProfile rejected = OrganizerProfile.submit(USER_ID, "QFlow Events").reject(REASON);
        when(tx.reject(USER_ID, REASON)).thenReturn(rejected);

        OrganizerProfile result = useCase.reject(ACTOR_ID, USER_ID, REASON);

        assertThat(result).isSameAs(rejected);
        String expected = "Organizer profile rejected actorId=" + ACTOR_ID + " userId=" + USER_ID;
        assertThat(output.getOut()).containsOnlyOnce(expected);
        assertThat(output.getAll()).doesNotContain(REASON);
    }

    @Test
    void doesNotLogWhenTransactionFails(CapturedOutput output) {
        when(tx.reject(USER_ID, REASON))
                .thenThrow(new OrganizerProfileStateException("not pending"));

        assertThatThrownBy(() -> useCase.reject(ACTOR_ID, USER_ID, REASON))
                .isInstanceOf(OrganizerProfileStateException.class);

        assertThat(output.getAll()).doesNotContain("Organizer profile rejected");
    }
}
