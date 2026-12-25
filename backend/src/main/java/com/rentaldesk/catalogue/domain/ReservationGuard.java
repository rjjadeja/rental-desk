package com.rentaldesk.catalogue.domain;

import java.util.List;
import java.util.UUID;

/** What the catalogue must know about reservations before it reduces stock. */
public interface ReservationGuard {

  /** Bookings named in an error answer. */
  record BlockingBooking(UUID id, String reference) {}

  /** Takes the item lock of the lock order. */
  void lockItem(UUID itemId);

  List<BlockingBooking> bookingsBlockingItem(UUID itemId);

  List<BlockingBooking> bookingsBlockingUnit(UUID unitId);

  /** The highest quantity reserved at one moment from now on. */
  int reservedPeakFromNow(UUID itemId);
}
