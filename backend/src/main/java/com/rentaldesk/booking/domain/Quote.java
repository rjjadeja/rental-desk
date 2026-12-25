package com.rentaldesk.booking.domain;

import com.rentaldesk.common.domain.AssignedIdEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.TenantId;
import org.hibernate.type.SqlTypes;

/** The offer behind a booking that started as a quote. It has the id of the booking. */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Quote extends AssignedIdEntity {

  @Id private UUID id;
  @TenantId private UUID tenantId;
  private String sourceText;

  @JdbcTypeCode(SqlTypes.JSON)
  private String parsedJson;

  private BigDecimal total;
  private Instant validUntil;
  private boolean aiUsed;
  private UUID createdBy;
  private Instant createdAt;

  /** Where a quote came from. Text and parsed data are null when staff typed it in. */
  public record Origin(String sourceText, String parsedJson, boolean aiUsed) {

    public static final Origin NONE = new Origin(null, null, false);
  }

  static Quote of(Booking booking, Origin origin, Instant validUntil) {
    Quote quote = new Quote();
    quote.id = booking.getId();
    quote.sourceText = origin.sourceText();
    quote.parsedJson = origin.parsedJson();
    quote.aiUsed = origin.aiUsed();
    quote.createdBy = booking.getCreatedBy();
    quote.createdAt = booking.getCreatedAt();
    quote.offer(booking.getRentalTotal(), validUntil);
    return quote;
  }

  void offer(BigDecimal newTotal, Instant newValidUntil) {
    total = newTotal;
    validUntil = newValidUntil;
  }
}
