package com.qflow.identity.application.result;

import com.qflow.identity.domain.organizer.OrganizerProfile;
import java.util.List;
import java.util.Objects;

/** One page of organizer verification profiles. */
public record OrganizerProfilePage(
        List<OrganizerProfile> items, int page, int size, boolean hasNext) {

    public OrganizerProfilePage {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
    }
}
