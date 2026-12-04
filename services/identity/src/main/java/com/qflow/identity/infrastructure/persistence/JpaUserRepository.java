package com.qflow.identity.infrastructure.persistence;

import com.qflow.identity.domain.EmailAlreadyRegisteredException;
import com.qflow.identity.domain.User;
import com.qflow.identity.domain.UserRepository;
import jakarta.persistence.EntityManager;
import java.util.Locale;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JpaUserRepository implements UserRepository {

    private static final String EMAIL_UNIQUE_INDEX = "ux_users_email_lower";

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
