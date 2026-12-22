package com.qflow.identity.api.auth;

import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import java.util.Set;
import java.util.UUID;

public record RegisterResponse(UUID id, String email, Set<Role> roles) {

    public static RegisterResponse from(User user) {
        return new RegisterResponse(user.getId(), user.getEmail().value(), user.getRoles());
    }
}
