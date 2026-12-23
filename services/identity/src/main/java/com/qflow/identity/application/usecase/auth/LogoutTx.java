package com.qflow.identity.application.usecase.auth;

import com.qflow.identity.domain.token.RefreshToken;
import com.qflow.identity.domain.token.RefreshTokenRepository;
import com.qflow.identity.domain.token.RefreshTokenState;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class LogoutTx {

    private final RefreshTokenRepository refreshTokens;
    private final UserRepository users;
    private final Clock clock;

    LogoutTx(RefreshTokenRepository refreshTokens, UserRepository users, Clock clock) {
        this.refreshTokens = refreshTokens;
        this.users = users;
        this.clock = clock;
    }

    @Transactional
    Optional<UUID> revokeFamily(String tokenHash) {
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
        if (token.state(now) == RefreshTokenState.EXPIRED) {
            return Optional.empty();
        }

        int revoked = refreshTokens.revokeActiveInFamily(token.familyId(), now);
        return revoked > 0 ? Optional.of(token.userId()) : Optional.empty();
    }
}
