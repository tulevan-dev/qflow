package com.qflow.identity.application;

import com.qflow.identity.domain.Email;
import com.qflow.identity.domain.PasswordHasher;
import com.qflow.identity.domain.User;
import com.qflow.identity.domain.UserRepository;
import java.time.Clock;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class RegisterUser {

    private final UserRepository userRepository;
    private final PasswordHasher passwordHasher;
    private final Clock clock;

    public RegisterUser(UserRepository userRepository, PasswordHasher passwordHasher, Clock clock) {
        this.userRepository = userRepository;
        this.passwordHasher = passwordHasher;
        this.clock = clock;
    }

    public User register(String rawEmail, String rawPassword) {
        Email email = Email.of(rawEmail);
        String passwordHash = passwordHasher.hash(rawPassword);
        User user = User.register(UUID.randomUUID(), email, passwordHash, clock.instant());

        userRepository.add(user);
        log.info("User registered id={}", user.getId());
        return user;
    }
}
