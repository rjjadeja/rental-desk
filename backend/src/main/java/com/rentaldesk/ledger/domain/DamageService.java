package com.rentaldesk.ledger.domain;

import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.ledger.infra.DamageReportRepository;
import com.rentaldesk.tenant.domain.TenantContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Damage reports with their charges and photos. Runs in the transaction of the booking service. */
@Service
@RequiredArgsConstructor
public class DamageService {

  private final DamageReportRepository reports;
  private final PhotoStore photos;
  private final LedgerService ledger;
  private final JdbcClient jdbc;
  private final TimeSource time;

  /** A damage report that was checked against the booking. */
  public record NewReport(
      UUID bookingId,
      UUID lineId,
      UUID unitId,
      String note,
      BigDecimal charge,
      List<UUID> photoIds,
      String idempotencyKey) {}

  /** A report as it is shown in the booking. */
  public record ReportView(
      UUID id,
      UUID lineId,
      String itemName,
      UUID unitId,
      String unitTag,
      String note,
      BigDecimal charge,
      List<PhotoInfo> photos,
      String recordedBy,
      Instant createdAt) {}

  public UUID record(NewReport input) {
    DamageReport report =
        reports.saveAndFlush(
            DamageReport.create(
                input.bookingId(),
                input.lineId(),
                input.unitId(),
                input.note(),
                input.charge(),
                TenantContext.actor().userId(),
                time.now()));
    if (!input.photoIds().isEmpty()
        && photos.attach(report.getId(), input.photoIds()) != input.photoIds().size()) {
      throw new ProblemException(
          ErrorCode.PHOTO_NOT_USABLE, "A photo is unknown or already belongs to a report.");
    }
    ledger.record(
        new Payment.Entry(
            input.bookingId(),
            PaymentType.DAMAGE_DEDUCTION,
            input.charge(),
            null,
            null,
            report.getId(),
            input.idempotencyKey()));
    return report.getId();
  }

  public List<ReportView> ofBooking(UUID bookingId) {
    List<ReportView> found =
        jdbc.sql(
                """
                SELECT d.id, d.booking_line_id, i.name AS item_name, d.unit_id, n.tag, d.note,
                    d.charge, u.name AS recorded_by, d.created_at
                FROM damage_report d
                JOIN booking_line l ON l.tenant_id = d.tenant_id AND l.id = d.booking_line_id
                JOIN item i ON i.tenant_id = l.tenant_id AND i.id = l.item_id
                JOIN app_user u ON u.tenant_id = d.tenant_id AND u.id = d.recorded_by
                LEFT JOIN item_unit n ON n.tenant_id = d.tenant_id AND n.id = d.unit_id
                WHERE d.tenant_id = :tenantId AND d.booking_id = :bookingId
                ORDER BY d.created_at, d.id
                """)
            .param("tenantId", TenantContext.tenantId())
            .param("bookingId", bookingId)
            .query((row, index) ->
                new ReportView(
                    Sql.uuid(row, "id"),
                    Sql.uuid(row, "booking_line_id"),
                    row.getString("item_name"),
                    Sql.uuid(row, "unit_id"),
                    row.getString("tag"),
                    row.getString("note"),
                    row.getBigDecimal("charge"),
                    List.of(),
                    row.getString("recorded_by"),
                    Sql.instant(row, "created_at")))
            .list();
    if (found.isEmpty()) {
      return found;
    }
    Map<UUID, List<PhotoInfo>> photosByReport =
        photos.ofReports(found.stream().map(ReportView::id).toList()).stream()
            .collect(Collectors.groupingBy(PhotoInfo::damageReportId));
    return found.stream()
        .map(report ->
            new ReportView(
                report.id(),
                report.lineId(),
                report.itemName(),
                report.unitId(),
                report.unitTag(),
                report.note(),
                report.charge(),
                photosByReport.getOrDefault(report.id(), List.of()),
                report.recordedBy(),
                report.createdAt()))
        .toList();
  }
}
