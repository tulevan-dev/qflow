package com.qflow.identity.domain.user;

import java.util.Locale;
import org.apache.commons.validator.routines.EmailValidator;

/** Normalized ASCII email address. International domains must use their ASCII (punycode) form. */
public record Email(String value) {

    public static final int MAX_LENGTH = 254;
    private static final EmailValidator VALIDATOR = EmailValidator.getInstance(false, false);

    public Email {
        if (value == null) {
            throw new IllegalArgumentException("Email must not be null.");
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "Email must be between 1 and " + MAX_LENGTH + " characters.");
        }
        if (!isWellFormed(trimmed)) {
            throw new IllegalArgumentException("Email format is invalid.");
        }
        value = trimmed.toLowerCase(Locale.ROOT);
    }

    public static Email of(String raw) {
        return new Email(raw);
    }

    /** Returns true when {@code raw} normalizes to an accepted email address. */
    public static boolean isValid(String raw) {
        if (raw == null) {
            return false;
        }
        String trimmed = raw.trim();
        return !trimmed.isEmpty() && trimmed.length() <= MAX_LENGTH && isWellFormed(trimmed);
    }

    private static boolean isWellFormed(String trimmed) {
        // Check before lower-casing: some non-ASCII letters lower-case to ASCII.
        if (trimmed.chars().anyMatch(ch -> ch > 127)) {
            return false;
        }
        int atIndex = trimmed.lastIndexOf('@');
        if (atIndex < 0 || atIndex + 1 >= trimmed.length() || trimmed.charAt(atIndex + 1) == '[') {
            return false;
        }
        return VALIDATOR.isValid(trimmed);
    }

    @Override
    public String toString() {
        return value;
    }
}
