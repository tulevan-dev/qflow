package com.qflow.identity.domain.user;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository {

    /** Adds a new user, or throws {@link EmailAlreadyRegisteredException} for a duplicate email. */
    void add(User user);

    Optional<User> findByEmail(Email email);

    Optional<User> findById(UUID id);

    /**
     * Locks the user row until the existing transaction ends. This must be the transaction's first
     * read of this user.
     */
    Optional<User> findByIdForUpdate(UUID id);

    /** Updates the login state of a user locked by the current transaction. */
    void updateLoginState(User user);

    /**
     * Serializes transactions that check or alter the active ADMIN invariant, as well as organizer
     * approvals so cross-approvals between two admins cannot deadlock through the verified_by
     * foreign key.
     */
    void lockAdminInvariant();

    /** Returns whether another ACTIVE account holds the ADMIN role. */
    boolean existsOtherActiveAdmin(UUID userId);

    /** Updates status, roles, and updatedAt of a user locked by the current transaction. */
    void updateAccess(User user);
}
