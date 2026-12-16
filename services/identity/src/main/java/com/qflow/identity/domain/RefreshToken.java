package com.qflow.identity.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

public record RefreshToken(
        UUID id,
        UUID userId,
        String tokenHash,
        UUID familyId,
        Instant createdAt,
        Instant expiresAt,
        Instant familyExpiresAt) {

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
                now.plus(familyTtl));
    }

    @Override
    public String toString() {
        return "RefreshToken[id=" + id + ", userId=" + userId + ", familyId=" + familyId + "]";
    }
}
