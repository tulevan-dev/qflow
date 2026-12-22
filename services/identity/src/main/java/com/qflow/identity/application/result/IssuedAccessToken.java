package com.qflow.identity.application.result;

import java.time.Instant;
import java.util.UUID;

public record IssuedAccessToken(
        String token,
        String keyId,
        UUID tokenId,
        Instant issuedAt,
        Instant expiresAt,
        long expiresInSeconds) {

    @Override
    public String toString() {
        return "IssuedAccessToken[token=[REDACTED]]";
    }
}
