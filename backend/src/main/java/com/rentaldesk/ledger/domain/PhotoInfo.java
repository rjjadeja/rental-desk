package com.rentaldesk.ledger.domain;

import java.util.UUID;

/** A stored photo without its content. */
public record PhotoInfo(UUID id, UUID damageReportId, String contentType, int byteSize) {}
