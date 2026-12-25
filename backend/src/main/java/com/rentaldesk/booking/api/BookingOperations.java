package com.rentaldesk.booking.api;

import com.rentaldesk.availability.domain.ReservationService;
import com.rentaldesk.booking.domain.Booking;
import com.rentaldesk.booking.domain.BookingLifecycle;
import com.rentaldesk.booking.domain.BookingService;
import com.rentaldesk.booking.domain.BookingStock;
import com.rentaldesk.booking.domain.NewBooking;
import com.rentaldesk.booking.domain.ReservationMaintenance;
import com.rentaldesk.common.api.IdempotentResponses;
import com.rentaldesk.common.domain.IdempotencyService;
import com.rentaldesk.common.infra.TransactionRetry;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/**
 * Wraps the booking services in a transaction and builds the response inside it, so that the answer
 * shows exactly what was committed.
 */
@Component
@RequiredArgsConstructor
public class BookingOperations {

  private final TransactionRetry transactions;
  private final IdempotencyService idempotency;
  private final ReservationMaintenance maintenance;
  private final ReservationService reservations;
  private final BookingService bookings;
  private final BookingLifecycle lifecycle;
  private final BookingStock stock;
  private final BookingDetails details;

  /** A change that a repeated call cannot do twice, because the status check stops it. */
  BookingDetail change(UUID id, Consumer<UUID> work) {
    return transactions.write(() -> {
      work.accept(id);
      return details.load(id);
    });
  }

  /** A change that is repeated safely with an idempotency key. */
  ResponseEntity<String> changeOnce(
      IdempotencyService.Request request, UUID id, HttpStatus status, Consumer<UUID> work) {
    return IdempotentResponses.send(
        idempotency.execute(
            request,
            status.value(),
            () -> {
              work.accept(id);
              return details.load(id);
            }));
  }

  ResponseEntity<String> createHold(IdempotencyService.Request request, NewBooking booking) {
    List<UUID> itemIds = booking.lines().stream().map(NewBooking.LineRequest::itemId).toList();
    maintenance.refresh(itemIds);
    return IdempotentResponses.send(
        reservations.explainOverlap(
            () ->
                idempotency.execute(
                    request,
                    HttpStatus.CREATED.value(),
                    () -> {
                      Booking created = bookings.createHold(booking);
                      return details.load(created.getId());
                    }),
            () -> stock.conflictsOf(booking.lines(), booking.period())));
  }

  public BookingDetail accept(UUID quoteId) {
    maintenance.refresh(stock.itemIds(quoteId));
    return reservations.explainOverlap(
        () -> change(quoteId, lifecycle::accept), () -> stock.conflictsOf(quoteId));
  }

  BookingDetail reassignUnits(UUID id, UUID lineId, List<UUID> unitIds) {
    maintenance.refresh(stock.itemIds(id));
    return change(id, booking -> lifecycle.reassignUnits(booking, lineId, unitIds));
  }
}
