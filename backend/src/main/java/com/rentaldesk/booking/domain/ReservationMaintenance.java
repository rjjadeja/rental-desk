package com.rentaldesk.booking.domain;

import com.rentaldesk.availability.domain.ReservationService;
import com.rentaldesk.booking.infra.BookingLineRepository;
import com.rentaldesk.booking.infra.BookingRepository;
import com.rentaldesk.booking.infra.MaintenanceQueries;
import com.rentaldesk.booking.infra.MaintenanceQueries.Candidate;
import com.rentaldesk.booking.infra.QuoteRepository;
import com.rentaldesk.common.domain.AuditAction;
import com.rentaldesk.common.domain.AuditService;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.common.infra.SqlErrors;
import com.rentaldesk.common.infra.TransactionRetry;
import com.rentaldesk.tenant.domain.Actor;
import com.rentaldesk.tenant.domain.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Expires quotes and holds, and keeps overdue items blocked. Every booking gets its own
 * transaction, which locks it and checks again.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReservationMaintenance {

  /** An overdue item is assumed to be out for one more day. */
  private static final Duration ASSUMED_DELAY = Duration.ofHours(24);

  /** Reservations that end later than this are not touched yet. */
  private static final Duration LEAD = Duration.ofHours(12);

  private static final int MAX_PER_RUN = 100;

  private final MaintenanceQueries queries;
  private final BookingRepository bookings;
  private final BookingLineRepository lines;
  private final QuoteRepository quotes;
  private final ReservationService reservations;
  private final TransactionRetry transactions;
  private final AuditService audit;
  private final TimeSource time;

  /**
   * Brings the reservations of some items up to date before a new booking looks at them, because a
   * job may not have run. It must run before the main transaction: taking booking locks after item
   * locks would break the lock order.
   */
  public void refresh(Collection<UUID> itemIds) {
    if (itemIds.isEmpty()) {
      return;
    }
    Instant now = time.now();
    UUID tenantId = TenantContext.tenantId();
    process(queries.staleHoldsWith(tenantId, itemIds, now), this::expire);
    process(queries.overdueWith(tenantId, itemIds, now, now.plus(LEAD)), this::lengthen);
  }

  public int expireDue() {
    return process(queries.pastDeadline(time.now(), MAX_PER_RUN), this::expire);
  }

  public int lengthenOverdue() {
    Instant now = time.now();
    return process(queries.overdue(now, now.plus(LEAD)), this::lengthen);
  }

  private int process(List<Candidate> candidates, Consumer<UUID> step) {
    for (Candidate candidate : candidates) {
      try {
        TenantContext.run(
            candidate.tenantId(),
            Actor.SYSTEM,
            () -> transactions.run(() -> step.accept(candidate.bookingId())));
      } catch (RuntimeException e) {
        // One busy or conflicting booking must not stop the others; the next run tries again.
        if (SqlErrors.translate(e).isEmpty()) {
          throw e;
        }
        log.warn("Booking {} was skipped: {}", candidate.bookingId(), e.getClass().getSimpleName());
      }
    }
    return candidates.size();
  }

  private void expire(UUID id) {
    Instant now = time.now();
    bookings
        .lockUnlessBusy(id)
        .filter(booking -> isPastDeadline(booking, now))
        .ifPresent(booking -> {
          BookingStatus from = booking.getStatus();
          booking.expire(now);
          reservations.release(id);
          audit.record(AuditAction.BOOKING_EXPIRED, AuditService.BOOKING, id, Map.of("from", from));
        });
  }

  private boolean isPastDeadline(Booking booking, Instant now) {
    return switch (booking.getStatus()) {
      case QUOTE ->
          !now.isBefore(quotes.findOneById(booking.getId()).orElseThrow().getValidUntil());
      case HOLD -> !now.isBefore(booking.getHoldExpiresAt());
      default -> false;
    };
  }

  private void lengthen(UUID id) {
    Instant now = time.now();
    bookings
        .lockUnlessBusy(id)
        .filter(booking -> booking.isOverdue(now))
        .ifPresent(booking -> {
          reservations.lockItems(
              lines.findByBookingId(id).stream().map(BookingLine::getItemId).toList());
          reservations.moveEnd(id, now.plus(ASSUMED_DELAY));
          if (booking.getOverdueFlaggedAt() == null) {
            booking.flagOverdue(now);
            audit.record(
                AuditAction.BOOKING_OVERDUE,
                AuditService.BOOKING,
                id,
                Map.of("endAt", booking.getEndAt()));
          }
        });
  }
}
