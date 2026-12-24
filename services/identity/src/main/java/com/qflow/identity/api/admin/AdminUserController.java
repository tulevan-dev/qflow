package com.qflow.identity.api.admin;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

import com.qflow.identity.api.user.UserResponse;
import com.qflow.identity.application.usecase.admin.ChangeUserStatusUseCase;
import com.qflow.identity.application.usecase.admin.ReplaceUserRolesUseCase;
import com.qflow.identity.domain.user.User;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/users")
@PreAuthorize("hasRole('ADMIN')")
public class AdminUserController {

    private final ReplaceUserRolesUseCase replaceUserRoles;
    private final ChangeUserStatusUseCase changeUserStatus;

    public AdminUserController(
            ReplaceUserRolesUseCase replaceUserRoles, ChangeUserStatusUseCase changeUserStatus) {
        this.replaceUserRoles = replaceUserRoles;
        this.changeUserStatus = changeUserStatus;
    }

    @PutMapping(
            path = "/{userId}/roles",
            consumes = APPLICATION_JSON_VALUE,
            produces = APPLICATION_JSON_VALUE)
    public UserResponse replaceRoles(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID userId,
            @Valid @RequestBody UpdateRolesRequest request) {
        User updated =
                replaceUserRoles.replace(
                        UUID.fromString(jwt.getSubject()), userId, request.toRoleSet());
        return UserResponse.from(updated);
    }

    @PatchMapping(
            path = "/{userId}/status",
            consumes = APPLICATION_JSON_VALUE,
            produces = APPLICATION_JSON_VALUE)
    public UserResponse changeStatus(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID userId,
            @Valid @RequestBody UpdateStatusRequest request) {
        User updated =
                changeUserStatus.change(
                        UUID.fromString(jwt.getSubject()), userId, request.toUserStatus());
        return UserResponse.from(updated);
    }
}
