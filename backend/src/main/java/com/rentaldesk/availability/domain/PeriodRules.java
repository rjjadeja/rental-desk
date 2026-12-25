package com.rentaldesk.availability.domain;

import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.ProblemException;
import java.time.Duration;
import java.time.Instant;

/** Limits of a rental period. */
public final class PeriodRules {

  private static final Duration MAX_LENGTH = Duration.ofDays(90);
  private static final Duration MAX_AHEAD = Duration.ofDays(365);
  private static final Duration PAST_TOLERANCE = Duration.ofMinutes(15);
  private static final Instant EARLIEST = Instant.parse("2000-01-01T00:00:00Z");

  private PeriodRules() {}

  /** For looking at availability, where the past is allowed. */
  public static void requireValid(RentalPeriod period, Instant now) {
    if (!period.endAt().isAfter(period.startAt())) {
      throw invalid("The end must be after the start.");
    }
    if (Duration.between(period.startAt(), period.endAt()).compareTo(MAX_LENGTH) > 0) {
      throw invalid("A rental can last at most 90 days.");
    }
    if (period.startAt().isAfter(now.plus(MAX_AHEAD))) {
      throw invalid("A rental can start at most 365 days from now.");
    }
    if (period.startAt().isBefore(EARLIEST)) {
      throw invalid("The start is too far in the past.");
    }
  }

  /** For a new or changed booking. The tolerance is for a customer who stands at the counter. */
  public static void requireBookable(RentalPeriod period, Instant now) {
    requireValid(period, now);
    if (period.startAt().isBefore(now.minus(PAST_TOLERANCE))) {
      throw new ProblemException(ErrorCode.START_IN_PAST, "The start has already passed.");
    }
  }

  public static ProblemException invalid(String detail) {
    return new ProblemException(ErrorCode.INVALID_PERIOD, detail);
  }
}
