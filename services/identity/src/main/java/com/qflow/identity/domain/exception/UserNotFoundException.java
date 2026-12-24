package com.qflow.identity.domain.exception;

/** Raised when an administrative operation targets a missing or deleted user. */
public class UserNotFoundException extends RuntimeException {

    public UserNotFoundException() {
        super("User was not found.");
    }
}
