package com.qflow.identity.domain;

public interface RefreshTokenRepository {

    /** Adds a refresh token in the current transaction. */
    void add(RefreshToken token);
}
