package com.qflow.identity.application;

import com.qflow.identity.domain.Email;
import com.qflow.identity.domain.InvalidCredentialsException;
import com.qflow.identity.domain.PasswordHasher;
import com.qflow.identity.domain.PasswordPolicy;
import com.qflow.identity.domain.User;
import com.qflow.identity.domain.UserRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class Authenticate {

    private final UserRepository users;
    private final PasswordHasher hasher;
    private final LoginTransactions transactions;
    private final AccessTokenIssuer accessTokens;
    private final String dummyHash;

    public Authenticate(
            UserRepository users,
            PasswordHasher hasher,
            LoginTransactions transactions,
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

        StartedSession session =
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
