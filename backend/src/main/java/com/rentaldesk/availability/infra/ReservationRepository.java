package com.rentaldesk.availability.infra;

import com.rentaldesk.availability.domain.AffectedBooking;
import com.rentaldesk.availability.domain.ReservationBlock;
import com.rentaldesk.availability.domain.ReservedPeriod;
import com.rentaldesk.availability.domain.ReservedUnit;
import com.rentaldesk.catalogue.domain.UnitCondition;
import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.tenant.domain.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Repository;

/**
 * The only code that changes the reservation tables. The names Q1 to Q8 refer to the reference
 * statements in the schema document.
 */
@Repository
@RequiredArgsConstructor
public class ReservationRepository {

  private static final int MAX_PERIODS = 10;

  private final JdbcClient jdbc;

  /** A unit of a booking that is still out with another booking. */
  public record UnitOut(UUID itemId, UUID unitId, String tag, ReservedPeriod period) {}

  /** Q1. Locks the items in the order of the database, never in an order chosen in Java. */
  public void lockItems(Collection<UUID> itemIds) {
    sql("""
    SELECT id FROM item
    WHERE tenant_id = :tenantId AND id IN (:itemIds)
    ORDER BY id
    FOR NO KEY UPDATE
    """)
        .param("itemIds", itemIds)
        .query(UUID.class)
        .list();
  }

  /**
   * Q2. Usable units without a reservation in the period, in the order in which they are given out.
   */
  public List<UUID> freeUnits(UUID itemId, ReservedPeriod period) {
    return period(
            """
            SELECT u.id
            FROM item_unit u
            WHERE u.tenant_id = :tenantId AND u.item_id = :itemId
              AND u.active AND u.condition <> 'NEEDS_REPAIR'
              AND NOT EXISTS (
                  SELECT 1 FROM unit_reservation r
                  WHERE r.tenant_id = :tenantId AND r.unit_id = u.id AND r.active
                    AND r.period && tstzrange(:from, :to, '[)'))
            ORDER BY u.tag, u.id
            """,
            period)
        .param("itemId", itemId)
        .query(UUID.class)
        .list();
  }

  /**
   * Q3. The highest quantity reserved at one moment of the period. Usage only rises where a
   * reservation starts, so the start of the period and each start inside it are enough.
   */
  public int bulkPeak(UUID itemId, ReservedPeriod period) {
    return period(
            """
            SELECT coalesce(max(used), 0) AS peak
            FROM (
                SELECT (SELECT coalesce(sum(r.quantity), 0)
                        FROM bulk_reservation r
                        WHERE r.tenant_id = :tenantId AND r.item_id = :itemId AND r.active
                          AND r.period @> p.at) AS used
                FROM (
                    SELECT CAST(:from AS timestamptz) AS at
                    UNION
                    SELECT lower(s.period)
                    FROM bulk_reservation s
                    WHERE s.tenant_id = :tenantId AND s.item_id = :itemId AND s.active
                      AND s.period && tstzrange(:from, :to, '[)') AND lower(s.period) > :from
                ) p
            ) usage
            """,
            period)
        .param("itemId", itemId)
        .query(Integer.class)
        .single();
  }

  public void insertUnit(UUID bookingId, UUID lineId, UUID unitId, ReservedPeriod period) {
    period(
            """
            INSERT INTO unit_reservation
                (id, tenant_id, unit_id, booking_id, booking_line_id, period)
            VALUES (:id, :tenantId, :unitId, :bookingId, :lineId, tstzrange(:from, :to, '[)'))
            """,
            period)
        .param("id", UUID.randomUUID())
        .param("unitId", unitId)
        .param("bookingId", bookingId)
        .param("lineId", lineId)
        .update();
  }

  public void insertBulk(
      UUID bookingId, UUID lineId, UUID itemId, int quantity, ReservedPeriod period) {
    period(
            """
            INSERT INTO bulk_reservation
                (id, tenant_id, item_id, booking_id, booking_line_id, quantity, period)
            VALUES (:id, :tenantId, :itemId, :bookingId, :lineId, :quantity,
                tstzrange(:from, :to, '[)'))
            """,
            period)
        .param("id", UUID.randomUUID())
        .param("itemId", itemId)
        .param("bookingId", bookingId)
        .param("lineId", lineId)
        .param("quantity", quantity)
        .update();
  }

