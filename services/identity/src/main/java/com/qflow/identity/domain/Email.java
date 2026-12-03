package com.qflow.identity.domain;

import java.util.Locale;
import java.util.regex.Pattern;

/** Normalized email address value object. */
public record Email(String value) {

    public static final int MAX_LENGTH = 254;
    private static final String LOCAL_ATOM = "[a-z0-9!#$%&'*+/=?^_`{|}~-]+";
    private static final String DOMAIN_LABEL = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?";
    private static final Pattern EMAIL_PATTERN =
            Pattern.compile(
                    "(?=[^@]{1,64}@)"
                            + LOCAL_ATOM
                            + "(?:\\."
                            + LOCAL_ATOM
                            + ")*@"
                            + DOMAIN_LABEL
                            + "(?:\\."
                            + DOMAIN_LABEL
                            + ")+");

    public Email {
        if (value == null) {
            throw new IllegalArgumentException("Email must not be null.");
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || normalized.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "Email must be between 1 and " + MAX_LENGTH + " characters.");
        }
        if (!EMAIL_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Email format is invalid.");
        }
        value = normalized;
    }

    public static Email of(String raw) {
        return new Email(raw);
    }

    @Override
    public String toString() {
        return value;
    }
}
