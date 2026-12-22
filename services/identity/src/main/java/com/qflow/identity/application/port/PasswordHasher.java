package com.qflow.identity.application.port;

/** Port for password hashing and verification. */
public interface PasswordHasher {

    String hash(String rawPassword);

    boolean matches(String rawPassword, String encodedPassword);
}
