package com.qflow.identity.application.usecase.user;

import com.qflow.identity.domain.exception.AccountUnavailableException;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import com.qflow.identity.domain.user.UserStatus;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class GetCurrentUserUseCase {

    private final UserRepository userRepository;

    public GetCurrentUserUseCase(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    public User get(UUID userId) {
        Objects.requireNonNull(userId, "userId must not be null");
        return userRepository
                .findById(userId)
                .filter(user -> user.getStatus() != UserStatus.DELETED)
                .orElseThrow(AccountUnavailableException::new);
    }
}
