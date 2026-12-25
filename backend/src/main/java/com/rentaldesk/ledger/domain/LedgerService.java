package com.rentaldesk.ledger.domain;

import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.ledger.infra.PaymentRepository;
import com.rentaldesk.tenant.domain.TenantContext;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** The append only ledger. Runs in the transaction of the booking service. */
@Service
@RequiredArgsConstructor
public class LedgerService {

  private final PaymentRepository payments;
  private final JdbcClient jdbc;
  private final TimeSource time;

  /** Adds an entry. An amount of zero writes nothing. */
  public void record(Payment.Entry entry) {
    if (entry.amount().signum() == 0) {
      return;
    }
    payments.saveAndFlush(Payment.of(entry, TenantContext.actor().userId(), time.now()));
  }

  public Map<PaymentType, BigDecimal> sums(UUID bookingId) {
    Map<PaymentType, BigDecimal> sums = new EnumMap<>(PaymentType.class);
    jdbc.sql(
            """
            SELECT type, sum(amount) AS total FROM payment
            WHERE tenant_id = :tenantId AND booking_id = :bookingId
            GROUP BY type
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("bookingId", bookingId)
        .query(row -> {
          sums.put(PaymentType.valueOf(row.getString("type")), row.getBigDecimal("total"));
        });
    return sums;
  }

  public List<LedgerEntry> entries(UUID bookingId) {
    return jdbc.sql(
            """
            SELECT p.id, p.type, p.amount, p.method, p.reference, p.damage_report_id, p.created_at,
                u.name AS recorded_by
            FROM payment p
            JOIN app_user u ON u.tenant_id = p.tenant_id AND u.id = p.recorded_by
            WHERE p.tenant_id = :tenantId AND p.booking_id = :bookingId
            ORDER BY p.created_at, p.type, p.id
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("bookingId", bookingId)
        .query((row, index) -> {
          PaymentType type = PaymentType.valueOf(row.getString("type"));
          String method = row.getString("method");
          return new LedgerEntry(
              Sql.uuid(row, "id"),
              type,
              type.direction(),
              row.getBigDecimal("amount"),
              method == null ? null : PaymentMethod.valueOf(method),
              row.getString("reference"),
              Sql.uuid(row, "damage_report_id"),
              row.getString("recorded_by"),
              Sql.instant(row, "created_at"));
        })
        .list();
  }
}
