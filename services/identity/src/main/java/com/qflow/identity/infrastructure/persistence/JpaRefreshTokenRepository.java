package com.qflow.identity.infrastructure.persistence;

import com.qflow.identity.domain.RefreshToken;
import com.qflow.identity.domain.RefreshTokenRepository;
import jakarta.persistence.EntityManager;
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
}
