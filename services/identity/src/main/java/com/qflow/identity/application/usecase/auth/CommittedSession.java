package com.qflow.identity.application.usecase.auth;

import com.qflow.identity.domain.user.User;
import java.time.Duration;

record CommittedSession(User user, String refreshToken, Duration refreshTokenTtl) {

    @Override
    public String toString() {
        return "CommittedSession[REDACTED]";
    }
}
