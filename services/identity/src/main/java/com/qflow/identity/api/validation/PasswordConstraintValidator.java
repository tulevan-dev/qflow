package com.qflow.identity.api.validation;

import com.qflow.identity.domain.user.PasswordPolicy;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/** Delegates password policy checks to {@link PasswordPolicy#isValid(String)}. */
public class PasswordConstraintValidator implements ConstraintValidator<ValidPassword, String> {

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null) {
            // Nullability is enforced separately by @NotNull so whitespace-only passphrases remain
            // allowed.
            return true;
        }
        return PasswordPolicy.isValid(value);
    }
}
