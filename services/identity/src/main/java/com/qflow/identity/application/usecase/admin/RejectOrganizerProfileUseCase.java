package com.qflow.identity.application.usecase.admin;

import com.qflow.identity.domain.organizer.OrganizerProfile;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class RejectOrganizerProfileUseCase {

    private final ReviewOrganizerProfileTx reviewTx;

    public RejectOrganizerProfileUseCase(ReviewOrganizerProfileTx reviewTx) {
        this.reviewTx = reviewTx;
    }

    public OrganizerProfile reject(UUID actorId, UUID userId, String reason) {
        Objects.requireNonNull(actorId, "actorId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        OrganizerProfile profile = reviewTx.reject(userId, reason);
        log.info("Organizer profile rejected actorId={} userId={}", actorId, userId);
        return profile;
    }
}
