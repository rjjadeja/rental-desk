package com.rentaldesk.report.infra;

import com.rentaldesk.catalogue.domain.ItemKind;
import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.report.domain.RevenueFigures;
import com.rentaldesk.tenant.domain.TenantContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Sums for the reports of the owner. */
@Repository
@RequiredArgsConstructor
public class ReportQueries {

  private final JdbcClient jdbc;

  /** Rented time of one item in a range, in seconds times quantity. */
  public record Usage(
      UUID itemId, String name, ItemKind kind, int stock, long bookedSeconds, long bookings) {}

  /**
   * Figures by month.
   *
   * @param bounds the start of every month and the end of the last one, ascending
   * @return the figures by position of the month; months without any are absent
   */
  public Map<Integer, RevenueFigures> revenue(List<Instant> bounds) {
    String array =
        bounds.stream().map(Instant::toString).collect(Collectors.joining(",", "{", "}"));
    Map<Integer, RevenueFigures> result = new HashMap<>();
    jdbc.sql(
            """
            WITH received AS (
                SELECT width_bucket(p.created_at, CAST(:bounds AS timestamptz[])) AS month,
                    sum(CASE p.type WHEN 'ADVANCE' THEN p.amount WHEN 'BALANCE' THEN p.amount
                        WHEN 'RENTAL_REFUND' THEN -p.amount ELSE 0 END) AS rental,
                    sum(CASE WHEN p.type = 'LATE_FEE' THEN p.amount ELSE 0 END) AS late_fees,
                    sum(CASE WHEN p.type = 'DAMAGE_DEDUCTION' THEN p.amount ELSE 0 END) AS damage
                FROM payment p
                WHERE p.tenant_id = :tenantId AND p.created_at >= :from AND p.created_at < :to
                GROUP BY 1),
            closed AS (
                SELECT width_bucket(b.closed_at, CAST(:bounds AS timestamptz[])) AS month,
                    sum(b.deposit_applied) AS retained, count(*) AS bookings
                FROM booking b
                WHERE b.tenant_id = :tenantId AND b.status = 'CLOSED'
                  AND b.closed_at >= :from AND b.closed_at < :to
                GROUP BY 1)
            SELECT month, coalesce(rental, 0.00) AS rental, coalesce(late_fees, 0.00) AS late_fees,
                coalesce(damage, 0.00) AS damage, coalesce(retained, 0.00) AS retained,
                coalesce(bookings, 0) AS bookings
            FROM received FULL JOIN closed USING (month)
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("bounds", array)
        .param("from", Sql.time(bounds.getFirst()))
        .param("to", Sql.time(bounds.getLast()))
        .query(row -> {
          BigDecimal rental = row.getBigDecimal("rental");
          BigDecimal retained = row.getBigDecimal("retained");
          result.put(
              row.getInt("month") - 1,
              new RevenueFigures(
                  rental,
                  retained,
                  rental.add(retained),
                  row.getBigDecimal("late_fees"),
                  row.getBigDecimal("damage"),
                  row.getLong("bookings")));
        });
    return result;
  }

  /** Rented time of every active item. The buffer after a rental does not count. */
  public List<Usage> usage(Instant from, Instant to) {
    return jdbc.sql(
            """
            SELECT i.id AS item_id, i.name, i.kind,
                CASE WHEN i.kind = 'BULK' THEN i.total_quantity ELSE (
                    SELECT count(*) FROM item_unit u
                    WHERE u.tenant_id = :tenantId AND u.item_id = i.id AND u.active
                      AND u.condition <> 'NEEDS_REPAIR') END AS stock,
                coalesce(sum(l.quantity * extract(epoch FROM
                    least(coalesce(b.returned_at, b.end_at), :to) - greatest(b.start_at, :from))), 0)
                    AS booked_seconds,
                count(b.id) AS bookings
            FROM item i
            LEFT JOIN (booking_line l
                JOIN booking b ON b.tenant_id = l.tenant_id AND b.id = l.booking_id
                 AND b.status IN ('CONFIRMED', 'HANDED_OVER', 'RETURNED', 'CLOSED')
                 AND b.start_at < :to AND coalesce(b.returned_at, b.end_at) > :from)
              ON l.tenant_id = i.tenant_id AND l.item_id = i.id
            WHERE i.tenant_id = :tenantId AND i.active
            GROUP BY i.id
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("from", Sql.time(from))
        .param("to", Sql.time(to))
        .query((row, index) ->
            new Usage(
                Sql.uuid(row, "item_id"),
                row.getString("name"),
                ItemKind.valueOf(row.getString("kind")),
                row.getInt("stock"),
                row.getBigDecimal("booked_seconds").longValue(),
                row.getLong("bookings")))
        .list();
  }
}
