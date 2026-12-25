package com.rentaldesk.booking.domain;

import com.rentaldesk.availability.domain.ReservationService;
import com.rentaldesk.booking.infra.BookingLineRepository;
import com.rentaldesk.booking.infra.BookingRepository;
import com.rentaldesk.catalogue.domain.CatalogueService;
import com.rentaldesk.common.domain.AuditAction;
import com.rentaldesk.common.domain.AuditService;
import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.FieldError;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.ledger.domain.DamageService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Checks a damage report against the booking and records it. The caller owns the transaction. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class DamageRecorder {

  private final BookingRepository bookings;
  private final BookingLineRepository lines;
  private final ReservationService reservations;
  private final CatalogueService catalogue;
  private final DamageService damage;
  private final AuditService audit;
  private final TimeSource time;

  /** What staff enter for a damaged piece. The unit is null for counted items. */
  public record Input(
      UUID lineId,
      UUID unitId,
      String note,
      BigDecimal charge,
      List<UUID> photoIds,
      boolean needsRepair,
      String idempotencyKey) {}

  public void record(UUID bookingId, Input input) {
    Booking booking = bookings.lock(bookingId).orElseThrow(ProblemException::notFound);
    BookingStateMachine.requireAllowed(booking.getStatus(), BookingAction.ADD_DAMAGE);
    BookingLine line =
        lines.findByBookingId(bookingId).stream()
            .filter(candidate -> candidate.getId().equals(input.lineId()))
            .findFirst()
            .orElseThrow(() ->
                ProblemException.fields(
                    ErrorCode.UNKNOWN_REFERENCE,
                    List.of(new FieldError("lineId", "is not a line of this booking"))));
    requireMatchingUnit(bookingId, line, input.unitId());
    booking.addDamage(input.charge(), time.now());
    UUID reportId =
        damage.record(
            new DamageService.NewReport(
                bookingId,
                line.getId(),
                input.unitId(),
                input.note(),
                input.charge(),
                input.photoIds(),
                input.idempotencyKey()));
    if (input.needsRepair() && input.unitId() != null) {
      catalogue.markNeedsRepair(line.getItemId(), input.unitId());
    }
    audit.record(
        AuditAction.DAMAGE_RECORDED,
        AuditService.BOOKING,
        bookingId,
        Map.of(
            "reportId",
            reportId,
            "charge",
            input.charge(),
            "photos",
            input.photoIds().size(),
            "unitNeedsRepair",
            input.needsRepair() && input.unitId() != null));
  }

  private void requireMatchingUnit(UUID bookingId, BookingLine line, UUID unitId) {
    boolean unique = catalogue.get(line.getItemId()).item().isUnique();
    boolean matches =
        unique
            ? reservations.unitsOf(bookingId).stream()
                .anyMatch(
                    unit -> unit.lineId().equals(line.getId()) && unit.unitId().equals(unitId))
            : unitId == null;
    if (!matches) {
      throw new ProblemException(
          ErrorCode.UNIT_SELECTION_INVALID,
          "Name one of the units that were handed over; counted items have no unit.");
    }
  }
}
