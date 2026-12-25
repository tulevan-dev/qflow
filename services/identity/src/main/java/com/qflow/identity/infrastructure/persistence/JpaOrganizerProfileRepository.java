package com.qflow.identity.infrastructure.persistence;

import com.qflow.identity.domain.organizer.OrganizerProfile;
import com.qflow.identity.domain.organizer.OrganizerProfileRepository;
import com.qflow.identity.domain.organizer.OrganizerStatus;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JpaOrganizerProfileRepository implements OrganizerProfileRepository {

    private final EntityManager entityManager;

    public JpaOrganizerProfileRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OrganizerProfile> findByUserId(UUID userId) {
        Objects.requireNonNull(userId, "userId must not be null");
        return Optional.ofNullable(entityManager.find(OrganizerProfileEntity.class, userId))
                .map(OrganizerProfileEntity::toDomain);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void save(OrganizerProfile profile) {
        Objects.requireNonNull(profile, "profile must not be null");
        OrganizerProfileEntity existing =
                entityManager.find(OrganizerProfileEntity.class, profile.getUserId());
        if (existing == null) {
            entityManager.persist(OrganizerProfileEntity.from(profile));
        } else {
            existing.apply(profile);
        }
    }

    @Override
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public List<OrganizerProfile> findByStatus(OrganizerStatus status, long offset, int limit) {
        Objects.requireNonNull(status, "status must not be null");
        if (offset < 0) {
            throw new IllegalArgumentException("offset must not be negative");
        }
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<OrganizerProfileEntity> rows =
                entityManager
                        .createNativeQuery(
                                """
                                SELECT p.*
                                FROM organizer_profiles p
                                JOIN users u ON u.id = p.user_id
                                WHERE p.status = :status AND u.status <> 'DELETED'
                                ORDER BY p.user_id
                                LIMIT :limit OFFSET :offset
                                """,
                                OrganizerProfileEntity.class)
                        .setParameter("status", status.name())
                        .setParameter("limit", limit)
                        .setParameter("offset", offset)
                        .getResultList();
        return rows.stream().map(OrganizerProfileEntity::toDomain).toList();
    }
}
