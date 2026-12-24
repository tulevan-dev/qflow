package com.qflow.identity.domain.exception;

/** Raised when the account referenced by a verified token no longer exists or is deleted. */
public class AccountUnavailableException extends RuntimeException {

    public AccountUnavailableException() {
        super("Access token is missing or invalid.");
    }
}
