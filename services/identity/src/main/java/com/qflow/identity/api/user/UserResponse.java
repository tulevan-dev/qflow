package com.qflow.identity.api.user;

import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import java.util.List;
import java.util.UUID;

public record UserResponse(UUID id, String email, List<String> roles, String status) {

    public static UserResponse from(User user) {
        List<String> roles = user.getRoles().stream().map(Role::name).sorted().toList();
        return new UserResponse(
                user.getId(), user.getEmail().value(), roles, user.getStatus().name());
    }
}
