package com.qflow.identity.domain;

import java.util.Locale;
import org.apache.commons.validator.routines.EmailValidator;

/** Normalized email address value object backed by Apache Commons Validator. */
public record Email(String value) {

    public static final int MAX_LENGTH = 254;
    private static final EmailValidator VALIDATOR = EmailValidator.getInstance(false, false);

    public Email {
        if (value == null) {
            throw new IllegalArgumentException("Email must not be null.");
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || normalized.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "Email must be between 1 and " + MAX_LENGTH + " characters.");
        }
        if (!isValidNormalized(normalized)) {
            throw new IllegalArgumentException("Email format is invalid.");
        }
        value = normalized;
    }

    public static Email of(String raw) {
        return new Email(raw);
    }

    /** Returns true when {@code raw} normalizes to an accepted email address. */
    public static boolean isValid(String raw) {
        if (raw == null) {
            return false;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        return !normalized.isEmpty()
                && normalized.length() <= MAX_LENGTH
                && isValidNormalized(normalized);
    }

    private static boolean isValidNormalized(String normalized) {
        int atIndex = normalized.lastIndexOf('@');
        if (atIndex < 0
                || atIndex + 1 >= normalized.length()
                || normalized.charAt(atIndex + 1) == '[') {
            return false;
        }
        return VALIDATOR.isValid(normalized);
    }

    @Override
    public String toString() {
        return value;
    }
}
