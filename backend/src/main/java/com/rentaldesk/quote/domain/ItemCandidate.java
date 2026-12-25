package com.rentaldesk.quote.domain;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.util.UUID;

/** An item that may be meant by a phrase. The score is between 0 and 1. */
public record ItemCandidate(
    UUID itemId, String name, @JsonFormat(shape = JsonFormat.Shape.NUMBER) BigDecimal score) {}
