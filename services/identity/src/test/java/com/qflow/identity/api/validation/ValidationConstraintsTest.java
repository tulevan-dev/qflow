package com.qflow.identity.api.validation;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ValidationConstraintsTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void initValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    @Test
    void acceptsValidEmailAndPasswordIncludingSpacesOnlyPassphrase() {
        CredentialsInput valid = new CredentialsInput("  Alice@Example.com  ", " ".repeat(15));

        assertThat(validator.validate(valid)).isEmpty();
    }

    @Test
    void producesSingleNotBlankViolationWhenEmailIsBlank() {
        Set<ConstraintViolation<CredentialsInput>> violations =
                validator.validate(new CredentialsInput("   ", "correct-horse-battery"));

        assertThat(violations)
                .singleElement()
                .satisfies(violation -> {
                    assertThat(violation.getPropertyPath().toString()).isEqualTo("email");
                    assertThat(violation.getConstraintDescriptor().getAnnotation())
                            .isInstanceOf(NotBlank.class);
                });
    }

    @Test
    void rejectsInvalidEmailAndPasswordWithoutEchoingInputValues() {
        String badEmail = "not-an-email";
        String badPassword = "too-short";

        Set<ConstraintViolation<CredentialsInput>> violations =
                validator.validate(new CredentialsInput(badEmail, badPassword));

        assertThat(violations).hasSize(2);
        assertThat(violations)
                .allSatisfy(violation ->
                        assertThat(violation.getMessage())
                                .doesNotContain(badEmail)
                                .doesNotContain(badPassword));
    }

    @Test
    void rejectsPasswordExceeding72Utf8Bytes() {
        String multiByte = "ệ".repeat(25);
        Set<ConstraintViolation<CredentialsInput>> violations =
                validator.validate(new CredentialsInput("user@example.com", multiByte));

        assertThat(violations)
                .singleElement()
                .satisfies(violation -> {
                    assertThat(violation.getPropertyPath().toString()).isEqualTo("password");
                    assertThat(violation.getMessage())
                            .contains("72 UTF-8 bytes")
                            .doesNotContain(multiByte);
                });
    }

    record CredentialsInput(
            @NotBlank @ValidEmail String email, @NotNull @ValidPassword String password) {}
}
