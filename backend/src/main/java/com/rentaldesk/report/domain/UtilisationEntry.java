package com.rentaldesk.report.domain;

import com.rentaldesk.catalogue.domain.ItemKind;
import java.util.UUID;

/** How much of the possible time an item was rented. */
public record UtilisationEntry(
    UUID itemId,
    String itemName,
    ItemKind kind,
    int capacity,
    double bookedHours,
    double capacityHours,
    double utilisationPercent,
    long bookings) {}
