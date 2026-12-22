package com.qflow.identity.domain.exception;

/** Common failure for any rejected refresh token. */
public class InvalidRefreshTokenException extends RuntimeException {

    public InvalidRefreshTokenException() {
        super("Refresh token is invalid or expired.");
    }
}
