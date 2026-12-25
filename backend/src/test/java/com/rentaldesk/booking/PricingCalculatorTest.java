package com.rentaldesk.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rentaldesk.availability.domain.RentalPeriod;
import com.rentaldesk.booking.domain.PricedLine;
import com.rentaldesk.booking.domain.PricingCalculator;
import com.rentaldesk.booking.domain.Totals;
import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.ProblemException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PricingCalculatorTest {

  private static final BigDecimal QUARTER = new BigDecimal("25.00");

  @ParameterizedTest
  @CsvSource({
    "2027-01-14T10:00, 2027-01-16T18:00, Asia/Kolkata, 3",
    "2027-01-14T10:00, 2027-01-14T18:00, Asia/Kolkata, 1",
    "2027-01-14T22:00, 2027-01-15T02:00, Asia/Kolkata, 2",
    "2027-01-14T10:00, 2027-01-16T00:00, Asia/Kolkata, 2",
    "2027-03-27T10:00, 2027-03-29T18:00, Europe/Berlin, 3",
    "2027-10-30T10:00, 2027-11-01T18:00, Europe/Berlin, 3"
  })
  void countsLocalCalendarDays(String start, String end, String zone, int days) {
    ZoneId shop = ZoneId.of(zone);
    Instant startAt = LocalDateTime.parse(start).atZone(shop).toInstant();
    Instant endAt = LocalDateTime.parse(end).atZone(shop).toInstant();

    assertThat(PricingCalculator.rentalDays(new RentalPeriod(startAt, endAt), shop))
        .isEqualTo(days);
  }

  @Test
  void pricesTheExampleOfTheDesign() {
    Totals totals =
        PricingCalculator.price(
            List.of(line("800.00", "3000.00", 2), line("600.00", "2000.00", 1)), 3, QUARTER);

    assertThat(totals)
        .isEqualTo(
            new Totals(
                new BigDecimal("2200.00"),
                new BigDecimal("6600.00"),
                new BigDecimal("8000.00"),
                new BigDecimal("1650.00")));
  }

  @Test
  void roundsTheAdvanceHalfUp() {
    Totals totals =
        PricingCalculator.price(List.of(line("333.33", "0", 1)), 1, new BigDecimal("12.50"));

    assertThat(totals.advanceDue()).isEqualTo("41.67");
  }

  @Test
  void refusesTotalsThatDoNotFitTheDatabase() {
    assertThatThrownBy(() ->
            PricingCalculator.price(List.of(line("1000000.00", "0.00", 100_000)), 90, QUARTER))
        .isInstanceOfSatisfying(
            ProblemException.class,
            problem -> assertThat(problem.code()).isEqualTo(ErrorCode.AMOUNT_TOO_LARGE));
  }

  private static PricedLine line(String rate, String deposit, int quantity) {
    return new PricedLine(new BigDecimal(rate), new BigDecimal(deposit), quantity);
  }
}
