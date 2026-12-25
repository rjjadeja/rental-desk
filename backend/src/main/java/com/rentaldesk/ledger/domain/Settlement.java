package com.rentaldesk.ledger.domain;

import java.math.BigDecimal;

/** The money figures of a booking, calculated from the ledger. */
public record Settlement(
    BigDecimal rentalTotal,
    BigDecimal lateFee,
    BigDecimal damage,
    BigDecimal totalDue,
    BigDecimal rentalPaid,
    BigDecimal outstanding,
    BigDecimal depositReceived,
    BigDecimal depositRefunded,
    BigDecimal depositApplied,
    BigDecimal depositHeld,
    BigDecimal depositToApply,
    BigDecimal depositToRefund,
    BigDecimal shortfall,
    BigDecimal writtenOff) {}
