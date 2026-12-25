package com.rentaldesk.tenant.domain;

import java.math.BigDecimal;

public record LateFeeRule(LateFeeType type, BigDecimal value, int graceMinutes) {}
