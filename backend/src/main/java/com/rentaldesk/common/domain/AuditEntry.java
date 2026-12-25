package com.rentaldesk.common.domain;

import com.rentaldesk.tenant.domain.Actor;
import java.time.Instant;
import java.util.Map;

public record AuditEntry(
    long id,
    String action,
    Actor.Type actorType,
    String actorName,
    Map<String, Object> detail,
    Instant createdAt) {}
