package com.qflow.identity.domain.organizer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class OrganizerTextPolicyTest {

    private static final int MAX = OrganizerTextPolicy.ORG_NAME_MAX_CODE_POINTS;

    @Test
    void acceptsUpToMaxCodePoints() {
        assertThat(OrganizerTextPolicy.isValid("a", MAX)).isTrue();
        assertThat(OrganizerTextPolicy.isValid("  QFlow  ", MAX)).isTrue();
        assertThat(OrganizerTextPolicy.isValid("a".repeat(MAX), MAX)).isTrue();
        assertThat(OrganizerTextPolicy.isValid("😀".repeat(MAX), MAX)).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\u00A0\u00A0"})
    @MethodSource("tooLongValues")
    void rejectsBlankOrTooLong(String value) {
        assertThat(OrganizerTextPolicy.isValid(value, MAX)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"a\u0000b", "a\uD83D", "a\uDC00"})
    void rejectsTextPostgresCannotStore(String value) {
        assertThat(OrganizerTextPolicy.isValid(value, MAX)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\u200B",
                "\u2060\uFEFF",
                "\u0001",
                " \u200B\u00A0",
                "\u115F\u1160",
                "\u3164",
                "\uFFA0",
                "\u2800",
                "\uFE0F",
                "\u0301"
            })
    void rejectsTextWithoutVisibleCharacters(String value) {
        assertThat(OrganizerTextPolicy.isValid(value, MAX)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\uD83D\uDC69\u200D\uD83D\uDCBB", "QFlow\u200B", "Line 1\nLine 2"})
    void acceptsInvisibleCharactersAlongsideVisibleOnes(String value) {
        assertThat(OrganizerTextPolicy.isValid(value, MAX)).isTrue();
    }

    private static String[] tooLongValues() {
        return new String[] {"a".repeat(MAX + 1), "😀".repeat(MAX + 1)};
    }
}
