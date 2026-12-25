package com.qflow.identity.api.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Validates that a text field satisfies {@code OrganizerTextPolicy} up to {@code max} code points.
 */
@Documented
@Constraint(validatedBy = OrganizerTextConstraintValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidOrganizerText {

    int max();

    String message() default "{qflow.validation.organizer-text.message}";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
