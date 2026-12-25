package com.rentaldesk.booking.domain;

import com.rentaldesk.availability.domain.RentalPeriod;
import com.rentaldesk.availability.domain.ReservationService;
import com.rentaldesk.availability.domain.StockConflict;
import com.rentaldesk.availability.domain.StockRequest;
import com.rentaldesk.booking.domain.NewBooking.LineRequest;
import com.rentaldesk.booking.infra.BookingLineRepository;
import com.rentaldesk.booking.infra.BookingRepository;
import com.rentaldesk.catalogue.domain.CatalogueService;
import com.rentaldesk.catalogue.domain.StockedItem;
import com.rentaldesk.common.domain.ProblemException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Connects booking lines with stock. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BookingStock {

  private final BookingRepository bookings;
  private final BookingLineRepository lines;
  private final CatalogueService catalogue;
  private final ReservationService reservations;

  public List<UUID> itemIds(UUID bookingId) {
    bookings.findOneById(bookingId).orElseThrow(ProblemException::notFound);
    return lines.findByBookingId(bookingId).stream().map(BookingLine::getItemId).toList();
  }

  /** What prevents a new request, read after its own transaction has been rolled back. */
  public List<StockConflict> conflictsOf(List<LineRequest> requested, RentalPeriod period) {
    Map<UUID, StockedItem> items =
        catalogue.find(requested.stream().map(LineRequest::itemId).toList());
    return reservations.findConflicts(
        requested.stream()
            .map(line -> {
              StockedItem item = items.get(line.itemId());
              return new StockRequest(
                  null, item, line.quantity(), item.item().getBufferHours(), line.unitIds());
            })
            .toList(),
        period);
  }

  /** What prevents a quote from becoming a hold at this moment. */
  public List<StockConflict> conflictsOf(UUID quoteId) {
    Booking quote = bookings.findOneById(quoteId).orElseThrow(ProblemException::notFound);
    return conflictsOf(
        lines.findByBookingId(quoteId).stream()
            .map(line -> new LineRequest(line.getItemId(), line.getQuantity(), null))
            .toList(),
        quote.period());
  }

  List<StockRequest> requests(List<BookingLine> bookingLines) {
    Map<UUID, StockedItem> items =
        catalogue.find(bookingLines.stream().map(BookingLine::getItemId).toList());
    return bookingLines.stream()
        .map(line ->
            new StockRequest(
                line.getId(),
                items.get(line.getItemId()),
                line.getQuantity(),
                line.getBufferHours(),
                null))
        .toList();
  }
}
