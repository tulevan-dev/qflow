package com.qflow.identity.application.usecase.auth;

import com.qflow.identity.application.port.PasswordHasher;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import java.time.Clock;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class RegisterUserUseCase {

    private final UserRepository userRepository;
    private final PasswordHasher passwordHasher;
    private final Clock clock;

    public RegisterUserUseCase(
            UserRepository userRepository, PasswordHasher passwordHasher, Clock clock) {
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
