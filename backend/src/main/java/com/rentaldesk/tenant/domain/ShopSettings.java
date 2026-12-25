package com.rentaldesk.tenant.domain;

import java.math.BigDecimal;
import java.time.LocalTime;

public record ShopSettings(
    String name,
    String description,
    String contactPhone,
    String contactEmail,
    LocalTime pickupTime,
    LocalTime returnTime,
    int holdHours,
    int quoteValidDays,
    BigDecimal advancePercent,
    LateFeeRule lateFee) {

  private static final LocalTime DEFAULT_PICKUP = LocalTime.of(10, 0);
  private static final LocalTime DEFAULT_RETURN = LocalTime.of(18, 0);
  private static final int DEFAULT_HOLD_HOURS = 24;
  private static final int DEFAULT_QUOTE_DAYS = 7;
  private static final int DEFAULT_GRACE_MINUTES = 60;

  public static ShopSettings defaults(String name) {
    return new ShopSettings(
        name,
        null,
        null,
        null,
        DEFAULT_PICKUP,
        DEFAULT_RETURN,
        DEFAULT_HOLD_HOURS,
        DEFAULT_QUOTE_DAYS,
        new BigDecimal("25.00"),
        new LateFeeRule(
            LateFeeType.PERCENT_OF_DAILY_RATE, new BigDecimal("100.00"), DEFAULT_GRACE_MINUTES));
  }
}
