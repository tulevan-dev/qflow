package com.qflow.identity.api.admin;

import com.qflow.identity.domain.user.UserStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record UpdateStatusRequest(
        @NotNull(message = "Status is required.")
                @Pattern(regexp = "ACTIVE|LOCKED", message = "Status must be ACTIVE or LOCKED.")
                String status) {

    UserStatus toUserStatus() {
        return UserStatus.valueOf(status);
    }
}