  /**
   * Q4 and Q5. Moves the end of the reservations of a booking to a new rental end plus buffer. A
   * unit never runs into its next reservation. Counted stock has no such limit, because the goods
   * really are out.
   */
  public void moveEnd(UUID bookingId, Instant rentalEnd) {
    sql("""
    UPDATE unit_reservation r
    SET period = tstzrange(lower(r.period), least(
            CAST(:rentalEnd AS timestamptz) + make_interval(hours => l.buffer_hours),
            (SELECT min(lower(n.period))
             FROM unit_reservation n
             WHERE n.tenant_id = :tenantId AND n.unit_id = r.unit_id AND n.active
               AND n.id <> r.id AND lower(n.period) >= upper(r.period))), '[)')
    FROM booking_line l
    WHERE r.tenant_id = :tenantId AND r.booking_id = :bookingId AND r.active
      AND l.tenant_id = r.tenant_id AND l.id = r.booking_line_id
    """)
        .param("bookingId", bookingId)
        .param("rentalEnd", Sql.time(rentalEnd))
        .update();
    sql("""
    UPDATE bulk_reservation r
    SET period = tstzrange(lower(r.period),
        CAST(:rentalEnd AS timestamptz) + make_interval(hours => l.buffer_hours), '[)')
    FROM booking_line l
    WHERE r.tenant_id = :tenantId AND r.booking_id = :bookingId AND r.active
      AND l.tenant_id = r.tenant_id AND l.id = r.booking_line_id
    """)
        .param("bookingId", bookingId)
        .param("rentalEnd", Sql.time(rentalEnd))
        .update();
  }

  /** Q8. Lets the reservations of a booking start earlier. */
  public void moveStart(UUID bookingId, Instant start) {
    sql("""
    UPDATE unit_reservation SET period = tstzrange(:start, upper(period), '[)')
    WHERE tenant_id = :tenantId AND booking_id = :bookingId AND active
      AND lower(period) > :start
    """)
        .param("bookingId", bookingId)
        .param("start", Sql.time(start))
        .update();
    sql("""
    UPDATE bulk_reservation SET period = tstzrange(:start, upper(period), '[)')
    WHERE tenant_id = :tenantId AND booking_id = :bookingId AND active
      AND lower(period) > :start
    """)
        .param("bookingId", bookingId)
        .param("start", Sql.time(start))
        .update();
  }

  /** Frees everything a booking holds. The rows stay as history. */
  public void release(UUID bookingId) {
    sql("""
    UPDATE unit_reservation SET active = false
    WHERE tenant_id = :tenantId AND booking_id = :bookingId AND active
    """)
        .param("bookingId", bookingId)
        .update();
    sql("""
    UPDATE bulk_reservation SET active = false
    WHERE tenant_id = :tenantId AND booking_id = :bookingId AND active
    """)
        .param("bookingId", bookingId)
        .update();
  }

  public void releaseUnits(UUID lineId, Collection<UUID> unitIds) {
    sql("""
    UPDATE unit_reservation SET active = false
    WHERE tenant_id = :tenantId AND booking_line_id = :lineId AND active
      AND unit_id IN (:unitIds)
    """)
        .param("lineId", lineId)
        .param("unitIds", unitIds)
        .update();
  }

  public List<ReservedUnit> reservedUnits(UUID bookingId) {
    return sql("""
    SELECT r.booking_line_id, u.item_id, u.id, u.tag, u.condition
    FROM unit_reservation r
    JOIN item_unit u ON u.tenant_id = r.tenant_id AND u.id = r.unit_id
    WHERE r.tenant_id = :tenantId AND r.booking_id = :bookingId AND r.active
    ORDER BY u.tag, u.id
    """)
        .param("bookingId", bookingId)
        .query((row, index) ->
            new ReservedUnit(
                Sql.uuid(row, "booking_line_id"),
                Sql.uuid(row, "item_id"),
                Sql.uuid(row, "id"),
                row.getString("tag"),
                UnitCondition.valueOf(row.getString("condition"))))
        .list();
  }

