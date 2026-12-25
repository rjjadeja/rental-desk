package com.rentaldesk.booking.domain;

import com.rentaldesk.availability.domain.RentalPeriod;
import com.rentaldesk.common.domain.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Function;

/** Rental days and prices. */
public final class PricingCalculator {

  private static final BigDecimal HUNDRED = new BigDecimal("100");

  private PricingCalculator() {}

  /**
   * Local calendar days touched by the rental, first and last included. This matches how customers
   * count ("14th to 16th") and does not depend on daylight saving time.
   */
  public static int rentalDays(RentalPeriod period, ZoneId zone) {
    Instant lastMoment = period.endAt().minus(1, ChronoUnit.MICROS);
    LocalDate first = period.startAt().atZone(zone).toLocalDate();
    LocalDate last = lastMoment.atZone(zone).toLocalDate();
    return Math.toIntExact(ChronoUnit.DAYS.between(first, last) + 1);
  }

  public static Totals price(List<PricedLine> lines, int days, BigDecimal advancePercent) {
    BigDecimal daily = sum(lines, PricedLine::rate);
    BigDecimal rental = daily.multiply(BigDecimal.valueOf(days));
    BigDecimal deposit = sum(lines, PricedLine::deposit);
    BigDecimal advance = rental.multiply(advancePercent).divide(HUNDRED);
    return new Totals(storable(daily), storable(rental), storable(deposit), storable(advance));
  }

  private static BigDecimal sum(List<PricedLine> lines, Function<PricedLine, BigDecimal> amount) {
    return lines.stream()
        .map(line -> amount.apply(line).multiply(BigDecimal.valueOf(line.quantity())))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  private static BigDecimal storable(BigDecimal value) {
    return Money.requireStorable(Money.round(value));
  }
}
