package com.rentaldesk.ledger.domain;

import com.rentaldesk.common.domain.AssignedIdEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.TenantId;

@Entity
@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DamageReport extends AssignedIdEntity {

  @Id private UUID id;
  @TenantId private UUID tenantId;
  private UUID bookingId;
  private UUID bookingLineId;
  private UUID unitId;
  private String note;
  private BigDecimal charge;
  private UUID recordedBy;
  private Instant createdAt;

  static DamageReport create(
      UUID bookingId,
      UUID lineId,
      UUID unitId,
      String note,
      BigDecimal charge,
      UUID recordedBy,
      Instant now) {
    DamageReport report = new DamageReport();
    report.id = UUID.randomUUID();
    report.bookingId = bookingId;
    report.bookingLineId = lineId;
    report.unitId = unitId;
    report.note = note;
    report.charge = charge;
    report.recordedBy = recordedBy;
    report.createdAt = now;
    return report;
  }
}
