package com.rentaldesk.quote.domain;

import com.rentaldesk.availability.domain.PeriodRules;
import com.rentaldesk.availability.domain.RentalPeriod;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.quote.domain.ParsedEnquiry.Ambiguity;
import com.rentaldesk.quote.domain.ParsedEnquiry.Field;
import com.rentaldesk.tenant.domain.Tenant;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Checked dates of an enquiry. The period is null unless both dates are usable. */
record EnquiryDates(LocalDate start, LocalDate end, RentalPeriod period) {

  /** Keeps what is usable and adds a question for everything else. */
  static EnquiryDates check(
      ParsedEnquiry enquiry, Tenant shop, Instant now, List<Ambiguity> ambiguities) {
    LocalDate start = enquiry.startDate();
    LocalDate end = enquiry.endDate();
    if (start == null) {
      return unusable(null, "The start date is not clear.", ambiguities);
    }
    if (start.isBefore(shop.localDate(now))) {
      return unusable(null, "The start date is in the past.", ambiguities);
    }
    if (end == null) {
      return unusable(start, "The end date is not clear.", ambiguities);
    }
    if (end.isBefore(start)) {
      return unusable(start, "The end date is before the start date.", ambiguities);
    }
    RentalPeriod period = new RentalPeriod(shop.pickupOn(start), shop.returnOn(end));
    try {
      PeriodRules.requireValid(period, now);
    } catch (ProblemException e) {
      return unusable(start, e.getMessage(), ambiguities);
    }
    if (period.startAt().isBefore(now)) {
      ambiguities.add(
          new Ambiguity(Field.DATES, null, "The pickup time of the first day has already passed."));
    }
    return new EnquiryDates(start, end, period);
  }

  private static EnquiryDates unusable(
      LocalDate start, String message, List<Ambiguity> ambiguities) {
    boolean known = ambiguities.stream().anyMatch(entry -> entry.field() == Field.DATES);
    if (!known) {
      ambiguities.add(new Ambiguity(Field.DATES, null, message));
    }
    return new EnquiryDates(start, null, null);
  }
}
