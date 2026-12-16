package com.qflow.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RefreshTokenTest {

    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-12-02T12:30:00Z"), ZoneOffset.UTC);
    private static final Duration TTL = Duration.ofDays(7);
    private static final Duration FAMILY_TTL = Duration.ofDays(30);
    private static final String TOKEN_HASH = "a".repeat(64);

    private final UUID userId = UUID.randomUUID();

    @Test
    void startsFamilyWithConfiguredExpiries() {
        Instant now = FIXED_CLOCK.instant();
        RefreshToken token = RefreshToken.startFamily(userId, TOKEN_HASH, now, TTL, FAMILY_TTL);

        assertThat(token.userId()).isEqualTo(userId);
        assertThat(token.tokenHash()).isEqualTo(TOKEN_HASH);
        assertThat(token.id()).isNotNull().isNotEqualTo(token.familyId());
        assertThat(token.familyId()).isNotNull();
        assertThat(token.createdAt()).isEqualTo(now);
        assertThat(token.expiresAt()).isEqualTo(now.plus(TTL));
        assertThat(token.familyExpiresAt()).isEqualTo(now.plus(FAMILY_TTL));
        assertThat(token.toString()).doesNotContain(TOKEN_HASH);
    }

    @Test
    void capsExpiryAtFamilyExpiry() {
        Instant now = FIXED_CLOCK.instant();
        Duration familyTtl = Duration.ofDays(3);
        RefreshToken token = RefreshToken.startFamily(userId, TOKEN_HASH, now, TTL, familyTtl);

        assertThat(token.familyExpiresAt()).isEqualTo(now.plus(familyTtl));
        assertThat(token.expiresAt()).isEqualTo(token.familyExpiresAt());
    }

    @Test
    void startsIndependentFamilies() {
        Instant now = FIXED_CLOCK.instant();
        RefreshToken first = RefreshToken.startFamily(userId, TOKEN_HASH, now, TTL, FAMILY_TTL);
        RefreshToken second = RefreshToken.startFamily(userId, TOKEN_HASH, now, TTL, FAMILY_TTL);

        assertThat(second.familyId()).isNotEqualTo(first.familyId());
        assertThat(second.id()).isNotEqualTo(first.id());
    }
}
