package com.qflow.identity.domain.user;

import com.qflow.identity.domain.exception.OrganizerRoleChangeException;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

/** Pure domain model representing an Identity account. */
@Getter
@EqualsAndHashCode(of = "id")
@ToString(of = {"id", "status", "roles"})
public final class User {

    private final UUID id;
    private final Email email;
    private final String passwordHash;
    private final UserStatus status;
    private final Set<Role> roles;
    private final int failedLoginCount;
    private final Instant lockedUntil;
    private final Instant createdAt;
    private final Instant updatedAt;
    private final Instant deletedAt;

    public User(
            UUID id,
            Email email,
            String passwordHash,
            UserStatus status,
            Set<Role> roles,
            int failedLoginCount,
            Instant lockedUntil,
            Instant createdAt,
            Instant updatedAt,
            Instant deletedAt) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.email = Objects.requireNonNull(email, "email must not be null");
        if (passwordHash == null || passwordHash.isBlank()) {
            throw new IllegalArgumentException("passwordHash must not be blank");
        }
        this.passwordHash = passwordHash;
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.roles = Set.copyOf(Objects.requireNonNull(roles, "roles must not be null"));
        if (this.roles.isEmpty()) {
            throw new IllegalArgumentException("User must have at least one role");
        }
        if (failedLoginCount < 0) {
            throw new IllegalArgumentException("failedLoginCount must not be negative");
        }
        this.failedLoginCount = failedLoginCount;
        this.lockedUntil = lockedUntil;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        this.deletedAt = deletedAt;
    }

    public static User register(UUID id, Email email, String passwordHash, Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        return new User(
                id,
                email,
                passwordHash,
                UserStatus.ACTIVE,
                Set.of(Role.ATTENDEE),
                0,
                null,
                now,
                now,
                null);
    }

    public boolean isTemporarilyLocked(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        return lockedUntil != null && now.isBefore(lockedUntil);
    }

    public boolean isActive() {
        return status == UserStatus.ACTIVE;
    }

    public boolean isActiveAdmin() {
        return isActive() && roles.contains(Role.ADMIN);
    }

    public boolean canAuthenticate(Instant now) {
        return isActive() && !isTemporarilyLocked(now);
    }

    public User changeRoles(Set<Role> newRoles, Instant now) {
        Objects.requireNonNull(newRoles, "roles must not be null");
        Objects.requireNonNull(now, "now must not be null");
        Set<Role> targetRoles = Set.copyOf(newRoles);
        if (targetRoles.isEmpty()) {
            throw new IllegalArgumentException("User must have at least one role");
        }
        if (roles.contains(Role.ORGANIZER) != targetRoles.contains(Role.ORGANIZER)) {
            throw new OrganizerRoleChangeException();
        }
        if (roles.equals(targetRoles)) {
            return this;
        }
        return new User(
                id,
                email,
                passwordHash,
                status,
                targetRoles,
                failedLoginCount,
                lockedUntil,
                createdAt,
                now,
                deletedAt);
    }

    public User grantOrganizer(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (roles.contains(Role.ORGANIZER)) {
            return this;
        }
        Set<Role> targetRoles = EnumSet.copyOf(roles);
        targetRoles.add(Role.ORGANIZER);
        return new User(
                id,
                email,
                passwordHash,
                status,
                targetRoles,
                failedLoginCount,
                lockedUntil,
                createdAt,
                now,
                deletedAt);
    }

    public User changeStatus(UserStatus newStatus, Instant now) {
        Objects.requireNonNull(newStatus, "status must not be null");
        Objects.requireNonNull(now, "now must not be null");
        if (newStatus == UserStatus.DELETED) {
            throw new IllegalArgumentException("Status cannot be changed to DELETED");
        }
        if (status == newStatus) {
            return this;
        }
        return new User(
                id,
                email,
                passwordHash,
                newStatus,
                roles,
                failedLoginCount,
                lockedUntil,
                createdAt,
                now,
                deletedAt);
    }

    public User recordFailedLogin(int maxFailedAttempts, Duration lockDuration, Instant now) {
        if (!canAuthenticate(now)) {
            return this;
        }

        int count = lockedUntil == null ? failedLoginCount + 1 : 1;
        Instant newLockedUntil = count >= maxFailedAttempts ? now.plus(lockDuration) : null;
        return withLoginState(count, newLockedUntil, now);
    }

    public User recordSuccessfulLogin(Instant now) {
        if (failedLoginCount == 0 && lockedUntil == null) {
            return this;
        }
        return withLoginState(0, null, now);
    }

    private User withLoginState(int count, Instant newLockedUntil, Instant now) {
        return new User(
                id,
                email,
                passwordHash,
                status,
                roles,
                count,
                newLockedUntil,
                createdAt,
                now,
                deletedAt);
    }
}
