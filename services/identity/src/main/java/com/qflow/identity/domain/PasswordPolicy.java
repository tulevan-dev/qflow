package com.qflow.identity.domain;

import java.nio.charset.StandardCharsets;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Enforces password length limits without altering or trimming input. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PasswordPolicy {

    public static final int MIN_CODE_POINTS = 15;
    public static final int MAX_UTF8_BYTES = 72;

    private static final String POLICY_MESSAGE =
            "Password must be at least "
                    + MIN_CODE_POINTS
                    + " Unicode code points and at most "
                    + MAX_UTF8_BYTES
                    + " UTF-8 bytes.";

    public static void validate(String rawPassword) {
        if (!isValid(rawPassword)) {
            throw new IllegalArgumentException(POLICY_MESSAGE);
        }
    }

    public static boolean isValid(String rawPassword) {
        if (rawPassword == null) {
            return false;
        }
        int codePoints = rawPassword.codePointCount(0, rawPassword.length());
        if (codePoints < MIN_CODE_POINTS) {
            return false;
        }
        int utf8Bytes = rawPassword.getBytes(StandardCharsets.UTF_8).length;
        return utf8Bytes <= MAX_UTF8_BYTES;
    }
}
