package com.qflow.identity.api.error;

/** Signals a registration conflict when an email is already in use. */
public class EmailAlreadyRegisteredException extends RuntimeException {

    public EmailAlreadyRegisteredException() {
        super("An account with this email already exists.");
    }
}
