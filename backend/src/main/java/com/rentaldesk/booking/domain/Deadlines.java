package com.rentaldesk.booking.domain;

import com.rentaldesk.tenant.domain.Tenant;
import java.time.Duration;
import java.time.Instant;

/** How long quotes and holds last. They end at the rental start, but give at least one hour. */
final class Deadlines {

  private static final Duration MINIMUM = Duration.ofHours(1);

  private Deadlines() {}

  static Instant quote(Tenant shop, Instant startAt, Instant now) {
    return limit(Duration.ofDays(shop.getQuoteValidDays()), startAt, now);
  }

  static Instant hold(Tenant shop, Instant startAt, Instant now) {
    return limit(Duration.ofHours(shop.getHoldHours()), startAt, now);
  }

  private static Instant limit(Duration validity, Instant startAt, Instant now) {
    Instant shortest = now.plus(MINIMUM);
    Instant latest = startAt.isAfter(shortest) ? startAt : shortest;
    Instant normal = now.plus(validity);
    return normal.isBefore(latest) ? normal : latest;
  }
}
