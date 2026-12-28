package com.qflow.identity.domain.exception;

/** Raised when an organizer profile cannot be found for the requested user. */
public class OrganizerProfileNotFoundException extends RuntimeException {

    public OrganizerProfileNotFoundException() {
        super("Organizer profile was not found.");
    }
}
