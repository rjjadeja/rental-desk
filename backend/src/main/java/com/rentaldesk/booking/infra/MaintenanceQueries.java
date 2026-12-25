package com.rentaldesk.booking.infra;

import com.rentaldesk.common.infra.Sql;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Finds bookings that maintenance has to look at. The jobs search across shops; each result is then
 * processed for its own shop only.
 */
@Repository
@RequiredArgsConstructor
public class MaintenanceQueries {

  private final JdbcClient jdbc;

  /** A booking with its shop. */
  public record Candidate(UUID tenantId, UUID bookingId) {}

  /** The longest overdue come first, so that a full run never leaves one waiting for ever. */
  public List<Candidate> pastDeadline(Instant now, int limit) {
    return jdbc.sql(
            """
            SELECT b.tenant_id, b.id AS booking_id, b.hold_expires_at AS deadline FROM booking b
            WHERE b.status = 'HOLD' AND b.hold_expires_at <= :now
            UNION ALL
            SELECT b.tenant_id, b.id, q.valid_until FROM booking b
            JOIN quote q ON q.tenant_id = b.tenant_id AND q.id = b.id
            WHERE b.status = 'QUOTE' AND q.valid_until <= :now
            ORDER BY deadline
            LIMIT :limit
            """)
        .param("now", Sql.time(now))
        .param("limit", limit)
        .query(Candidate.class)
        .list();
  }

  /** Overdue bookings with a reservation that ends soon, or that were never flagged. */
  public List<Candidate> overdue(Instant now, Instant soon) {
    return jdbc.sql(
            """
            SELECT b.tenant_id, b.id AS booking_id FROM booking b
            WHERE b.status = 'HANDED_OVER' AND b.end_at < :now
              AND (b.overdue_flagged_at IS NULL OR EXISTS (
                  SELECT 1 FROM booking_line l
                  LEFT JOIN unit_reservation u ON u.tenant_id = l.tenant_id
                   AND u.booking_line_id = l.id AND u.active
                  LEFT JOIN bulk_reservation k ON k.tenant_id = l.tenant_id
                   AND k.booking_line_id = l.id AND k.active
                  WHERE l.tenant_id = b.tenant_id AND l.booking_id = b.id
                    AND upper(coalesce(u.period, k.period))
                        < CAST(:soon AS timestamptz) + make_interval(hours => l.buffer_hours)))
            ORDER BY b.end_at
            """)
        .param("now", Sql.time(now))
        .param("soon", Sql.time(soon))
        .query(Candidate.class)
        .list();
  }

  public List<Candidate> staleHoldsWith(UUID tenantId, Collection<UUID> itemIds, Instant now) {
    return jdbc.sql(
            """
            SELECT b.tenant_id, b.id AS booking_id FROM booking b
            WHERE b.tenant_id = :tenantId AND b.status = 'HOLD' AND b.hold_expires_at <= :now
              AND EXISTS (SELECT 1 FROM booking_line l
                  WHERE l.tenant_id = :tenantId AND l.booking_id = b.id AND l.item_id IN (:itemIds))
            """)
        .param("tenantId", tenantId)
        .param("itemIds", itemIds)
        .param("now", Sql.time(now))
        .query(Candidate.class)
        .list();
  }

  public List<Candidate> overdueWith(
      UUID tenantId, Collection<UUID> itemIds, Instant now, Instant soon) {
    return jdbc.sql(
            """
            SELECT b.tenant_id, b.id AS booking_id FROM booking b
            WHERE b.tenant_id = :tenantId AND b.status = 'HANDED_OVER' AND b.end_at < :now
              AND EXISTS (SELECT 1 FROM booking_line l
                  LEFT JOIN unit_reservation u ON u.tenant_id = l.tenant_id
                   AND u.booking_line_id = l.id AND u.active
                  LEFT JOIN bulk_reservation k ON k.tenant_id = l.tenant_id
                   AND k.booking_line_id = l.id AND k.active
                  WHERE l.tenant_id = :tenantId AND l.booking_id = b.id AND l.item_id IN (:itemIds)
                    AND upper(coalesce(u.period, k.period))
                        < CAST(:soon AS timestamptz) + make_interval(hours => l.buffer_hours))
            """)
        .param("tenantId", tenantId)
        .param("itemIds", itemIds)
        .param("now", Sql.time(now))
        .param("soon", Sql.time(soon))
        .query(Candidate.class)
        .list();
  }
}
