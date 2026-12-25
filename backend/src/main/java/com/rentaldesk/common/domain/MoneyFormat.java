package com.rentaldesk.common.domain;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.math.BigDecimal;
import java.util.regex.Pattern;

/** A decimal string such as 6600.00, not larger than {@link #max()}. Null is valid. */
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = MoneyFormat.Validator.class)
public @interface MoneyFormat {

  String message() default "must be an amount such as 6600.00, at most {max}";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};

  String max() default "9999999999.99";

  /** Checks the notation and the upper limit. */
  class Validator implements ConstraintValidator<MoneyFormat, String> {

    private static final Pattern NOTATION = Pattern.compile("^\\d{1,10}(\\.\\d{1,2})?$");

    private BigDecimal max;

    @Override
    public void initialize(MoneyFormat annotation) {
      max = new BigDecimal(annotation.max());
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
      return value == null
          || NOTATION.matcher(value).matches() && new BigDecimal(value).compareTo(max) <= 0;
    }
  }
}
