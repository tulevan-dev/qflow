package com.qflow.identity.api.organizer;

import com.qflow.identity.api.validation.StrictStringDeserializer;
import com.qflow.identity.api.validation.ValidOrganizerText;
import com.qflow.identity.domain.organizer.OrganizerTextPolicy;
import tools.jackson.databind.annotation.JsonDeserialize;

public record OrganizerProfileRequest(
        @ValidOrganizerText(max = OrganizerTextPolicy.ORG_NAME_MAX_CODE_POINTS)
                @JsonDeserialize(using = StrictStringDeserializer.class)
                String orgName) {

    @Override
    public String toString() {
        return "OrganizerProfileRequest[orgName=***]";
    }
}
