package com.qflow.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class EmailTest {

    @Test
    void trimsAndNormalizesToLowerCaseUsingRootLocale() {
        Email email = Email.of("  Alice.Nguyen+VIP@Example.COM  ");

        assertThat(email.value()).isEqualTo("alice.nguyen+vip@example.com");
        assertThat(email).isEqualTo(Email.of("alice.nguyen+vip@example.com"));
        assertThat(Email.of("ADMIN@QFLOW.VN")).isEqualTo(Email.of("admin@qflow.vn"));
        assertThat(Email.isValid("  Alice.Nguyen+VIP@Example.COM  ")).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
            strings = {
                "   ",
                "plainaddress",
                "@example.com",
                "user@",
                "user@localhost",
                "user@[127.0.0.1]",
                "user@.example.com",
                "user@example.com.",
                "a b@example.com",
                "a@@example.com",
                ".a@example.com",
                "a.@example.com",
                "a..b@example.com",
                "user@-example.com",
                "user@example-.com"
            })
    void rejectsInvalidFormats(String candidate) {
        assertThat(Email.isValid(candidate)).isFalse();
        assertThatThrownBy(() -> Email.of(candidate)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsLocalPartExceeding64Characters() {
        String candidate = "a".repeat(65) + "@example.com";
        assertThat(Email.isValid(candidate)).isFalse();
        assertThatThrownBy(() -> Email.of(candidate)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsEmailExceeding254Characters() {
        String local = "a".repeat(64);
        String domain = "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(59) + ".com";
        assertThatThrownBy(() -> Email.of(local + "@" + domain))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("254");
    }

    @Test
    void rejectsDomainLabelExceeding63Characters() {
        assertThatThrownBy(() -> Email.of("user@" + "a".repeat(64) + ".com"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
