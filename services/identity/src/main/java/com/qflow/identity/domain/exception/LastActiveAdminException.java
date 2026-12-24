package com.qflow.identity.domain.exception;

/** Raised when removing ADMIN or locking an account would leave no active ADMIN. */
public class LastActiveAdminException extends RuntimeException {

    public LastActiveAdminException() {
        super("At least one active ADMIN is required.");
    }
}
