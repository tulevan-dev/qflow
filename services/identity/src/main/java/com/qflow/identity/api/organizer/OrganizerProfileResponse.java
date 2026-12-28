package com.qflow.identity.api.organizer;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.qflow.identity.domain.organizer.OrganizerProfile;
import java.time.Instant;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record OrganizerProfileResponse(
        UUID userId,
        String orgName,
        String status,
        UUID verifiedBy,
        Instant verifiedAt,
        String rejectionReason) {

    public static OrganizerProfileResponse from(OrganizerProfile profile) {
        return new OrganizerProfileResponse(
                profile.getUserId(),
                profile.getOrgName(),
                profile.getStatus().name(),
                profile.getVerifiedBy(),
                profile.getVerifiedAt(),
                profile.getRejectionReason());
    }
}
