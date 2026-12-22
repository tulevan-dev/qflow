package com.qflow.identity.domain.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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

    @Test
    void stateIsActiveBeforeExpiry() {
        Instant now = FIXED_CLOCK.instant();
        RefreshToken token = token(now.plusSeconds(1), null, null);

        assertThat(token.state(now)).isEqualTo(RefreshTokenState.ACTIVE);
    }

    @Test
    void stateIsExpiredAtExpiryInstant() {
        Instant now = FIXED_CLOCK.instant();
        RefreshToken token = token(now, null, null);

        assertThat(token.state(now)).isEqualTo(RefreshTokenState.EXPIRED);
    }

    @Test
    void expiryWinsOverRotation() {
        Instant now = FIXED_CLOCK.instant();
        RefreshToken token = token(now.minusSeconds(1), now.minusSeconds(2), UUID.randomUUID());

        assertThat(token.state(now)).isEqualTo(RefreshTokenState.EXPIRED);
    }

    @Test
    void rotatedTokenIsReported() {
        Instant now = FIXED_CLOCK.instant();
        RefreshToken token = token(now.plusSeconds(60), now.minusSeconds(5), UUID.randomUUID());

        assertThat(token.state(now)).isEqualTo(RefreshTokenState.ROTATED);
    }

    @Test
    void revokedWithoutReplacementIsRevoked() {
        Instant now = FIXED_CLOCK.instant();
        RefreshToken token = token(now.plusSeconds(60), now.minusSeconds(5), null);

        assertThat(token.state(now)).isEqualTo(RefreshTokenState.REVOKED);
    }

    @Test
    void nextKeepsFamilyAndAbsoluteExpiry() {
        Instant now = FIXED_CLOCK.instant();
        RefreshToken current = RefreshToken.startFamily(userId, "old-hash", now, TTL, FAMILY_TTL);
        RefreshToken next = current.next("new-hash", now.plus(Duration.ofDays(2)), TTL);

        assertThat(next.id()).isNotEqualTo(current.id());
        assertThat(next.userId()).isEqualTo(userId);
        assertThat(next.familyId()).isEqualTo(current.familyId());
        assertThat(next.familyExpiresAt()).isEqualTo(current.familyExpiresAt());
        assertThat(next.createdAt()).isEqualTo(now.plus(Duration.ofDays(2)));
        assertThat(next.expiresAt()).isEqualTo(now.plus(Duration.ofDays(9)));
        assertThat(next.tokenHash()).isEqualTo("new-hash");
        assertThat(next.revokedAt()).isNull();
        assertThat(next.replacedBy()).isNull();
    }

    @Test
    void nextIsCappedAtFamilyExpiry() {
        Instant now = FIXED_CLOCK.instant();
        RefreshToken current = RefreshToken.startFamily(userId, "old-hash", now, TTL, FAMILY_TTL);
        RefreshToken next = current.next("new-hash", now.plus(Duration.ofDays(29)), TTL);

        assertThat(next.expiresAt()).isEqualTo(current.familyExpiresAt());
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void nextRejectsNonPositiveTtl(long seconds) {
        Instant now = FIXED_CLOCK.instant();
        RefreshToken current = RefreshToken.startFamily(userId, "old-hash", now, TTL, FAMILY_TTL);

        assertThatThrownBy(() -> current.next("new-hash", now, Duration.ofSeconds(seconds)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ttl must be positive");
    }

    @Test
    void nextRejectsExpiredFamily() {
        Instant now = FIXED_CLOCK.instant();
        RefreshToken current = RefreshToken.startFamily(userId, "old-hash", now, TTL, FAMILY_TTL);

        assertThatThrownBy(() -> current.next("new-hash", current.familyExpiresAt(), TTL))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("expired");
        assertThatThrownBy(() ->
                        current.next("new-hash", current.familyExpiresAt().plusSeconds(1), TTL))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("expired");
    }

    private RefreshToken token(Instant expiresAt, Instant revokedAt, UUID replacedBy) {
        Instant now = FIXED_CLOCK.instant();
        return new RefreshToken(
                UUID.randomUUID(),
                userId,
                TOKEN_HASH,
                UUID.randomUUID(),
                now.minusSeconds(30),
                expiresAt,
                now.plus(FAMILY_TTL),
                revokedAt,
                replacedBy);
    }
}
