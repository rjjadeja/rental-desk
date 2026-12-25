package com.rentaldesk.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** A running clock that starts at a fixed moment and can be moved. */
public final class MutableClock extends Clock {

  /** Tuesday, 09:30 in Kolkata, half an hour before the default pickup time. */
  public static final Instant START = Instant.parse("2027-01-05T04:00:00Z");

  private volatile Duration offset = Duration.ZERO;

  public MutableClock() {
    reset();
  }

  public void reset() {
    set(START);
  }

  public void set(Instant now) {
    offset = Duration.between(Instant.now(), now);
  }

  public void advance(Duration duration) {
    offset = offset.plus(duration);
  }

  @Override
  public Instant instant() {
    return Instant.now().plus(offset);
  }

  @Override
  public ZoneId getZone() {
    return ZoneOffset.UTC;
  }

  @Override
  public Clock withZone(ZoneId zone) {
    return this;
  }
}
