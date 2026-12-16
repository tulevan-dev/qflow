package com.qflow.identity.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;

class AuthPropertiesTests {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withInitializer(new ConfigDataApplicationContextInitializer())
                    .withUserConfiguration(AuthConfig.class)
                    .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class));

    @Test
    void bindsConfiguredValues() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(AuthProperties.class);
            AuthProperties properties = context.getBean(AuthProperties.class);
            assertThat(properties.login().maxFailedAttempts()).isEqualTo(5);
            assertThat(properties.login().lockDuration()).isEqualTo(Duration.ofMinutes(15));
            assertThat(properties.refreshToken().ttl()).isEqualTo(Duration.ofDays(7));
            assertThat(properties.refreshToken().familyTtl()).isEqualTo(Duration.ofDays(30));
        });
    }

    @ParameterizedTest
    @CsvSource({
        "login.max-failed-attempts, 0",
        "login.lock-duration, PT0S",
        "login.lock-duration, -PT1S",
        "login.lock-duration, PT1.5S",
        "refresh-token.ttl, PT0S",
        "refresh-token.ttl, -PT1S",
        "refresh-token.ttl, PT1.5S",
        "refresh-token.family-ttl, PT0S",
        "refresh-token.family-ttl, -PT1S",
        "refresh-token.family-ttl, PT1.5S",
        "refresh-token.ttl, P31D"
    })
    void rejectsInvalidValues(String property, String value) {
        contextRunner
                .withPropertyValues("qflow.auth." + property + "=" + value)
                .run(context ->
                        assertThat(context.getStartupFailure())
                                .hasRootCauseInstanceOf(BindValidationException.class));
    }
}
