package com.rentaldesk.ledger.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** A ledger entry with the name of the user who recorded it. */
public record LedgerEntry(
    UUID id,
    PaymentType type,
    PaymentType.Direction direction,
    BigDecimal amount,
    PaymentMethod method,
    String reference,
    UUID damageReportId,
    String recordedBy,
    Instant createdAt) {}
