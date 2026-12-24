package com.qflow.identity.application.usecase.admin;

import com.qflow.identity.domain.exception.LastActiveAdminException;
import com.qflow.identity.domain.exception.UserNotFoundException;
import com.qflow.identity.domain.token.RefreshTokenRepository;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import com.qflow.identity.domain.user.UserStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ManageUserTx {

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final Clock clock;

    ManageUserTx(UserRepository users, RefreshTokenRepository refreshTokens, Clock clock) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.clock = clock;
    }

    @Transactional
    CommittedUserChange replaceRoles(UUID userId, Set<Role> roles) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(roles, "roles must not be null");

        users.lockAdminInvariant();
        User before = lockAvailableUser(userId);
        Instant now = clock.instant();
        User after = before.changeRoles(roles, now);
        if (before == after) {
            return new CommittedUserChange(before, after, 0);
        }

        ensureActiveAdminRemains(before, after);
        users.updateAccess(after);
        return new CommittedUserChange(before, after, 0);
    }

    @Transactional
    CommittedUserChange changeStatus(UUID userId, UserStatus status) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(status, "status must not be null");

        users.lockAdminInvariant();
        User before = lockAvailableUser(userId);
        Instant now = clock.instant();
        User after = before.changeStatus(status, now);
        if (before != after) {
            ensureActiveAdminRemains(before, after);
            users.updateAccess(after);
        }

        int revokedSessions =
                status == UserStatus.LOCKED ? refreshTokens.revokeActiveByUser(userId, now) : 0;
        return new CommittedUserChange(before, after, revokedSessions);
    }

    private User lockAvailableUser(UUID userId) {
        return users.findByIdForUpdate(userId)
                .filter(user -> user.getStatus() != UserStatus.DELETED)
                .orElseThrow(UserNotFoundException::new);
    }

    private void ensureActiveAdminRemains(User before, User after) {
        if (before.isActiveAdmin()
                && !after.isActiveAdmin()
                && !users.existsOtherActiveAdmin(before.getId())) {
            throw new LastActiveAdminException();
        }
    }
}
