package com.qflow.identity.application;

import com.qflow.identity.domain.User;
import java.time.Duration;

public record StartedSession(User user, String refreshToken, Duration refreshTokenTtl) {

    @Override
    public String toString() {
        return "StartedSession[REDACTED]";
    }
}
