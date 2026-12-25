package com.rentaldesk.availability.domain;

import com.rentaldesk.catalogue.domain.StockedItem;
import java.util.List;
import java.util.UUID;

/** A quantity of one item for one booking line. Unit ids are null when the system may choose. */
public record StockRequest(
    UUID lineId, StockedItem item, int quantity, int bufferHours, List<UUID> unitIds) {

  boolean isUnique() {
    return item.item().isUnique();
  }
}
