package com.qflow.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class BcryptPasswordHasherTest {

    private final BcryptPasswordHasher hasher = new BcryptPasswordHasher(12);

    @Test
    void generatesDifferentSaltedHashesForSamePasswordAndVerifiesCorrectly() {
        String raw = "correct-horse-battery-staple";

        String firstHash = hasher.hash(raw);
        String secondHash = hasher.hash(raw);

        assertThat(hasher.getCost()).isEqualTo(12);
        assertThat(firstHash).startsWith("$2a$12$");
        assertThat(secondHash).startsWith("$2a$12$");
        assertThat(firstHash).isNotEqualTo(secondHash);
        assertThat(hasher.matches(raw, firstHash)).isTrue();
        assertThat(hasher.matches(raw, secondHash)).isTrue();
        assertThat(hasher.matches("wrong-horse-battery-staple", firstHash)).isFalse();
    }

    @Test
    void preservesLeadingAndTrailingSpacesWithoutTrimming() {
        String rawWithSpaces = "  passphrase-with-spaces  ";
        String encoded = hasher.hash(rawWithSpaces);

        assertThat(hasher.matches(rawWithSpaces, encoded)).isTrue();
        assertThat(hasher.matches("passphrase-with-spaces", encoded)).isFalse();
    }

    @Test
    void rejectsInvalidCostAndInvalidInputsSafely() {
        assertThatThrownBy(() -> new BcryptPasswordHasher(11))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> hasher.hash("too-short"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> hasher.hash("a".repeat(73)))
                .isInstanceOf(IllegalArgumentException.class);

        String validHash = hasher.hash("valid-passphrase-15");
        assertThat(hasher.matches("a".repeat(73), validHash)).isFalse();
        assertThat(hasher.matches(null, validHash)).isFalse();
        assertThat(hasher.matches("valid-passphrase-15", null)).isFalse();
        assertThat(hasher.matches("valid-passphrase-15", "   ")).isFalse();
    }
}
