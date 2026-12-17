package com.qflow.identity.domain;

/** Common failure for any rejected login credentials. */
public class InvalidCredentialsException extends RuntimeException {

    public InvalidCredentialsException() {
        super("Email or password is incorrect.");
    }
}
