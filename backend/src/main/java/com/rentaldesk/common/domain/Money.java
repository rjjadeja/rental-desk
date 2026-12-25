package com.rentaldesk.common.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Rules for amounts: two decimals, rounded half up once at the end of a formula. */
public final class Money {

  public static final BigDecimal ZERO = new BigDecimal("0.00");
  public static final BigDecimal MAX = new BigDecimal("9999999999.99");

  private Money() {}

  public static BigDecimal round(BigDecimal value) {
    return value.setScale(2, RoundingMode.HALF_UP);
  }

  /** Reads an amount that was already checked by {@link MoneyFormat}; null gives zero. */
  public static BigDecimal parse(String value) {
    return value == null ? ZERO : round(new BigDecimal(value));
  }

  public static boolean isPositive(BigDecimal value) {
    return value.signum() > 0;
  }

  public static BigDecimal positivePart(BigDecimal value) {
    return value.signum() > 0 ? round(value) : ZERO;
  }

  /** Refuses an amount that does not fit into the database column. */
  public static BigDecimal requireStorable(BigDecimal value) {
    if (value.compareTo(MAX) > 0) {
      throw new ProblemException(
          ErrorCode.AMOUNT_TOO_LARGE, "A total would exceed " + MAX.toPlainString() + ".");
    }
    return value;
  }
}
