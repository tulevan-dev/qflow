package com.qflow.identity.api.admin;

import com.qflow.identity.api.organizer.OrganizerProfileResponse;
import com.qflow.identity.application.result.OrganizerProfilePage;
import java.util.List;

public record OrganizerProfilePageResponse(
        List<OrganizerProfileResponse> items, int page, int size, boolean hasNext) {

    static OrganizerProfilePageResponse from(OrganizerProfilePage page) {
        List<OrganizerProfileResponse> items =
                page.items().stream().map(OrganizerProfileResponse::from).toList();
        return new OrganizerProfilePageResponse(items, page.page(), page.size(), page.hasNext());
    }
}
