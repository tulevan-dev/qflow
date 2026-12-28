package com.qflow.identity.api.admin;

import com.qflow.identity.api.validation.StrictStringDeserializer;
import com.qflow.identity.api.validation.ValidOrganizerText;
import com.qflow.identity.domain.organizer.OrganizerTextPolicy;
import tools.jackson.databind.annotation.JsonDeserialize;

public record RejectOrganizerRequest(
        @ValidOrganizerText(max = OrganizerTextPolicy.REASON_MAX_CODE_POINTS)
                @JsonDeserialize(using = StrictStringDeserializer.class)
                String reason) {

    @Override
    public String toString() {
        return "RejectOrganizerRequest[reason=***]";
    }
}
