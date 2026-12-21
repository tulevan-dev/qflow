package com.qflow.identity.application;

import com.qflow.identity.domain.InvalidRefreshTokenException;
import com.qflow.identity.domain.User;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class RefreshSession {

    private static final Pattern TOKEN_PATTERN = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final RefreshTokenGenerator generator;
    private final RefreshTransactions transactions;
    private final AccessTokenIssuer accessTokens;

    public RefreshSession(
            RefreshTokenGenerator generator,
            RefreshTransactions transactions,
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
        StartedSession session =
                transactions.rotate(tokenHash).orElseThrow(InvalidRefreshTokenException::new);
        User current = session.user();
        IssuedAccessToken accessToken = accessTokens.issue(current.getId(), current.getRoles());
        log.info("Refresh token rotated userId={}", current.getId());
        return new AuthenticatedSession(
                accessToken, session.refreshToken(), session.refreshTokenTtl());
    }
}
