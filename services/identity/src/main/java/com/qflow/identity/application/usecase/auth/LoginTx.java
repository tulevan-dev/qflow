package com.qflow.identity.application.usecase.auth;

import com.qflow.identity.application.port.RefreshTokenGenerator;
import com.qflow.identity.application.result.GeneratedRefreshToken;
import com.qflow.identity.config.AuthProperties;
import com.qflow.identity.domain.token.RefreshToken;
import com.qflow.identity.domain.token.RefreshTokenRepository;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Slf4j
class LoginTx {

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final RefreshTokenGenerator generator;
    private final AuthProperties properties;
    private final Clock clock;

    LoginTx(
            UserRepository users,
            RefreshTokenRepository refreshTokens,
            RefreshTokenGenerator generator,
            AuthProperties properties,
            Clock clock) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.generator = generator;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    void recordFailedLogin(UUID userId) {
        Optional<User> account = users.findByIdForUpdate(userId);
        if (account.isEmpty()) {
            return;
        }

        User user = account.get();
        Instant now = clock.instant();
        AuthProperties.Login policy = properties.login();
        User updated =
                user.recordFailedLogin(policy.maxFailedAttempts(), policy.lockDuration(), now);
        // User.equals compares by id only; reference inequality detects a login state change.
        if (updated != user) {
            users.updateLoginState(updated);
            if (updated.isTemporarilyLocked(now)) {
                log.warn("Login temporarily locked id={}", userId);
            }
        }
    }

    @Transactional
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    Optional<CommittedSession> startSession(UUID userId) {
        Optional<User> account = users.findByIdForUpdate(userId);
        if (account.isEmpty()) {
            return Optional.empty();
        }

        User user = account.get();
        Instant now = clock.instant();
        if (!user.canAuthenticate(now)) {
            return Optional.empty();
        }

        User updated = user.recordSuccessfulLogin(now);
        // User.equals compares by id only; reference inequality detects a login state change.
        if (updated != user) {
            users.updateLoginState(updated);
        }
        GeneratedRefreshToken generated = generator.generate();
        AuthProperties.RefreshToken policy = properties.refreshToken();
        RefreshToken token =
                RefreshToken.startFamily(
                        userId, generated.hash(), now, policy.ttl(), policy.familyTtl());
        refreshTokens.add(token);
        return Optional.of(
                new CommittedSession(
                        updated, generated.value(), Duration.between(now, token.expiresAt())));
    }
}
