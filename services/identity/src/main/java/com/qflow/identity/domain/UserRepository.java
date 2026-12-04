package com.qflow.identity.domain;

public interface UserRepository {

    /** Adds a new user, or throws {@link EmailAlreadyRegisteredException} for a duplicate email. */
    void add(User user);
}
