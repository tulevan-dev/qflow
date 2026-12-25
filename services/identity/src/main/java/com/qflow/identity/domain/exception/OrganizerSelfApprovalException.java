package com.qflow.identity.domain.exception;

/** Raised when an administrator attempts to approve their own organizer profile. */
public class OrganizerSelfApprovalException extends RuntimeException {

    public OrganizerSelfApprovalException() {
        super("Organizer profiles must be approved by another administrator.");
    }
}
