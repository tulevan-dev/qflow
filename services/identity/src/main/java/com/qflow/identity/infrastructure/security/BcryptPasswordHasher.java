package com.qflow.identity.infrastructure.security;

import com.qflow.identity.domain.PasswordHasher;
import com.qflow.identity.domain.PasswordPolicy;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/** BCrypt adapter implementing {@link PasswordHasher} with cost >= 12. */
@Component
public class BcryptPasswordHasher implements PasswordHasher {

    public static final int MIN_BCRYPT_COST = 12;
    public static final int MAX_BCRYPT_COST = 31;

    private final BCryptPasswordEncoder encoder;
    @Getter private final int cost;

    public BcryptPasswordHasher(@Value("${qflow.identity.password.bcrypt-cost:12}") int cost) {
        if (cost < MIN_BCRYPT_COST || cost > MAX_BCRYPT_COST) {
            throw new IllegalArgumentException(
                    "BCrypt cost must be between " + MIN_BCRYPT_COST + " and " + MAX_BCRYPT_COST);
        }
        this.cost = cost;
        this.encoder = new BCryptPasswordEncoder(cost);
    }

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
