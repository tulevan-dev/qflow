package com.qflow.identity.application.usecase.admin;

import com.qflow.identity.domain.organizer.OrganizerProfile;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class ApproveOrganizerProfileUseCase {

    private final ReviewOrganizerProfileTx reviewTx;

    public ApproveOrganizerProfileUseCase(ReviewOrganizerProfileTx reviewTx) {
        this.reviewTx = reviewTx;
    }

    public OrganizerProfile approve(UUID actorId, UUID userId) {
        Objects.requireNonNull(actorId, "actorId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        OrganizerProfile profile = reviewTx.approve(actorId, userId);
        log.info("Organizer profile approved actorId={} userId={}", actorId, userId);
        return profile;
    }
}
