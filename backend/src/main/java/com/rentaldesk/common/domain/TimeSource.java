package com.rentaldesk.common.domain;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Component;

/** Current time with the precision that PostgreSQL stores. */
@Component
public class TimeSource {

  private final Clock clock;

  public TimeSource(Clock clock) {
    this.clock = clock;
  }

  public Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MICROS);
  }
}
