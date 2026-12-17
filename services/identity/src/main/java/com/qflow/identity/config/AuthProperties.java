package com.qflow.identity.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties("qflow.auth")
@Validated
public record AuthProperties(
        @Valid @NotNull Login login, @Valid @NotNull RefreshToken refreshToken) {

    public record Login(@Min(1) int maxFailedAttempts, @NotNull Duration lockDuration) {

        @AssertTrue(message = "lockDuration must be a positive whole number of seconds")
        public boolean isLockDurationValid() {
            return isPositiveWholeSeconds(lockDuration);
        }
    }

    public record RefreshToken(@NotNull Duration ttl, @NotNull Duration familyTtl) {

        @AssertTrue(message = "ttl must be a positive whole number of seconds")
        public boolean isTtlValid() {
            return isPositiveWholeSeconds(ttl);
        }

        @AssertTrue(message = "familyTtl must be a positive whole number of seconds")
        public boolean isFamilyTtlValid() {
            return isPositiveWholeSeconds(familyTtl);
        }

        @AssertTrue(message = "ttl must be less than or equal to familyTtl")
        public boolean isTtlWithinFamilyTtl() {
            return ttl == null || familyTtl == null || ttl.compareTo(familyTtl) <= 0;
        }
    }

    private static boolean isPositiveWholeSeconds(Duration duration) {
        return duration != null && duration.getSeconds() > 0 && duration.getNano() == 0;
    }
}
