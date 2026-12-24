package com.qflow.identity.domain.exception;

/** Raised when role replacement attempts to add or remove ORGANIZER directly. */
public class OrganizerRoleChangeException extends RuntimeException {

    public OrganizerRoleChangeException() {
        super("ORGANIZER can only be changed through organizer approval.");
    }
}
