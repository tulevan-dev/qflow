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

    private static String[] tooLongValues() {
        return new String[] {"a".repeat(MAX + 1), "😀".repeat(MAX + 1)};
    }
}
