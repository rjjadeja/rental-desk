package com.rentaldesk.availability.domain;

import java.time.Instant;
import java.util.UUID;

/** A booking that needs something that is still out with a late one. */
public record AffectedBooking(UUID id, String reference, Instant startAt, String itemName) {}
