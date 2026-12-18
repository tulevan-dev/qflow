package com.qflow.identity.infrastructure.persistence;

import com.qflow.identity.domain.RefreshToken;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "refresh_tokens")
public class RefreshTokenEntity {

    @Id private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Column(name = "family_id", nullable = false)
    private UUID familyId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "family_expires_at", nullable = false)
    private Instant familyExpiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "replaced_by")
    private UUID replacedBy;

    protected RefreshTokenEntity() {}

    static RefreshTokenEntity from(RefreshToken token) {
        RefreshTokenEntity entity = new RefreshTokenEntity();
        entity.id = token.id();
        entity.userId = token.userId();
        entity.tokenHash = token.tokenHash();
        entity.familyId = token.familyId();
        entity.createdAt = token.createdAt();
        entity.expiresAt = token.expiresAt();
        entity.familyExpiresAt = token.familyExpiresAt();
        entity.revokedAt = token.revokedAt();
        entity.replacedBy = token.replacedBy();
        return entity;
    }

    RefreshToken toDomain() {
        return new RefreshToken(
                id,
                userId,
                tokenHash,
                familyId,
                createdAt,
                expiresAt,
                familyExpiresAt,
                revokedAt,
                replacedBy);
    }
}
