package com.rentaldesk.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.rentaldesk.ledger.domain.LateFeeCalculator;
import com.rentaldesk.tenant.domain.LateFeeRule;
import com.rentaldesk.tenant.domain.LateFeeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class LateFeeCalculatorTest {

  private static final Instant END = OffsetDateTime.parse("2027-01-16T18:00:00+05:30").toInstant();
  private static final int GRACE_MINUTES = 60;

  @ParameterizedTest
  @CsvSource({
    "2027-01-16T17:00:00+05:30, 0, 0.00",
    "2027-01-16T19:00:00+05:30, 0, 0.00",
    "2027-01-16T19:00:01+05:30, 1, 2200.00",
    "2027-01-17T18:00:00+05:30, 1, 2200.00",
    "2027-01-17T18:00:01+05:30, 2, 4400.00",
    "2027-01-18T09:30:00+05:30, 2, 4400.00"
  })
  void followsTheTableOfTheDesign(String returned, int lateDays, String fee) {
    int days =
        LateFeeCalculator.lateDays(END, OffsetDateTime.parse(returned).toInstant(), GRACE_MINUTES);

    assertThat(days).isEqualTo(lateDays);
    assertThat(fee(LateFeeType.PERCENT_OF_DAILY_RATE, "100.00", "2200.00", days)).isEqualTo(fee);
  }

  @ParameterizedTest
  @CsvSource({
    "NONE, 0.00, 2200.00, 3, 0.00",
    "FLAT_PER_DAY, 250.00, 2200.00, 3, 750.00",
    "PERCENT_OF_DAILY_RATE, 12.50, 333.33, 1, 41.67",
    "PERCENT_OF_DAILY_RATE, 150.00, 2200.00, 2, 6600.00"
  })
  void supportsEveryRule(LateFeeType type, String value, String daily, int days, String fee) {
    assertThat(fee(type, value, daily, days)).isEqualTo(fee);
  }

  private static BigDecimal fee(LateFeeType type, String value, String daily, int days) {
    return LateFeeCalculator.fee(
        new LateFeeRule(type, new BigDecimal(value), GRACE_MINUTES), new BigDecimal(daily), days);
  }
}
