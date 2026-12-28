package com.qflow.identity.api.organizer;

import com.qflow.identity.api.validation.StrictStringDeserializer;
import com.qflow.identity.api.validation.ValidOrgName;
import tools.jackson.databind.annotation.JsonDeserialize;

public record OrganizerProfileRequest(
        @ValidOrgName @JsonDeserialize(using = StrictStringDeserializer.class) String orgName) {

    @Override
    public String toString() {
        return "OrganizerProfileRequest[orgName=***]";
    }
}
