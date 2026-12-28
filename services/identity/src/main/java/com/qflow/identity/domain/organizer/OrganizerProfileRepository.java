package com.qflow.identity.domain.organizer;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for organizer verification profiles. */
public interface OrganizerProfileRepository {

    Optional<OrganizerProfile> findByUserId(UUID userId);

    /**
     * Inserts or updates a profile. The current transaction must hold the owner's user row lock.
     */
    void save(OrganizerProfile profile);

    /** Returns profiles of accounts that are not DELETED, ordered by userId ascending. */
    List<OrganizerProfile> findByStatus(OrganizerStatus status, long offset, int limit);
}
