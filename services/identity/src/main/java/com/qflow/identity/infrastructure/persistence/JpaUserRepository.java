package com.qflow.identity.infrastructure.persistence;

import com.qflow.identity.domain.exception.EmailAlreadyRegisteredException;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import jakarta.persistence.EntityManager;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JpaUserRepository implements UserRepository {

    private static final String EMAIL_UNIQUE_INDEX = "ux_users_email_lower";
    private static final long ADMIN_INVARIANT_LOCK = 1_009_001L;

    private final EntityManager entityManager;

    public JpaUserRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    @Transactional
    public void add(User user) {
        try {
            entityManager.persist(UserEntity.from(user));
            entityManager.flush();
        } catch (ConstraintViolationException ex) {
            if (violatesUniqueEmailIndex(ex)) {
                throw new EmailAlreadyRegisteredException();
            }
            throw ex;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<User> findByEmail(Email email) {
        UserEntity entity =
                entityManager
                        .createQuery(
                                "select u from UserEntity u where lower(u.email) = :email",
                                UserEntity.class)
                        .setParameter("email", email.value())
                        .getSingleResultOrNull();
        return Optional.ofNullable(entity).map(UserEntity::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<User> findById(UUID id) {
        return Optional.ofNullable(entityManager.find(UserEntity.class, id))
                .map(UserEntity::toDomain);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<User> findByIdForUpdate(UUID id) {
        var lockedRows =
                entityManager
                        .createNativeQuery(
                                "SELECT id FROM users WHERE id = :id FOR UPDATE", UUID.class)
                        .setParameter("id", id)
                        .getResultList();
        if (lockedRows.isEmpty()) {
            return Optional.empty();
        }

        // Read the user and roles in a fresh READ COMMITTED snapshot after acquiring the lock.
        return Optional.of(entityManager.find(UserEntity.class, id).toDomain());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void updateLoginState(User user) {
        entityManager.getReference(UserEntity.class, user.getId()).applyLoginState(user);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockAdminInvariant() {
        entityManager
                .createNativeQuery("SELECT 1 FROM pg_advisory_xact_lock(:key)")
                .setParameter("key", ADMIN_INVARIANT_LOCK)
                .getSingleResult();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean existsOtherActiveAdmin(UUID userId) {
        Objects.requireNonNull(userId, "userId must not be null");
        return Boolean.TRUE.equals(
                entityManager
                        .createNativeQuery(
                                """
                                SELECT EXISTS (
                                    SELECT 1
                                    FROM users u
                                    JOIN user_roles r ON r.user_id = u.id
                                    WHERE u.id <> :userId
                                      AND u.status = 'ACTIVE'
                                      AND r.role = 'ADMIN'
                                )
                                """,
                                Boolean.class)
                        .setParameter("userId", userId)
                        .getSingleResult());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void updateAccess(User user) {
        Objects.requireNonNull(user, "user must not be null");
        entityManager.getReference(UserEntity.class, user.getId()).applyAccess(user);
    }

    private static boolean violatesUniqueEmailIndex(ConstraintViolationException ex) {
        String constraintName = ex.getConstraintName();
        if (constraintName != null) {
            return EMAIL_UNIQUE_INDEX.equalsIgnoreCase(constraintName);
        }
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains(EMAIL_UNIQUE_INDEX)) {
                return true;
            }
        }
        return false;
    }
}
