package com.qflow.identity.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import org.assertj.core.util.Throwables;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.UserConfigurations;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;

class JwtPropertiesTests {

    private static final String PRIVATE_KEY_CANARY = "canary-private-material";
    private static final String PUBLIC_KEY_CANARY = "canary-public-material";

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withInitializer(new ConfigDataApplicationContextInitializer())
                    .withConfiguration(UserConfigurations.of(JwtConfig.class))
                    .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
                    .withPropertyValues(
                            "JWT_SIGNING_KEY_ID=key-1",
                            "JWT_SIGNING_PRIVATE_KEY=" + PRIVATE_KEY_CANARY);

    @Test
    void bindsDefaultsAndSigningProperties() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(JwtProperties.class);
            JwtProperties properties = context.getBean(JwtProperties.class);
            assertThat(properties.issuer()).isEqualTo("https://identity.qflow.local");
            assertThat(properties.audience()).isEqualTo("qflow-api");
            assertThat(properties.accessTokenTtl()).isEqualTo(Duration.ofMinutes(10));
            assertThat(properties.signing().kid()).isEqualTo("key-1");
            assertThat(properties.signing().privateKey()).isEqualTo(PRIVATE_KEY_CANARY);
            assertThat(properties.verificationKeys()).isEmpty();
            assertThat(properties.toString())
                    .contains("[REDACTED]")
                    .doesNotContain(PRIVATE_KEY_CANARY);
        });
    }

    @Test
    void bindsVerificationKeysForRotation() {
        contextRunner
                .withPropertyValues(
                        "qflow.jwt.verification-keys[0].kid=key-0",
                        "qflow.jwt.verification-keys[0].public-key=" + PUBLIC_KEY_CANARY)
                .run(context -> {
                    JwtProperties properties = context.getBean(JwtProperties.class);
                    assertThat(properties.verificationKeys())
                            .containsExactly(
                                    new JwtProperties.VerificationKey("key-0", PUBLIC_KEY_CANARY));
                    assertThat(properties.toString()).doesNotContain(PUBLIC_KEY_CANARY);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "PT-5S", "PT1.5S", "PT15M1S", "PT1H"})
    void rejectsTtlOutsideWholeSecondRange(String ttl) {
        contextRunner
                .withPropertyValues("qflow.jwt.access-token-ttl=" + ttl)
                .run(context ->
                        assertThat(context.getStartupFailure())
                                .hasRootCauseInstanceOf(BindValidationException.class)
                                .hasStackTraceContaining(
                                        "accessTokenTtl must be a whole number of seconds")
                                .satisfies(failure ->
                                        assertThat(Throwables.getStackTrace(failure))
                                                .doesNotContain(
                                                        PRIVATE_KEY_CANARY, PUBLIC_KEY_CANARY)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT1S", "PT15M"})
    void acceptsTtlAtBounds(String ttl) {
        contextRunner
                .withPropertyValues("qflow.jwt.access-token-ttl=" + ttl)
                .run(context ->
                        assertThat(context.getBean(JwtProperties.class).accessTokenTtl())
                                .isEqualTo(Duration.parse(ttl)));
    }

    @ParameterizedTest
    @CsvSource({
        "issuer, issuer",
        "audience, audience",
        "signing.kid, signing.kid",
        "signing.private-key, signing.privateKey",
        "verification-keys[0].kid, verificationKeys[0].kid",
        "verification-keys[0].public-key, verificationKeys[0].publicKey"
    })
    void failsStartupWhenRequiredValueBlank(String property, String field) {
        contextRunner
                .withPropertyValues(
                        "qflow.jwt.verification-keys[0].kid=key-0",
                        "qflow.jwt.verification-keys[0].public-key=" + PUBLIC_KEY_CANARY)
                .withInitializer(context ->
                        TestPropertyValues.of(Map.of("qflow.jwt." + property, "  "))
                                .applyTo(context))
                .run(context ->
                        assertThat(context.getStartupFailure())
                                .hasRootCauseInstanceOf(BindValidationException.class)
                                .hasStackTraceContaining("on field '" + field + "'")
                                .satisfies(failure ->
                                        assertThat(Throwables.getStackTrace(failure))
                                                .doesNotContain(
                                                        PRIVATE_KEY_CANARY, PUBLIC_KEY_CANARY)));
    }
}
