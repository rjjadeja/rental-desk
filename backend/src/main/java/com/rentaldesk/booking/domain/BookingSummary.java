package com.rentaldesk.booking.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One row of a booking list. */
public record BookingSummary(
    UUID id,
    String reference,
    BookingStatus status,
    BookingSource source,
    CustomerRef customer,
    Instant startAt,
    Instant endAt,
    int rentalDays,
    BigDecimal rentalTotal,
    BigDecimal depositTotal,
    boolean overdue,
    Instant holdExpiresAt,
    Instant validUntil,
    String itemSummary,
    Instant createdAt) {

  /** The customer as far as a list needs it. */
  public record CustomerRef(UUID id, String name, String phone) {}
}
