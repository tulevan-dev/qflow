package com.qflow.identity.domain.exception;

/** Raised when an organizer profile transition is not allowed in the current state. */
public class OrganizerProfileStateException extends RuntimeException {

    public OrganizerProfileStateException(String message) {
        super(message);
    }
}
