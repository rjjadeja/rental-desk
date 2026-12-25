package com.rentaldesk.booking.domain;

/** What can be done with a booking. Only the system expires one. */
public enum BookingAction {
  EDIT,
  ACCEPT,
  CONFIRM,
  HANDOVER,
  RETURN,
  CLOSE,
  CANCEL,
  ADD_PAYMENT,
  ADD_DAMAGE,
  REASSIGN_UNITS,
  EXPIRE
}
