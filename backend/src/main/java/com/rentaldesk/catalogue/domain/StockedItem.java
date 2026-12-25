package com.rentaldesk.catalogue.domain;

import java.util.UUID;

/** An item with its usable stock: units that can go out, or the counted quantity. */
public record StockedItem(Item item, int stock) {

  public UUID id() {
    return item.getId();
  }

  public String name() {
    return item.getName();
  }
}
