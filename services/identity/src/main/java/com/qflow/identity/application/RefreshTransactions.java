package com.qflow.identity.application;

import com.qflow.identity.config.AuthProperties;
import com.qflow.identity.domain.RefreshToken;
import com.qflow.identity.domain.RefreshTokenRepository;
import com.qflow.identity.domain.User;
import com.qflow.identity.domain.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Slf4j
public class RefreshTransactions {

    private final RefreshTokenRepository refreshTokens;
    private final UserRepository users;
    private final RefreshTokenGenerator generator;
    private final AuthProperties properties;
    private final Clock clock;

    public RefreshTransactions(
            RefreshTokenRepository refreshTokens,
            UserRepository users,
            RefreshTokenGenerator generator,
            AuthProperties properties,
            Clock clock) {
        this.refreshTokens = refreshTokens;
        this.users = users;
        this.generator = generator;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public Optional<StartedSession> rotate(String tokenHash) {
        Objects.requireNonNull(tokenHash, "tokenHash must not be null");
        Optional<UUID> ownerId = refreshTokens.findOwnerByHash(tokenHash);
        if (ownerId.isEmpty()) {
            return Optional.empty();
        }

        Optional<User> account = users.findByIdForUpdate(ownerId.get());
        if (account.isEmpty()) {
            return Optional.empty();
        }

        Instant now = clock.instant();
        Optional<RefreshToken> found = refreshTokens.findByHash(tokenHash);
        if (found.isEmpty()) {
            return Optional.empty();
        }

        RefreshToken token = found.get();
        return switch (token.state(now)) {
            case EXPIRED, REVOKED -> Optional.empty();
            case ROTATED -> {
                revokeFamily(token, now);
                yield Optional.empty();
            }
            case ACTIVE -> rotateActive(account.get(), token, now);
        };
    }

    private Optional<StartedSession> rotateActive(User user, RefreshToken token, Instant now) {
        if (!user.isActive()) {
            return Optional.empty();
        }
        if (!refreshTokens.revokeIfActive(token.id(), now)) {
            revokeFamily(token, now);
            return Optional.empty();
        }

        GeneratedRefreshToken generated = generator.generate();
        RefreshToken next = token.next(generated.hash(), now, properties.refreshToken().ttl());
        refreshTokens.add(next);
        refreshTokens.linkReplacement(token.id(), next.id());
        return Optional.of(
                new StartedSession(
                        user, generated.value(), Duration.between(now, next.expiresAt())));
    }

    private void revokeFamily(RefreshToken token, Instant now) {
        int revoked = refreshTokens.revokeActiveInFamily(token.familyId(), now);
        log.warn(
                "Refresh token reuse detected userId={} familyId={} revoked={}",
                token.userId(),
                token.familyId(),
                revoked);
    }
}
