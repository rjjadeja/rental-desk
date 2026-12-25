package com.rentaldesk.booking.domain;

import java.math.BigDecimal;

public record Totals(
    BigDecimal dailyTotal,
    BigDecimal rentalTotal,
    BigDecimal depositTotal,
    BigDecimal advanceDue) {}
