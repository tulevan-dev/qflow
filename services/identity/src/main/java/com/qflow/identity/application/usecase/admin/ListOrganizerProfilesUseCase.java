package com.qflow.identity.application.usecase.admin;

import com.qflow.identity.application.result.OrganizerProfilePage;
import com.qflow.identity.domain.organizer.OrganizerProfile;
import com.qflow.identity.domain.organizer.OrganizerProfileRepository;
import com.qflow.identity.domain.organizer.OrganizerStatus;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;

@Service
public class ListOrganizerProfilesUseCase {

    private final OrganizerProfileRepository profiles;

    public ListOrganizerProfilesUseCase(OrganizerProfileRepository profiles) {
        this.profiles = profiles;
    }

    public OrganizerProfilePage list(OrganizerStatus status, int page, int size) {
        Objects.requireNonNull(status, "status must not be null");
        if (page < 0) {
            throw new IllegalArgumentException("page must not be negative");
        }
        if (size <= 0) {
            throw new IllegalArgumentException("size must be positive");
        }
        long offset = (long) page * size;
        List<OrganizerProfile> rows = profiles.findByStatus(status, offset, size + 1);
        boolean hasNext = rows.size() > size;
        List<OrganizerProfile> items = hasNext ? rows.subList(0, size) : rows;
        return new OrganizerProfilePage(items, page, size, hasNext);
    }
}