  /** Q6. Units of a booking that are still out with another booking. */
  public List<UnitOut> unitsOutElsewhere(UUID bookingId) {
    return sql("""
    SELECT u.item_id, u.id, u.tag, lower(other.period) AS start_at, upper(other.period) AS end_at
    FROM unit_reservation mine
    JOIN unit_reservation other
      ON other.tenant_id = mine.tenant_id AND other.unit_id = mine.unit_id
     AND other.active AND other.booking_id <> mine.booking_id
    JOIN booking b ON b.tenant_id = other.tenant_id AND b.id = other.booking_id
     AND b.status = 'HANDED_OVER'
    JOIN item_unit u ON u.tenant_id = mine.tenant_id AND u.id = mine.unit_id
    WHERE mine.tenant_id = :tenantId AND mine.booking_id = :bookingId AND mine.active
    ORDER BY u.tag, u.id
    """)
        .param("bookingId", bookingId)
        .query((row, index) ->
            new UnitOut(
                Sql.uuid(row, "item_id"),
                Sql.uuid(row, "id"),
                row.getString("tag"),
                reservedPeriod(row)))
        .list();
  }

  /** Q7. Quantity of a counted item that customers have at this moment. */
  public int bulkQuantityOut(UUID itemId) {
    return sql("""
    SELECT coalesce(sum(l.quantity), 0) AS quantity_out
    FROM booking_line l
    JOIN booking b ON b.tenant_id = l.tenant_id AND b.id = l.booking_id
    WHERE l.tenant_id = :tenantId AND l.item_id = :itemId AND b.status = 'HANDED_OVER'
    """)
        .param("itemId", itemId)
        .query(Integer.class)
        .single();
  }

  /** Reservations of other bookings for a counted item that is out, for the error answer. */
  public List<ReservedPeriod> bulkPeriodsOut(UUID itemId) {
    return sql("""
    SELECT DISTINCT lower(r.period) AS start_at, upper(r.period) AS end_at
    FROM bulk_reservation r
    JOIN booking b ON b.tenant_id = r.tenant_id AND b.id = r.booking_id
    WHERE r.tenant_id = :tenantId AND r.item_id = :itemId AND r.active
      AND b.status = 'HANDED_OVER'
    ORDER BY start_at, end_at
    LIMIT :limit
    """)
        .param("itemId", itemId)
        .param("limit", MAX_PERIODS)
        .query((row, index) -> reservedPeriod(row))
        .list();
  }

  /** The times at which an item, or one of its units, is taken in a period. */
  public List<ReservedPeriod> takenPeriods(UUID itemId, UUID unitId, ReservedPeriod period) {
    return period(
            """
            SELECT DISTINCT start_at, end_at FROM (
                SELECT lower(r.period) AS start_at, upper(r.period) AS end_at
                FROM unit_reservation r
                JOIN item_unit u ON u.tenant_id = r.tenant_id AND u.id = r.unit_id
                WHERE r.tenant_id = :tenantId AND u.item_id = :itemId AND r.active
                  AND (CAST(:unitId AS uuid) IS NULL OR r.unit_id = :unitId)
                  AND r.period && tstzrange(:from, :to, '[)')
                UNION ALL
                SELECT lower(b.period), upper(b.period)
                FROM bulk_reservation b
                WHERE b.tenant_id = :tenantId AND b.item_id = :itemId AND b.active
                  AND b.period && tstzrange(:from, :to, '[)')
            ) taken
            ORDER BY start_at, end_at
            LIMIT :limit
            """,
            period)
        .param("itemId", itemId)
        .param("unitId", unitId)
        .param("limit", MAX_PERIODS)
        .query((row, index) -> reservedPeriod(row))
        .list();
  }

