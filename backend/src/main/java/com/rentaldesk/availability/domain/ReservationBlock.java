package com.rentaldesk.availability.domain;

import java.time.Instant;
import java.util.UUID;

/** An active reservation as it is shown in the calendar. The status is that of the booking. */
public record ReservationBlock(
    UUID bookingId,
    String reference,
    String customerName,
    String status,
    UUID unitId,
    int quantity,
    Instant from,
    Instant rentalEnd,
    Instant to,
    boolean overdue) {}
