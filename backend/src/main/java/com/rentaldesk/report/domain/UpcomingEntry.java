package com.rentaldesk.report.domain;

import com.rentaldesk.booking.domain.BookingSummary;
import java.time.Instant;

/** A handover or return that is due soon. */
public record UpcomingEntry(Type type, Instant dueAt, boolean late, BookingSummary booking) {

  /** What has to be done. */
  public enum Type {
    HANDOVER,
    RETURN
  }
}
