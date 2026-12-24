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
}
