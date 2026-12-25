package com.rentaldesk.availability.domain;

import com.rentaldesk.catalogue.domain.UnitCondition;
import java.util.UUID;

/** A unit that is reserved for a booking line. */
public record ReservedUnit(
    UUID lineId, UUID itemId, UUID unitId, String tag, UnitCondition condition) {}
