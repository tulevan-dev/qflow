package com.qflow.identity.api.admin;

import com.qflow.identity.domain.user.Role;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.hibernate.validator.constraints.UniqueElements;

public record UpdateRolesRequest(
        @NotEmpty(message = "At least one role is required.")
                @UniqueElements(message = "Roles must not contain duplicates.")
                List<
                                @NotNull(message = "Role must not be null.")
                                @Pattern(
                                        regexp = "ATTENDEE|ORGANIZER|EVENT_STAFF|MODERATOR|ADMIN",
                                        message = "Must be a supported role.")
                                String>
                        roles) {

    Set<Role> toRoleSet() {
        return roles.stream().map(Role::valueOf).collect(Collectors.toUnmodifiableSet());
    }
}
