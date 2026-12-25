package com.rentaldesk.auth.api;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;

/** At least 8 characters, and at most the 72 bytes that bcrypt reads. Null is valid. */
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = PasswordFormat.Validator.class)
@interface PasswordFormat {

  String message() default "must have at least 8 characters and at most 72 bytes";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};

  /** Checks the length in characters and in bytes. */
  class Validator implements ConstraintValidator<PasswordFormat, String> {

    private static final int MIN_CHARACTERS = 8;
    private static final int MAX_BYTES = 72;

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
      return value == null
          || value.length() >= MIN_CHARACTERS
              && value.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES;
    }
  }
}
