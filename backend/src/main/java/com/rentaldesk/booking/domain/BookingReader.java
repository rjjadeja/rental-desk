package com.rentaldesk.booking.domain;

import com.rentaldesk.availability.domain.ReservationService;
import com.rentaldesk.availability.domain.ReservedUnit;
import com.rentaldesk.availability.domain.StockRequest;
import com.rentaldesk.booking.infra.BookingLineRepository;
import com.rentaldesk.booking.infra.BookingQueries;
import com.rentaldesk.booking.infra.BookingRepository;
import com.rentaldesk.booking.infra.QuoteRepository;
import com.rentaldesk.catalogue.domain.Item;
import com.rentaldesk.common.domain.AuditEntry;
import com.rentaldesk.common.domain.AuditService;
import com.rentaldesk.common.domain.PageQuery;
import com.rentaldesk.common.domain.PageResponse;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.ledger.domain.DamageService;
import com.rentaldesk.ledger.domain.LedgerEntry;
import com.rentaldesk.ledger.domain.LedgerService;
import com.rentaldesk.ledger.domain.Settlement;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side of bookings. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BookingReader {

  private final BookingRepository bookings;
  private final BookingLineRepository lines;
  private final QuoteRepository quotes;
  private final BookingQueries queries;
  private final BookingStock stock;
  private final BookingMoney money;
  private final ReservationService reservations;
  private final LedgerService ledger;
  private final DamageService damage;
  private final AuditService audit;
  private final TimeSource time;

  /** Everything that belongs to one booking. The quote is null for a direct hold. */
  public record View(
      Booking booking,
      BookingSummary summary,
      List<LineView> lines,
      Quote quote,
      List<LedgerEntry> ledger,
      List<DamageService.ReportView> damage,
      Settlement settlement,
      List<BookingAction> actions) {}

  /** A line with its item and units. The availability is known only for a quote. */
  public record LineView(
      BookingLine line,
      Item item,
      int rentalDays,
      List<ReservedUnit> units,
      Boolean availableNow) {}

  public View read(UUID id) {
    Booking booking = bookings.findOneById(id).orElseThrow(ProblemException::notFound);
    bookings.flush();
    Quote quote = quotes.findOneById(id).orElse(null);
    List<LineView> views = lines(booking);
    return new View(
        booking,
        queries.summary(id),
        views,
        quote,
        ledger.entries(id),
        damage.ofBooking(id),
        money.settlement(booking),
        actions(booking, quote, views));
  }

  private List<LineView> lines(Booking booking) {
    List<BookingLine> booked = lines.findByBookingId(booking.getId());
    List<StockRequest> requests = stock.requests(booked);
    List<ReservedUnit> units = reservations.unitsOf(booking.getId());
    boolean isQuote = booking.getStatus() == BookingStatus.QUOTE;
    return IntStream.range(0, booked.size())
        .mapToObj(i ->
            new LineView(
                booked.get(i),
                requests.get(i).item().item(),
                booking.getRentalDays(),
                units.stream().filter(unit -> unit.lineId().equals(booked.get(i).getId())).toList(),
                isQuote ? isAvailable(booking, requests.get(i)) : null))
        .sorted(Comparator.comparing(view -> view.item().getName()))
        .toList();
  }

  private boolean isAvailable(Booking booking, StockRequest request) {
    return request.item().item().isActive()
        && reservations.findConflicts(List.of(request), booking.period()).isEmpty();
  }

  private List<BookingAction> actions(Booking booking, Quote quote, List<LineView> views) {
    Instant now = time.now();
    boolean hasUnits = views.stream().anyMatch(view -> view.item().isUnique());
    return BookingStateMachine.actions(booking.getStatus()).stream()
        .filter(action ->
            switch (action) {
              case ACCEPT -> now.isBefore(quote.getValidUntil());
              case CONFIRM -> now.isBefore(booking.getHoldExpiresAt());
              case REASSIGN_UNITS -> hasUnits;
              default -> true;
            })
        .toList();
  }

  public PageResponse<BookingSummary> list(
      BookingQueries.Filter filter, BookingQueries.Order order, PageQuery page) {
    return PageResponse.of(queries.list(filter, order, page), page, queries.count(filter));
  }

  public PageResponse<AuditEntry> history(UUID id, PageQuery page) {
    bookings.findOneById(id).orElseThrow(ProblemException::notFound);
    return audit.history(AuditService.BOOKING, id, page);
  }
}
