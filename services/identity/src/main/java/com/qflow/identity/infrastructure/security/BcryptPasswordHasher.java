package com.qflow.identity.infrastructure.security;

import com.qflow.identity.domain.PasswordHasher;
import com.qflow.identity.domain.PasswordPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/** BCrypt adapter implementing {@link PasswordHasher} with the cost set by ADR-013. */
@Component
public class BcryptPasswordHasher implements PasswordHasher {

    private static final int BCRYPT_COST = 12;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(BCRYPT_COST);

    @Override
    public String hash(String rawPassword) {
        PasswordPolicy.validate(rawPassword);
        return encoder.encode(rawPassword);
    }

    @Override
    public boolean matches(String rawPassword, String encodedPassword) {
        if (encodedPassword == null || encodedPassword.isBlank()) {
            return false;
        }
        if (!PasswordPolicy.isValid(rawPassword)) {
            return false;
        }
        return encoder.matches(rawPassword, encodedPassword);
    }
}
