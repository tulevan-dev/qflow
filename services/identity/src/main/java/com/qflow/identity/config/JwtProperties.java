package com.qflow.identity.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties(prefix = "qflow.jwt")
@Validated
public record JwtProperties(
        @NotBlank String issuer,
        @NotBlank String audience,
        @NotNull Duration accessTokenTtl,
        @Valid @NotNull SigningKey signing,
        List<@Valid VerificationKey> verificationKeys) {

    private static final Duration MAX_ACCESS_TOKEN_TTL = Duration.ofMinutes(15);

    public JwtProperties {
        verificationKeys = verificationKeys == null ? List.of() : List.copyOf(verificationKeys);
    }

    @AssertTrue(message = "accessTokenTtl must be a whole number of seconds between PT1S and PT15M")
    public boolean isAccessTokenTtlValid() {
        return accessTokenTtl != null
                && accessTokenTtl.getSeconds() > 0
                && accessTokenTtl.getNano() == 0
                && accessTokenTtl.compareTo(MAX_ACCESS_TOKEN_TTL) <= 0;
    }

    public record SigningKey(@NotBlank String kid, @NotBlank String privateKey) {

        @Override
        public String toString() {
            return "SigningKey[kid=" + kid + ", privateKey=[REDACTED]]";
        }
    }

    public record VerificationKey(@NotBlank String kid, @NotBlank String publicKey) {

        @Override
        public String toString() {
            return "VerificationKey[kid=" + kid + ", publicKey=[REDACTED]]";
        }
    }
}
