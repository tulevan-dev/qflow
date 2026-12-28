package com.qflow.identity.api.validation;

import com.qflow.identity.domain.organizer.OrganizerTextPolicy;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/** Delegates organizer text checks to {@link OrganizerTextPolicy#isValid(String, int)}. */
public class OrganizerTextConstraintValidator
        implements ConstraintValidator<ValidOrganizerText, String> {

    private int maxCodePoints;

    @Override
    public void initialize(ValidOrganizerText constraintAnnotation) {
        this.maxCodePoints = constraintAnnotation.max();
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        return OrganizerTextPolicy.isValid(value, maxCodePoints);
    }
}
