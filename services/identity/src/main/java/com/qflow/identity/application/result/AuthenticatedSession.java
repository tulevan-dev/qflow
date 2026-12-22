package com.qflow.identity.application.result;

import java.time.Duration;

public record AuthenticatedSession(
        IssuedAccessToken accessToken, String refreshToken, Duration refreshTokenTtl) {

    @Override
    public String toString() {
        return "AuthenticatedSession[REDACTED]";
    }
}
