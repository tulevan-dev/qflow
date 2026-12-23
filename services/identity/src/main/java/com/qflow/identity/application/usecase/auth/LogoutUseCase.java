package com.qflow.identity.application.usecase.auth;

import com.qflow.identity.application.port.RefreshTokenGenerator;
import com.qflow.identity.domain.token.RefreshTokenPolicy;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class LogoutUseCase {

    private final RefreshTokenGenerator generator;
    private final LogoutTx logoutTx;

    public LogoutUseCase(RefreshTokenGenerator generator, LogoutTx logoutTx) {
        this.generator = generator;
        this.logoutTx = logoutTx;
    }

    public void logout(@Nullable String cookieValue) {
        if (!RefreshTokenPolicy.isWellFormed(cookieValue)) {
            return;
        }

        String tokenHash = generator.hash(cookieValue);
        logoutTx.revokeFamily(tokenHash)
                .ifPresent(userId -> log.info("User logged out userId={}", userId));
    }
}
