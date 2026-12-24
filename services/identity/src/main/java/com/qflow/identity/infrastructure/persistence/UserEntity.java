package com.qflow.identity.infrastructure.persistence;

import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserStatus;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.hibernate.annotations.DynamicUpdate;

@Entity
@Table(name = "users")
@DynamicUpdate
public class UserEntity {

    @Id private UUID id;

    @Column(nullable = false, length = Email.MAX_LENGTH)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private UserStatus status;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "user_roles", joinColumns = @JoinColumn(name = "user_id"))
    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 16)
    private Set<Role> roles;

    @Column(name = "failed_login_count", nullable = false)
    private int failedLoginCount;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected UserEntity() {}

    static UserEntity from(User user) {
        UserEntity entity = new UserEntity();
        entity.id = user.getId();
        entity.email = user.getEmail().value();
        entity.passwordHash = user.getPasswordHash();
        entity.status = user.getStatus();
        entity.roles = new HashSet<>(user.getRoles());
        entity.createdAt = user.getCreatedAt();
        entity.deletedAt = user.getDeletedAt();
        entity.applyLoginState(user);
        return entity;
    }

    void applyLoginState(User user) {
        failedLoginCount = user.getFailedLoginCount();
        lockedUntil = user.getLockedUntil();
        updatedAt = user.getUpdatedAt();
    }

    void applyAccess(User user) {
        status = user.getStatus();
        roles.retainAll(user.getRoles());
        roles.addAll(user.getRoles());
        updatedAt = user.getUpdatedAt();
    }

    User toDomain() {
        return new User(
                id,
                Email.of(email),
                passwordHash,
                status,
                roles,
                failedLoginCount,
                lockedUntil,
                createdAt,
                updatedAt,
                deletedAt);
    }
}
