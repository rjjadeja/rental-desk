package com.rentaldesk.booking.infra;

import com.rentaldesk.booking.domain.BookingSource;
import com.rentaldesk.booking.domain.BookingStatus;
import com.rentaldesk.booking.domain.BookingSummary;
import com.rentaldesk.common.domain.PageQuery;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.tenant.domain.LateFeeRule;
import com.rentaldesk.tenant.domain.LateFeeType;
import com.rentaldesk.tenant.domain.TenantContext;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Repository;

/** Lists of bookings with customer, quote validity and items in one statement. */
@Repository
@RequiredArgsConstructor
public class BookingQueries {

  private static final String SUMMARY =
      """
      SELECT b.id, b.reference, b.status, b.source, b.start_at, b.end_at, b.rental_days,
          b.rental_total, b.deposit_total, b.hold_expires_at, b.created_at,
          b.daily_total, b.late_fee_type, b.late_fee_value, b.late_grace_minutes,
          c.id AS customer_id, c.name AS customer_name, c.phone AS customer_phone,
          q.valid_until,
          (SELECT string_agg(l.quantity || ' x ' || i.name, ', ' ORDER BY i.name, i.id)
           FROM booking_line l
           JOIN item i ON i.tenant_id = l.tenant_id AND i.id = l.item_id
           WHERE l.tenant_id = :tenantId AND l.booking_id = b.id) AS item_summary
      FROM booking b
      JOIN customer c ON c.tenant_id = b.tenant_id AND c.id = b.customer_id
      LEFT JOIN quote q ON q.tenant_id = b.tenant_id AND q.id = b.id
      WHERE b.tenant_id = :tenantId
      """;

  private static final String FILTER =
      """
       AND b.status IN (:statuses)
       AND (CAST(:customerId AS uuid) IS NULL OR b.customer_id = :customerId)
       AND (lower(b.reference) LIKE :pattern OR lower(c.name) LIKE :pattern)
       AND (CAST(:endsAfter AS timestamptz) IS NULL OR b.end_at > :endsAfter)
       AND (CAST(:startsBefore AS timestamptz) IS NULL OR b.start_at < :startsBefore)
      """;

  private final JdbcClient jdbc;
  private final TimeSource time;

  /** Search conditions. Null means any. */
  public record Filter(
      List<BookingStatus> statuses,
      UUID customerId,
      String text,
      Instant endsAfter,
      Instant startsBefore) {}

  /** Order of the list. */
  public enum Order {
    START_ASC("b.start_at, b.id"),
    START_DESC("b.start_at DESC, b.id"),
    CREATED_DESC("b.created_at DESC, b.id");

    private final String sql;

    Order(String sql) {
      this.sql = sql;
    }
  }

  public BookingSummary summary(UUID id) {
    return jdbc.sql(SUMMARY + " AND b.id = :id")
        .param("tenantId", TenantContext.tenantId())
        .param("id", id)
        .query(mapper())
        .single();
  }

  public List<BookingSummary> list(Filter filter, Order order, PageQuery page) {
    return filtered(
            SUMMARY + FILTER + " ORDER BY " + order.sql + " LIMIT :size OFFSET :offset", filter)
        .param("size", page.size())
        .param("offset", page.offset())
        .query(mapper())
        .list();
  }

  public long count(Filter filter) {
    return filtered(
            """
            SELECT count(*) FROM booking b
            JOIN customer c ON c.tenant_id = b.tenant_id AND c.id = b.customer_id
            WHERE b.tenant_id = :tenantId
            """
                + FILTER,
            filter)
        .query(Long.class)
        .single();
  }

  private StatementSpec filtered(String sql, Filter filter) {
    List<BookingStatus> statuses =
        filter.statuses() == null || filter.statuses().isEmpty()
            ? List.of(BookingStatus.values())
            : filter.statuses();
    return jdbc.sql(sql)
        .param("tenantId", TenantContext.tenantId())
        .param("statuses", statuses.stream().map(Enum::name).toList())
        .param("customerId", filter.customerId())
        .param("pattern", Sql.contains(filter.text() == null ? "" : filter.text()))
        .param("endsAfter", Sql.time(filter.endsAfter()))
        .param("startsBefore", Sql.time(filter.startsBefore()));
  }

  /** Confirmed bookings to hand over until a day, also those whose start has passed. */
  public List<BookingSummary> dueHandovers(Instant until) {
    return jdbc.sql(SUMMARY + " AND b.status = 'CONFIRMED' AND b.start_at <= :until")
        .param("tenantId", TenantContext.tenantId())
        .param("until", Sql.time(until))
        .query(mapper())
        .list();
  }

  public List<BookingSummary> dueReturns(Instant from, Instant until) {
    return jdbc.sql(
            SUMMARY + " AND b.status = 'HANDED_OVER' AND b.end_at >= :from AND b.end_at <= :until")
        .param("tenantId", TenantContext.tenantId())
        .param("from", Sql.time(from))
        .param("until", Sql.time(until))
        .query(mapper())
        .list();
  }

  /** An overdue booking with what is needed to compute its late fee. */
  public record Overdue(BookingSummary booking, BigDecimal dailyTotal, LateFeeRule lateFeeRule) {}

  /** Bookings that should be back by now, longest overdue first. */
  public List<Overdue> overdue(Instant now, PageQuery page) {
    RowMapper<BookingSummary> summary = mapper();
    return jdbc.sql(
            SUMMARY
                + " AND b.status = 'HANDED_OVER' AND b.end_at < :now"
                + " ORDER BY b.end_at, b.id LIMIT :size OFFSET :offset")
        .param("tenantId", TenantContext.tenantId())
        .param("now", Sql.time(now))
        .param("size", page.size())
        .param("offset", page.offset())
        .query((row, index) ->
            new Overdue(
                summary.mapRow(row, index),
                row.getBigDecimal("daily_total"),
                new LateFeeRule(
                    LateFeeType.valueOf(row.getString("late_fee_type")),
                    row.getBigDecimal("late_fee_value"),
                    row.getInt("late_grace_minutes"))))
        .list();
  }

  public long countOverdue(Instant now) {
    return jdbc.sql(
            """
            SELECT count(*) FROM booking
            WHERE tenant_id = :tenantId AND status = 'HANDED_OVER' AND end_at < :now
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("now", Sql.time(now))
        .query(Long.class)
        .single();
  }

  private RowMapper<BookingSummary> mapper() {
    Instant now = time.now();
    return (row, index) -> map(row, now);
  }

  private static BookingSummary map(ResultSet row, Instant now) throws SQLException {
    BookingStatus status = BookingStatus.valueOf(row.getString("status"));
    Instant endAt = Sql.instant(row, "end_at");
    return new BookingSummary(
        Sql.uuid(row, "id"),
        row.getString("reference"),
        status,
        BookingSource.valueOf(row.getString("source")),
        new BookingSummary.CustomerRef(
            Sql.uuid(row, "customer_id"),
            row.getString("customer_name"),
            row.getString("customer_phone")),
        Sql.instant(row, "start_at"),
        endAt,
        row.getInt("rental_days"),
        row.getBigDecimal("rental_total"),
        row.getBigDecimal("deposit_total"),
        status == BookingStatus.HANDED_OVER && endAt.isBefore(now),
        Sql.instant(row, "hold_expires_at"),
        Sql.instant(row, "valid_until"),
        row.getString("item_summary"),
        Sql.instant(row, "created_at"));
  }
}
