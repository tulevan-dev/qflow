package com.qflow.identity.application.usecase.organizer;

import com.qflow.identity.domain.organizer.OrganizerProfile;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class SubmitOrganizerProfileUseCase {

    private final SubmitOrganizerProfileTx submitTx;

    public SubmitOrganizerProfileUseCase(SubmitOrganizerProfileTx submitTx) {
        this.submitTx = submitTx;
    }

    public OrganizerProfile submit(UUID userId, String orgName) {
        Objects.requireNonNull(userId, "userId must not be null");
        OrganizerProfile profile = submitTx.submit(userId, orgName);
        log.info("Organizer profile submitted userId={}", userId);
        return profile;
    }
}
