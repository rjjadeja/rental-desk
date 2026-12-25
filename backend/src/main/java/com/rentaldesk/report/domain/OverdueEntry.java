package com.rentaldesk.report.domain;

import com.rentaldesk.availability.domain.AffectedBooking;
import com.rentaldesk.booking.domain.BookingSummary;
import java.math.BigDecimal;
import java.util.List;

/** A late booking with its fee if it came back now, and the bookings that wait for its items. */
public record OverdueEntry(
    BookingSummary booking,
    int lateDays,
    BigDecimal estimatedLateFee,
    List<AffectedBooking> affectedBookings) {}
