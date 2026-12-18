package com.qflow.identity.infrastructure.persistence;

import com.qflow.identity.domain.RefreshToken;
import com.qflow.identity.domain.RefreshTokenRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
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
        entityManager.persist(RefreshTokenEntity.from(token));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> findOwnerByHash(String tokenHash) {
        // Return scalar userId so Hibernate does not cache the token entity before locking the
        // user.
        return entityManager
                .createQuery(
                        "select t.userId from RefreshTokenEntity t where t.tokenHash = :hash",
                        UUID.class)
                .setParameter("hash", tokenHash)
                .getResultStream()
                .findFirst();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<RefreshToken> findByHash(String tokenHash) {
        return entityManager
                .createQuery(
                        "select t from RefreshTokenEntity t where t.tokenHash = :hash",
                        RefreshTokenEntity.class)
                .setParameter("hash", tokenHash)
                .getResultStream()
                .findFirst()
                .map(RefreshTokenEntity::toDomain);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean revokeIfActive(UUID id, Instant now) {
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
        entityManager.flush();
        entityManager
                .createQuery(
                        "update RefreshTokenEntity t set t.replacedBy = :replacedBy where t.id = :id")
                .setParameter("replacedBy", replacedBy)
                .setParameter("id", id)
                .executeUpdate();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int revokeActiveInFamily(UUID familyId, Instant now) {
        return entityManager
                .createQuery(
                        "update RefreshTokenEntity t set t.revokedAt = :now "
                                + "where t.familyId = :familyId and t.revokedAt is null")
                .setParameter("now", now)
                .setParameter("familyId", familyId)
                .executeUpdate();
    }
}
