package com.qflow.identity.api.user;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

import com.qflow.identity.application.usecase.user.GetCurrentUserUseCase;
import com.qflow.identity.domain.user.User;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final GetCurrentUserUseCase getCurrentUser;

    public UserController(GetCurrentUserUseCase getCurrentUser) {
        this.getCurrentUser = getCurrentUser;
    }

    @GetMapping(path = "/me", produces = APPLICATION_JSON_VALUE)
    public UserResponse me(@AuthenticationPrincipal Jwt jwt) {
        User user = getCurrentUser.get(UUID.fromString(jwt.getSubject()));
        return UserResponse.from(user);
    }
}
