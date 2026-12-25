package com.rentaldesk.report.domain;

import com.rentaldesk.common.domain.Money;
import java.math.BigDecimal;

/** Money of a month or of a whole range. */
public record RevenueFigures(
    BigDecimal rentalReceived,
    BigDecimal depositRetained,
    BigDecimal total,
    BigDecimal lateFeesCharged,
    BigDecimal damageCharged,
    long bookingsClosed) {

  static final RevenueFigures ZERO =
      new RevenueFigures(Money.ZERO, Money.ZERO, Money.ZERO, Money.ZERO, Money.ZERO, 0);

  RevenueFigures plus(RevenueFigures other) {
    return new RevenueFigures(
        rentalReceived.add(other.rentalReceived),
        depositRetained.add(other.depositRetained),
        total.add(other.total),
        lateFeesCharged.add(other.lateFeesCharged),
        damageCharged.add(other.damageCharged),
        bookingsClosed + other.bookingsClosed);
  }
}
