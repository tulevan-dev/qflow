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
                "user@.example.com",
                "user@example.com.",
                "a b@example.com",
                "a@@example.com"
            })
    void rejectsInvalidFormats(String candidate) {
        assertThatThrownBy(() -> Email.of(candidate)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsEmailExceeding254Characters() {
        String local = "a".repeat(64);
        String domain = "b".repeat(186) + ".com";
        assertThatThrownBy(() -> Email.of(local + "@" + domain))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
