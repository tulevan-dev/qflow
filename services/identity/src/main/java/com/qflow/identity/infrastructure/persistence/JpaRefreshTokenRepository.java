package com.qflow.identity.infrastructure.persistence;

import com.qflow.identity.domain.token.RefreshToken;
import com.qflow.identity.domain.token.RefreshTokenRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JpaRefreshTokenRepository implements RefreshTokenRepository {

    private final EntityManager entityManager;

    public JpaRefreshTokenRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(RefreshToken token) {
        Objects.requireNonNull(token, "token must not be null");
        entityManager.persist(RefreshTokenEntity.from(token));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> findOwnerByHash(String tokenHash) {
        Objects.requireNonNull(tokenHash, "tokenHash must not be null");
        // Return scalar userId so Hibernate does not cache the token entity before locking the
        // user.
        return Optional.ofNullable(
                entityManager
                        .createQuery(
                                "select t.userId from RefreshTokenEntity t where t.tokenHash = :hash",
                                UUID.class)
                        .setParameter("hash", tokenHash)
                        .getSingleResultOrNull());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<RefreshToken> findByHash(String tokenHash) {
        Objects.requireNonNull(tokenHash, "tokenHash must not be null");
        // Project directly into the domain record so bulk updates in the same transaction never
        // collide with a cached entity in the persistence context.
        return Optional.ofNullable(
                entityManager
                        .createQuery(
                                "select new com.qflow.identity.domain.token.RefreshToken("
                                        + "t.id, t.userId, t.tokenHash, t.familyId, "
                                        + "t.createdAt, t.expiresAt, t.familyExpiresAt, "
                                        + "t.revokedAt, t.replacedBy) "
                                        + "from RefreshTokenEntity t where t.tokenHash = :hash",
                                RefreshToken.class)
                        .setParameter("hash", tokenHash)
                        .getSingleResultOrNull());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean revokeIfActive(UUID id, Instant now) {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(now, "now must not be null");
        int updated =
                entityManager
                        .createQuery(
                                "update RefreshTokenEntity t set t.revokedAt = :now "
                                        + "where t.id = :id and t.revokedAt is null")
                        .setParameter("now", now)
                        .setParameter("id", id)
                        .executeUpdate();
        return updated == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void linkReplacement(UUID id, UUID replacedBy) {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(replacedBy, "replacedBy must not be null");
        entityManager.flush();
        int updated =
                entityManager
                        .createQuery(
                                "update RefreshTokenEntity t set t.replacedBy = :replacedBy "
                                        + "where t.id = :id and t.revokedAt is not null "
                                        + "and t.replacedBy is null")
                        .setParameter("replacedBy", replacedBy)
                        .setParameter("id", id)
                        .executeUpdate();
        if (updated != 1) {
            // Without this link, reuse of the rotated token would not revoke its family.
            throw new IllegalStateException("Refresh token cannot be linked id=" + id);
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int revokeActiveInFamily(UUID familyId, Instant now) {
        Objects.requireNonNull(familyId, "familyId must not be null");
        Objects.requireNonNull(now, "now must not be null");
        return entityManager
                .createQuery(
                        "update RefreshTokenEntity t set t.revokedAt = :now "
                                + "where t.familyId = :familyId and t.revokedAt is null")
                .setParameter("now", now)
                .setParameter("familyId", familyId)
                .executeUpdate();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int revokeActiveByUser(UUID userId, Instant now) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(now, "now must not be null");
        return entityManager
                .createQuery(
                        "update RefreshTokenEntity t set t.revokedAt = :now "
                                + "where t.userId = :userId and t.revokedAt is null")
                .setParameter("now", now)
                .setParameter("userId", userId)
                .executeUpdate();
    }
}
