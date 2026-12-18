package com.qflow.identity.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository {

    /** Adds a refresh token in the current transaction. */
    void add(RefreshToken token);

    Optional<UUID> findOwnerByHash(String tokenHash);

    Optional<RefreshToken> findByHash(String tokenHash);

    boolean revokeIfActive(UUID id, Instant now);

    void linkReplacement(UUID id, UUID replacedBy);

    int revokeActiveInFamily(UUID familyId, Instant now);
}
