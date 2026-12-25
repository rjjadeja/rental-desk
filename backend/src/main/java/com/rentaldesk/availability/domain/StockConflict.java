package com.rentaldesk.availability.domain;

import java.util.List;
import java.util.UUID;

/** Why an item, or one chosen unit of it, does not fit. */
public record StockConflict(
    UUID itemId,
    String itemName,
    UUID unitId,
    String unitTag,
    int requested,
    int available,
    List<ReservedPeriod> periods) {}
