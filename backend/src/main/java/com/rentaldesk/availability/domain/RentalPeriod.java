package com.rentaldesk.availability.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** The agreed rental: the start is included, the end is not. */
public record RentalPeriod(Instant startAt, Instant endAt) {

  public RentalPeriod {
    startAt = startAt.truncatedTo(ChronoUnit.MICROS);
    endAt = endAt.truncatedTo(ChronoUnit.MICROS);
  }

  /** The time the stock is blocked: the rental and the buffer that follows it. */
  public ReservedPeriod withBuffer(int bufferHours) {
    return new ReservedPeriod(startAt, endAt.plus(Duration.ofHours(bufferHours)));
  }
}
