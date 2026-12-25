package com.rentaldesk.booking.domain;

public enum BookingStatus {
  QUOTE,
  HOLD,
  CONFIRMED,
  HANDED_OVER,
  RETURNED,
  CLOSED,
  CANCELLED,
  EXPIRED;

  /** No further change of any kind is possible. */
  public boolean isFinal() {
    return this == CLOSED || this == CANCELLED || this == EXPIRED;
  }
}
