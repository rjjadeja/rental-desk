package com.rentaldesk.availability.infra;

import com.rentaldesk.availability.domain.ReservedPeriod;
import com.rentaldesk.catalogue.domain.ReservationGuard;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.tenant.domain.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Answers the questions of the catalogue about reservations. */
@Component
@RequiredArgsConstructor
class CatalogueReservationGuard implements ReservationGuard {

  /** Longer than any reservation can reach into the future. */
  private static final Duration HORIZON = Duration.ofDays(3650);

  private final ReservationRepository reservations;
  private final JdbcClient jdbc;
  private final TimeSource time;

  @Override
  public void lockItem(UUID itemId) {
    reservations.lockItems(List.of(itemId));
  }

  @Override
  public List<BlockingBooking> bookingsBlockingItem(UUID itemId) {
    return jdbc.sql(
            """
            SELECT DISTINCT b.id, b.reference
            FROM (
                SELECT ur.booking_id, ur.period
                FROM unit_reservation ur
                JOIN item_unit u ON u.tenant_id = ur.tenant_id AND u.id = ur.unit_id
                WHERE ur.tenant_id = :tenantId AND u.item_id = :itemId AND ur.active
                UNION ALL
                SELECT br.booking_id, br.period
                FROM bulk_reservation br
                WHERE br.tenant_id = :tenantId AND br.item_id = :itemId AND br.active
            ) r
            JOIN booking b ON b.tenant_id = :tenantId AND b.id = r.booking_id
            WHERE upper(r.period) > :now OR b.status = 'HANDED_OVER'
            ORDER BY b.reference
            LIMIT 10
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("itemId", itemId)
        .param("now", Sql.time(time.now()))
        .query(BlockingBooking.class)
        .list();
  }

  @Override
  public List<BlockingBooking> bookingsBlockingUnit(UUID unitId) {
    return jdbc.sql(
            """
            SELECT DISTINCT b.id, b.reference
            FROM unit_reservation r
            JOIN booking b ON b.tenant_id = r.tenant_id AND b.id = r.booking_id
            WHERE r.tenant_id = :tenantId AND r.unit_id = :unitId AND r.active
              AND (upper(r.period) > :now OR b.status = 'HANDED_OVER')
            ORDER BY b.reference
            LIMIT 10
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("unitId", unitId)
        .param("now", Sql.time(time.now()))
        .query(BlockingBooking.class)
        .list();
  }

  @Override
  public int reservedPeakFromNow(UUID itemId) {
    Instant now = time.now();
    return reservations.bulkPeak(itemId, new ReservedPeriod(now, now.plus(HORIZON)));
  }
}
