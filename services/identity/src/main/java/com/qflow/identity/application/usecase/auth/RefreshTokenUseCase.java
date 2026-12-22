package com.qflow.identity.application.usecase.auth;

import com.qflow.identity.application.port.AccessTokenIssuer;
import com.qflow.identity.application.port.RefreshTokenGenerator;
import com.qflow.identity.application.result.AuthenticatedSession;
import com.qflow.identity.application.result.IssuedAccessToken;
import com.qflow.identity.domain.exception.InvalidRefreshTokenException;
import com.qflow.identity.domain.user.User;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class RefreshTokenUseCase {

    private static final Pattern TOKEN_PATTERN = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final RefreshTokenGenerator generator;
    private final RefreshTx transactions;
    private final AccessTokenIssuer accessTokens;

    public RefreshTokenUseCase(
            RefreshTokenGenerator generator,
            RefreshTx transactions,
            AccessTokenIssuer accessTokens) {
        this.generator = generator;
        this.transactions = transactions;
        this.accessTokens = accessTokens;
    }

    public AuthenticatedSession refresh(@Nullable String cookieValue) {
        if (cookieValue == null || !TOKEN_PATTERN.matcher(cookieValue).matches()) {
            throw new InvalidRefreshTokenException();
        }

        String tokenHash = generator.hash(cookieValue);
        CommittedSession session =
                transactions.rotate(tokenHash).orElseThrow(InvalidRefreshTokenException::new);
        User current = session.user();
        IssuedAccessToken accessToken = accessTokens.issue(current.getId(), current.getRoles());
        log.info("Refresh token rotated userId={}", current.getId());
        return new AuthenticatedSession(
                accessToken, session.refreshToken(), session.refreshTokenTtl());
    }
}
