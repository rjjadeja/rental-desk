package com.rentaldesk.booking.domain;

import java.math.BigDecimal;

public record PricedLine(BigDecimal rate, BigDecimal deposit, int quantity) {}
