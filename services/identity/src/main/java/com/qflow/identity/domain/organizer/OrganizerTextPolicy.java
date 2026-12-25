package com.qflow.identity.domain.organizer;

import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Enforces text rules for organizer profile names and rejection reasons. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class OrganizerTextPolicy {

    public static final int ORG_NAME_MAX_CODE_POINTS = 120;
    public static final int REASON_MAX_CODE_POINTS = 500;

    public static boolean isValid(String value, int maxCodePoints) {
        if (maxCodePoints <= 0) {
            throw new IllegalArgumentException("maxCodePoints must be positive");
        }
        if (value == null || value.isEmpty() || value.indexOf('\0') >= 0) {
            return false;
        }
        if (value.codePointCount(0, value.length()) > maxCodePoints) {
            return false;
        }
        try {
            // The encoder rejects malformed UTF-16 input, including unpaired surrogates.
            StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(value));
        } catch (CharacterCodingException ex) {
            return false;
        }
        return value.codePoints().anyMatch(OrganizerTextPolicy::isVisible);
    }

    private static boolean isVisible(int codePoint) {
        int type = Character.getType(codePoint);
        return !Character.isWhitespace(codePoint)
                && !Character.isSpaceChar(codePoint)
                && type != Character.CONTROL
                && type != Character.FORMAT;
    }
}
