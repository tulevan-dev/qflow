package com.qflow.identity.application.usecase.auth;

import com.qflow.identity.application.port.AccessTokenIssuer;
import com.qflow.identity.application.port.PasswordHasher;
import com.qflow.identity.application.result.AuthenticatedSession;
import com.qflow.identity.application.result.IssuedAccessToken;
import com.qflow.identity.domain.exception.InvalidCredentialsException;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.PasswordPolicy;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class LoginUseCase {

    private final UserRepository users;
    private final PasswordHasher hasher;
    private final LoginTx transactions;
    private final AccessTokenIssuer accessTokens;
    private final String dummyHash;

    public LoginUseCase(
            UserRepository users,
            PasswordHasher hasher,
            LoginTx transactions,
            AccessTokenIssuer accessTokens) {
        this.users = users;
        this.hasher = hasher;
        this.transactions = transactions;
        this.accessTokens = accessTokens;
        this.dummyHash = hasher.hash(UUID.randomUUID().toString());
    }

    public AuthenticatedSession login(String rawEmail, String rawPassword) {
        Email email = Email.of(rawEmail);
        PasswordPolicy.validate(rawPassword);
        Optional<User> account = users.findByEmail(email);
        String hash = account.map(User::getPasswordHash).orElse(dummyHash);
        boolean matches = hasher.matches(rawPassword, hash);
        User user = account.orElseThrow(InvalidCredentialsException::new);

        if (!matches) {
            transactions.recordFailedLogin(user.getId());
            throw new InvalidCredentialsException();
        }

        CommittedSession session =
                transactions
                        .startSession(user.getId())
                        .orElseThrow(InvalidCredentialsException::new);
        User current = session.user();
        IssuedAccessToken accessToken = accessTokens.issue(current.getId(), current.getRoles());
        log.info("User logged in id={}", current.getId());
        return new AuthenticatedSession(
                accessToken, session.refreshToken(), session.refreshTokenTtl());
    }
}
