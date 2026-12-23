package com.qflow.identity.domain.token;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class RefreshTokenPolicyTest {

    @Test
    void acceptsBase64UrlTokenOf43Characters() {
        assertThat(RefreshTokenPolicy.isWellFormed("AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-AbCdE"))
                .isTrue();
    }

    @ParameterizedTest
    @MethodSource("malformedValues")
    void rejectsMalformedValues(String value) {
        assertThat(RefreshTokenPolicy.isWellFormed(value)).isFalse();
    }

    private static Stream<String> malformedValues() {
        return Stream.of(
                null,
                "",
                " ",
                "a".repeat(42),
                "a".repeat(44),
                "a".repeat(42) + "+",
                "a".repeat(42) + "=",
                "a".repeat(42) + "é",
                "a".repeat(43) + "\n");
    }
}
