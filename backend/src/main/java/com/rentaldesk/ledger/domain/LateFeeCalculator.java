package com.rentaldesk.ledger.domain;

import com.rentaldesk.common.domain.Money;
import com.rentaldesk.tenant.domain.LateFeeRule;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

/** Late fees. A late day is every started 24 hours after the agreed end. */
public final class LateFeeCalculator {

  private static final long NANOS_PER_DAY = Duration.ofDays(1).toNanos();
  private static final BigDecimal HUNDRED = new BigDecimal("100");

  private LateFeeCalculator() {}

  /** Zero within the grace period. After it, the days count from the agreed end. */
  public static int lateDays(Instant endAt, Instant returnedAt, int graceMinutes) {
    Duration late = Duration.between(endAt, returnedAt);
    if (late.compareTo(Duration.ofMinutes(graceMinutes)) <= 0) {
      return 0;
    }
    return Math.toIntExact(Math.ceilDiv(late.toNanos(), NANOS_PER_DAY));
  }

  public static BigDecimal fee(LateFeeRule rule, BigDecimal dailyTotal, int lateDays) {
    BigDecimal days = BigDecimal.valueOf(lateDays);
    BigDecimal fee =
        switch (rule.type()) {
          case NONE -> BigDecimal.ZERO;
          case PERCENT_OF_DAILY_RATE ->
              dailyTotal.multiply(rule.value()).multiply(days).divide(HUNDRED);
          case FLAT_PER_DAY -> rule.value().multiply(days);
        };
    return Money.round(fee).min(Money.MAX);
  }
}
