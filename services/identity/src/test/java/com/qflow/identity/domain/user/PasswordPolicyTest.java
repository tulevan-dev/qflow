package com.qflow.identity.domain.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class PasswordPolicyTest {

    @Test
    void acceptsBoundary15CodePointsAnd72Utf8Bytes() {
        String minAscii = "a".repeat(15);
        String maxAscii = "a".repeat(72);
        String spacesOnly = " ".repeat(15);
        String exact72BytesEmoji = "😀".repeat(18);

        assertThatCode(() -> PasswordPolicy.validate(minAscii)).doesNotThrowAnyException();
        assertThatCode(() -> PasswordPolicy.validate(maxAscii)).doesNotThrowAnyException();
        assertThatCode(() -> PasswordPolicy.validate(spacesOnly)).doesNotThrowAnyException();
        assertThatCode(() -> PasswordPolicy.validate(exact72BytesEmoji)).doesNotThrowAnyException();
    }

    @Test
    void rejectsLessThan15CodePointsEvenWhenUtf16LengthIsAtLeast15() {
        String fourteenEmojis = "😀".repeat(14);
        assertThat(fourteenEmojis.length()).isEqualTo(28);

        assertThatThrownBy(() -> PasswordPolicy.validate(fourteenEmojis))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PasswordPolicy.validate("a".repeat(14)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PasswordPolicy.validate(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMalformedUnicode() {
        assertThat(PasswordPolicy.isValid("a".repeat(15) + Character.MIN_HIGH_SURROGATE)).isFalse();
        assertThat(PasswordPolicy.isValid("a".repeat(15) + Character.MIN_LOW_SURROGATE)).isFalse();
    }

    @Test
    void rejectsPasswordsExceeding72Utf8BytesAndDoesNotLeakSecretInMessage() {
        String multiByteOver72 = "ệ".repeat(25);
        assertThat(multiByteOver72.length()).isEqualTo(25);
        assertThat(multiByteOver72.getBytes(StandardCharsets.UTF_8).length).isEqualTo(75);

        assertThatThrownBy(() -> PasswordPolicy.validate(multiByteOver72))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(multiByteOver72));
    }
}
