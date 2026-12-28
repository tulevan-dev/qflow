package com.qflow.identity.application.usecase.organizer;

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
class SubmitOrganizerProfileUseCaseTest {

    private static final UUID USER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final String ORG_NAME = "Secret Summit Org";

    private final SubmitOrganizerProfileTx tx = mock(SubmitOrganizerProfileTx.class);
    private final SubmitOrganizerProfileUseCase useCase = new SubmitOrganizerProfileUseCase(tx);

    @Test
    void logsAfterCommitWithoutOrgName(CapturedOutput output) {
        OrganizerProfile profile = OrganizerProfile.submit(USER_ID, ORG_NAME);
        when(tx.submit(USER_ID, ORG_NAME)).thenReturn(profile);

        OrganizerProfile result = useCase.submit(USER_ID, ORG_NAME);

        assertThat(result).isSameAs(profile);
        String expected = "Organizer profile submitted userId=" + USER_ID;
        assertThat(output.getOut()).containsOnlyOnce(expected);
        assertThat(output.getAll()).doesNotContain(ORG_NAME);
    }

    @Test
    void doesNotLogWhenTransactionFails(CapturedOutput output) {
        when(tx.submit(USER_ID, ORG_NAME))
                .thenThrow(new OrganizerProfileStateException("already open"));

        assertThatThrownBy(() -> useCase.submit(USER_ID, ORG_NAME))
                .isInstanceOf(OrganizerProfileStateException.class);

        assertThat(output.getAll()).doesNotContain("Organizer profile submitted");
    }
}
