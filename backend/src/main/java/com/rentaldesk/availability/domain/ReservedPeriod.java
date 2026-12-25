package com.rentaldesk.availability.domain;

import java.time.Instant;

/** A half open period in which stock is blocked, buffer included. */
public record ReservedPeriod(Instant from, Instant to) {

  public boolean overlaps(Instant start, Instant end) {
    return from.isBefore(end) && start.isBefore(to);
  }
}