  /** Reservations of an item that touch a period, for the calendar. */
  public List<ReservationBlock> blocks(UUID itemId, ReservedPeriod period, Instant now) {
    return period(
            """
            SELECT b.id, b.reference, c.name, b.status, r.unit_id, r.quantity,
                lower(r.period) AS start_at, coalesce(b.returned_at, b.end_at) AS rental_end,
                upper(r.period) AS end_at,
                (b.status = 'HANDED_OVER' AND b.end_at < :now) AS overdue
            FROM (
                SELECT ur.booking_id, ur.unit_id, 1 AS quantity, ur.period
                FROM unit_reservation ur
                JOIN item_unit u ON u.tenant_id = ur.tenant_id AND u.id = ur.unit_id
                WHERE ur.tenant_id = :tenantId AND u.item_id = :itemId AND ur.active
                UNION ALL
                SELECT br.booking_id, NULL, br.quantity, br.period
                FROM bulk_reservation br
                WHERE br.tenant_id = :tenantId AND br.item_id = :itemId AND br.active
            ) r
            JOIN booking b ON b.tenant_id = :tenantId AND b.id = r.booking_id
            JOIN customer c ON c.tenant_id = b.tenant_id AND c.id = b.customer_id
            WHERE r.period && tstzrange(:from, :to, '[)')
            ORDER BY start_at, b.reference, r.unit_id
            """,
            period)
        .param("itemId", itemId)
        .param("now", Sql.time(now))
        .query((row, index) ->
            new ReservationBlock(
                Sql.uuid(row, "id"),
                row.getString("reference"),
                row.getString("name"),
                row.getString("status"),
                Sql.uuid(row, "unit_id"),
                row.getInt("quantity"),
                Sql.instant(row, "start_at"),
                Sql.instant(row, "rental_end"),
                Sql.instant(row, "end_at"),
                row.getBoolean("overdue")))
        .list();
  }

  /** Bookings that start soon and need a unit or counted item that a late booking still has. */
  public List<AffectedBooking> affectedBy(UUID bookingId, Instant now, Instant startsBefore) {
    return sql("""
    SELECT DISTINCT b.id, b.reference, b.start_at, i.name
    FROM (
        SELECT other.booking_id, u.item_id
        FROM unit_reservation mine
        JOIN unit_reservation other ON other.tenant_id = mine.tenant_id
         AND other.unit_id = mine.unit_id AND other.active
         AND other.booking_id <> mine.booking_id
        JOIN item_unit u ON u.tenant_id = mine.tenant_id AND u.id = mine.unit_id
        WHERE mine.tenant_id = :tenantId AND mine.booking_id = :bookingId AND mine.active
        UNION ALL
        SELECT other.booking_id, mine.item_id
        FROM bulk_reservation mine
        JOIN bulk_reservation other ON other.tenant_id = mine.tenant_id
         AND other.item_id = mine.item_id AND other.active
         AND other.booking_id <> mine.booking_id
        WHERE mine.tenant_id = :tenantId AND mine.booking_id = :bookingId AND mine.active
    ) needed
    JOIN booking b ON b.tenant_id = :tenantId AND b.id = needed.booking_id
    JOIN item i ON i.tenant_id = b.tenant_id AND i.id = needed.item_id
    WHERE b.status IN ('HOLD', 'CONFIRMED') AND b.start_at <= :startsBefore AND b.end_at > :now
    ORDER BY b.start_at, b.reference, i.name
    LIMIT 10
    """)
        .param("bookingId", bookingId)
        .param("now", Sql.time(now))
        .param("startsBefore", Sql.time(startsBefore))
        .query((row, index) ->
            new AffectedBooking(
                Sql.uuid(row, "id"),
                row.getString("reference"),
                Sql.instant(row, "start_at"),
                row.getString("name")))
        .list();
  }

  private StatementSpec sql(String statement) {
    return jdbc.sql(statement).param("tenantId", TenantContext.tenantId());
  }

  private StatementSpec period(String statement, ReservedPeriod period) {
    return sql(statement).param("from", Sql.time(period.from())).param("to", Sql.time(period.to()));
  }

  private static ReservedPeriod reservedPeriod(ResultSet row) throws SQLException {
    return new ReservedPeriod(Sql.instant(row, "start_at"), Sql.instant(row, "end_at"));
  }
}
