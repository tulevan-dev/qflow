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

    /** Applies the text rules plus the single-line display rules of an organization name. */
    public static boolean isValidOrgName(String value) {
        return isValid(value, ORG_NAME_MAX_CODE_POINTS)
                && strip(value).codePoints().noneMatch(OrganizerTextPolicy::disruptsSingleLine);
    }

    /** Removes surrounding whitespace, including the no-break spaces String.strip() keeps. */
    static String strip(String value) {
        int start = 0;
        int end = value.length();
        // Every Unicode space is a single UTF-16 unit, so char indexing cannot split a pair.
        while (start < end && isSpace(value.charAt(start))) {
            start++;
        }
        while (end > start && isSpace(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    private static boolean isSpace(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
    }

    private static boolean isVisible(int codePoint) {
        if (isSpace(codePoint)) {
            return false;
        }
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL,
                    Character.FORMAT,
                    Character.NON_SPACING_MARK,
                    Character.ENCLOSING_MARK ->
                    false;
            default -> !isBlankGlyph(codePoint);
        };
    }

    /** Hangul fillers and the empty Braille pattern are letters or symbols that render blank. */
    private static boolean isBlankGlyph(int codePoint) {
        return switch (codePoint) {
            case 0x115F, 0x1160, 0x3164, 0xFFA0, 0x2800 -> true;
            default -> false;
        };
    }

    private static boolean disruptsSingleLine(int codePoint) {
        int type = Character.getType(codePoint);
        return type == Character.CONTROL
                || type == Character.LINE_SEPARATOR
                || type == Character.PARAGRAPH_SEPARATOR
                || isDirectionOverride(codePoint);
    }

    /** Bidirectional embeddings, overrides and isolates can reorder the surrounding text. */
    private static boolean isDirectionOverride(int codePoint) {
        return (codePoint >= 0x202A && codePoint <= 0x202E)
                || (codePoint >= 0x2066 && codePoint <= 0x2069);
    }
}
