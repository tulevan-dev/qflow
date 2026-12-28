package com.qflow.identity.api.validation;

import com.qflow.identity.domain.organizer.OrganizerTextPolicy;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/** Delegates organization name checks to {@link OrganizerTextPolicy#isValidOrgName(String)}. */
public class OrgNameConstraintValidator implements ConstraintValidator<ValidOrgName, String> {

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        return OrganizerTextPolicy.isValidOrgName(value);
    }
}
