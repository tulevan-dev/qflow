package com.qflow.identity.application.usecase.auth;

import com.qflow.identity.application.port.AccessTokenIssuer;
import com.qflow.identity.application.port.RefreshTokenGenerator;
import com.qflow.identity.application.result.AuthenticatedSession;
import com.qflow.identity.application.result.IssuedAccessToken;
import com.qflow.identity.domain.exception.InvalidRefreshTokenException;
import com.qflow.identity.domain.token.RefreshTokenPolicy;
import com.qflow.identity.domain.user.User;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class RefreshTokenUseCase {

    private final RefreshTokenGenerator generator;
    private final RefreshTx refreshTx;
    private final AccessTokenIssuer accessTokens;

    public RefreshTokenUseCase(
            RefreshTokenGenerator generator, RefreshTx refreshTx, AccessTokenIssuer accessTokens) {
        this.generator = generator;
        this.refreshTx = refreshTx;
        this.accessTokens = accessTokens;
    }

    public AuthenticatedSession refresh(@Nullable String cookieValue) {
        if (!RefreshTokenPolicy.isWellFormed(cookieValue)) {
            throw new InvalidRefreshTokenException();
        }

        String tokenHash = generator.hash(cookieValue);
        CommittedSession session =
                refreshTx.rotate(tokenHash).orElseThrow(InvalidRefreshTokenException::new);
        User current = session.user();
        IssuedAccessToken accessToken = accessTokens.issue(current.getId(), current.getRoles());
        log.info("Refresh token rotated userId={}", current.getId());
        return new AuthenticatedSession(
                accessToken, session.refreshToken(), session.refreshTokenTtl());
    }
}
