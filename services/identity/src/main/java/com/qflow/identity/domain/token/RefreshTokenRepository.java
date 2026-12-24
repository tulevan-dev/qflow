package com.qflow.identity.domain.token;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Stores refresh tokens. Every method requires an existing transaction. Except for {@link
 * #findOwnerByHash}, callers must first lock the owner with {@link
 * UserRepository#findByIdForUpdate}.
 */
public interface RefreshTokenRepository {

    /** Adds a refresh token in the current transaction. */
    void add(RefreshToken token);

    /** Finds the user to lock before reading or modifying the token. */
    Optional<UUID> findOwnerByHash(String tokenHash);

    /** Reads the current token state once the owner is locked. */
    Optional<RefreshToken> findByHash(String tokenHash);

    /** Revokes the token, or returns {@code false} if it is missing or already revoked. */
    boolean revokeIfActive(UUID id, Instant now);

    /**
     * Links a revoked token to its replacement, and fails if the token does not exist, is not
     * revoked, or already has a replacement.
     */
    void linkReplacement(UUID id, UUID replacedBy);

    /** Revokes the family's tokens that are not yet revoked and returns how many changed. */
    int revokeActiveInFamily(UUID familyId, Instant now);

    /** Revokes all active refresh tokens owned by the user and returns how many changed. */
    int revokeActiveByUser(UUID userId, Instant now);
}
