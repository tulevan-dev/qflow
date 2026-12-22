package com.qflow.identity.api.validation;

import com.qflow.identity.domain.user.Email;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/** Delegates email format validation to {@link Email#isValid(String)}. */
public class EmailConstraintValidator implements ConstraintValidator<ValidEmail, String> {

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isBlank()) {
            // Presence is enforced separately by @NotBlank to avoid duplicate field errors.
            return true;
        }
        return Email.isValid(value);
    }
}
