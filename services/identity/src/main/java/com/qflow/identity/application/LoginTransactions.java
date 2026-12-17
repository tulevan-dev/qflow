package com.qflow.identity.application;

import com.qflow.identity.config.AuthProperties;
import com.qflow.identity.domain.RefreshToken;
import com.qflow.identity.domain.RefreshTokenRepository;
import com.qflow.identity.domain.User;
import com.qflow.identity.domain.UserRepository;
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
public class LoginTransactions {

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final RefreshTokenGenerator generator;
    private final AuthProperties properties;
    private final Clock clock;

    public LoginTransactions(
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
    public void recordFailedLogin(UUID userId) {
        Optional<User> account = users.findByIdForUpdate(userId);
        if (account.isEmpty()) {
            return;
        }

        User user = account.get();
        Instant now = clock.instant();
        AuthProperties.Login policy = properties.login();
        User updated =
                user.recordFailedLogin(policy.maxFailedAttempts(), policy.lockDuration(), now);
        if (updated != user) {
            users.updateLoginState(updated);
            if (updated.isTemporarilyLocked(now)) {
                log.warn("Login temporarily locked id={}", userId);
            }
        }
    }

    @Transactional
    public Optional<StartedSession> startSession(UUID userId) {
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
                new StartedSession(
                        updated, generated.value(), Duration.between(now, token.expiresAt())));
    }
}
