package com.rentaldesk.ledger.domain;

import com.rentaldesk.common.domain.AssignedIdEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.TenantId;

/** A ledger entry. Entries are only ever added. */
@Entity
@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Payment extends AssignedIdEntity {

  @Id private UUID id;
  @TenantId private UUID tenantId;
  private UUID bookingId;

  @Enumerated(EnumType.STRING)
  private PaymentType type;

  private BigDecimal amount;

  @Enumerated(EnumType.STRING)
  private PaymentMethod method;

  private String reference;
  private UUID damageReportId;
  private UUID recordedBy;
  private String idempotencyKey;
  private Instant createdAt;

  /** What the caller knows about an entry. Method, reference and report may be null. */
  public record Entry(
      UUID bookingId,
      PaymentType type,
      BigDecimal amount,
      PaymentMethod method,
      String reference,
      UUID damageReportId,
      String idempotencyKey) {

    /** A refund or an automatic charge. */
    public static Entry of(
        UUID bookingId, PaymentType type, BigDecimal amount, PaymentMethod method) {
      return new Entry(bookingId, type, amount, method, null, null, null);
    }
  }

  static Payment of(Entry entry, UUID recordedBy, Instant now) {
    Payment payment = new Payment();
    payment.id = UUID.randomUUID();
    payment.bookingId = entry.bookingId();
    payment.type = entry.type();
    payment.amount = entry.amount();
    payment.method = entry.method();
    payment.reference = entry.reference();
    payment.damageReportId = entry.damageReportId();
    payment.recordedBy = recordedBy;
    payment.idempotencyKey = entry.idempotencyKey();
    payment.createdAt = now;
    return payment;
  }
}
