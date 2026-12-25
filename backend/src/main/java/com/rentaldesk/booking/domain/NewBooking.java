package com.rentaldesk.booking.domain;

import com.rentaldesk.availability.domain.RentalPeriod;
import com.rentaldesk.customer.domain.CustomerDetails;
import java.util.List;
import java.util.UUID;

/** A request for a quote or a hold. Exactly one of customer id and new customer is set. */
public record NewBooking(
    BookingSource source,
    UUID customerId,
    CustomerDetails newCustomer,
    RentalPeriod period,
    List<LineRequest> lines,
    String notes,
    String idempotencyKey) {

  /** Unit ids are null when the system may choose. */
  public record LineRequest(UUID itemId, int quantity, List<UUID> unitIds) {}
}
