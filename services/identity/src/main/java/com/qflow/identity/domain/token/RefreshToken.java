package com.qflow.identity.domain.token;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record RefreshToken(
        UUID id,
        UUID userId,
        String tokenHash,
        UUID familyId,
        Instant createdAt,
        Instant expiresAt,
        Instant familyExpiresAt,
        Instant revokedAt,
        UUID replacedBy) {

    public static RefreshToken startFamily(
            UUID userId, String tokenHash, Instant now, Duration ttl, Duration familyTtl) {
        Duration effectiveTtl = ttl.compareTo(familyTtl) <= 0 ? ttl : familyTtl;
        return new RefreshToken(
                UUID.randomUUID(),
                userId,
                tokenHash,
                UUID.randomUUID(),
                now,
                now.plus(effectiveTtl),
                now.plus(familyTtl),
                null,
                null);
    }

    public RefreshTokenState state(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (!now.isBefore(expiresAt)) {
            return RefreshTokenState.EXPIRED;
        }
        if (replacedBy != null) {
            return RefreshTokenState.ROTATED;
        }
        if (revokedAt != null) {
            return RefreshTokenState.REVOKED;
        }
        return RefreshTokenState.ACTIVE;
    }

    public RefreshToken next(String tokenHash, Instant now, Duration ttl) {
        Objects.requireNonNull(tokenHash, "tokenHash must not be null");
        Objects.requireNonNull(now, "now must not be null");
        Objects.requireNonNull(ttl, "ttl must not be null");
        if (!ttl.isPositive()) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        if (!now.isBefore(familyExpiresAt)) {
            throw new IllegalStateException("Refresh token family has expired");
        }
        Instant candidateExpiry = now.plus(ttl);
        Instant nextExpiry =
                candidateExpiry.isBefore(familyExpiresAt) ? candidateExpiry : familyExpiresAt;
        return new RefreshToken(
                UUID.randomUUID(),
                userId,
                tokenHash,
                familyId,
                now,
                nextExpiry,
                familyExpiresAt,
                null,
                null);
    }

    @Override
    public String toString() {
        return "RefreshToken[id=" + id + ", userId=" + userId + ", familyId=" + familyId + "]";
    }
}
