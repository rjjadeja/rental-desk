package com.rentaldesk.booking.domain;

import com.rentaldesk.availability.domain.PeriodRules;
import com.rentaldesk.availability.domain.RentalPeriod;
import com.rentaldesk.availability.domain.ReservationService;
import com.rentaldesk.availability.domain.StockConflict;
import com.rentaldesk.availability.domain.StockRequest;
import com.rentaldesk.booking.domain.NewBooking.LineRequest;
import com.rentaldesk.booking.infra.BookingLineRepository;
import com.rentaldesk.booking.infra.BookingRepository;
import com.rentaldesk.booking.infra.QuoteRepository;
import com.rentaldesk.catalogue.domain.CatalogueService;
import com.rentaldesk.catalogue.domain.StockedItem;
import com.rentaldesk.common.domain.AuditAction;
import com.rentaldesk.common.domain.AuditService;
import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.FieldError;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.customer.domain.CustomerService;
import com.rentaldesk.customer.domain.CustomerSource;
import com.rentaldesk.tenant.domain.ShopService;
import com.rentaldesk.tenant.domain.Tenant;
import com.rentaldesk.tenant.domain.TenantContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Creates quotes and holds, and edits them. The caller owns the transaction. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class BookingService {

  private final BookingRepository bookings;
  private final BookingLineRepository lines;
  private final QuoteRepository quotes;
  private final CatalogueService catalogue;
  private final CustomerService customers;
  private final ReservationService reservations;
  private final ShopService shops;
  private final AuditService audit;
  private final TimeSource time;

  /** Changes to a booking. Null means unchanged, except for the notes with their own flag. */
  public record Change(
      int version,
      UUID customerId,
      Instant startAt,
      Instant endAt,
      List<LineRequest> lines,
      boolean notesSent,
      String notes) {

    boolean concernsOffer() {
      return customerId != null || startAt != null || endAt != null || lines != null;
    }
  }

  /** Checked items with their price for a period. */
  private record Offer(List<LineRequest> lines, List<StockedItem> items, int days, Totals totals) {}

  /** Price and validity of an offer that is not stored. */
  public record Estimate(int days, Totals totals, Instant validUntil) {}

  /** Runs the checks of a quote and returns what it would cost. */
  @Transactional(readOnly = true)
  public Estimate estimate(RentalPeriod period, List<LineRequest> requested) {
    Instant now = time.now();
    Tenant shop = shops.current();
    PeriodRules.requireBookable(period, now);
    Offer offer = offer(period, requested, shop, List.of());
    return new Estimate(offer.days(), offer.totals(), Deadlines.quote(shop, period.startAt(), now));
  }

  /**
   * Creates a quote. It reserves nothing.
   *
   * @param unknown references of the request that the caller could not resolve
   */
  public Booking createQuote(NewBooking request, Quote.Origin origin, List<FieldError> unknown) {
    Instant now = time.now();
    Tenant shop = shops.current();
    PeriodRules.requireBookable(request.period(), now);
    Offer offer = offer(request.period(), request.lines(), shop, unknownCustomer(request, unknown));
    Booking booking = save(BookingStatus.QUOTE, request, offer, shop, now);
    quotes.save(Quote.of(booking, origin, Deadlines.quote(shop, booking.getStartAt(), now)));
    audit(AuditAction.BOOKING_QUOTED, booking);
    return booking;
  }

  /** Creates a hold and reserves the stock, or fails with every item that does not fit. */
  public Booking createHold(NewBooking request) {
    Instant now = time.now();
    Tenant shop = shops.current();
    PeriodRules.requireBookable(request.period(), now);
    reservations.lockItems(itemIds(request.lines()));
    Offer offer =
        offer(request.period(), request.lines(), shop, unknownCustomer(request, List.of()));
    Booking booking = save(BookingStatus.HOLD, request, offer, shop, now);
    List<StockRequest> stock = stockRequests(saveLines(booking, offer), offer);
    stock.forEach(reservations::requireValidSelection);
    bookings.flush();
    reservations.reserve(booking.getId(), stock, booking.period());
    audit(AuditAction.BOOKING_HELD, booking);
    return booking;
  }

  private Booking save(
      BookingStatus status, NewBooking request, Offer offer, Tenant shop, Instant now) {
    UUID customerId =
        request.newCustomer() == null
            ? request.customerId()
            : customers
                .add(
                    request.newCustomer(),
                    request.source() == BookingSource.PUBLIC
                        ? CustomerSource.PUBLIC
                        : CustomerSource.STAFF)
                .getId();
    Booking booking =
        Booking.create(
            status,
            new Booking.Draft(
                request.source(),
                customerId,
                shop.lateFeeRule(),
                request.notes(),
                request.idempotencyKey(),
                TenantContext.actor().userId()),
            now);
    booking.price(request.period(), offer.days(), offer.totals());
    if (status == BookingStatus.HOLD) {
      booking.holdUntil(Deadlines.hold(shop, booking.getStartAt(), now));
    }
    bookings.save(booking);
    if (status == BookingStatus.QUOTE) {
      saveLines(booking, offer);
    }
    return booking;
  }

  private List<BookingLine> saveLines(Booking booking, Offer offer) {
    return IntStream.range(0, offer.lines().size())
        .mapToObj(index ->
            lines.save(
                BookingLine.create(
                    booking.getId(),
                    offer.items().get(index).item(),
                    offer.lines().get(index).quantity())))
        .toList();
  }

  private static List<StockRequest> stockRequests(List<BookingLine> saved, Offer offer) {
    return IntStream.range(0, saved.size())
        .mapToObj(index ->
            new StockRequest(
                saved.get(index).getId(),
                offer.items().get(index),
                saved.get(index).getQuantity(),
                saved.get(index).getBufferHours(),
                offer.lines().get(index).unitIds()))
        .toList();
  }

  /** Edits a booking. Everything but the notes can change only while it is a quote. */
  public Booking edit(UUID id, Change change) {
    Booking booking = bookings.lock(id).orElseThrow(ProblemException::notFound);
    if (booking.getVersion() != change.version()) {
      throw new ProblemException(ErrorCode.STALE_VERSION, "Reload the booking and try again.")
          .with("currentVersion", booking.getVersion());
    }
    BookingStateMachine.requireAllowed(booking.getStatus(), BookingAction.EDIT);
    if (change.concernsOffer()) {
      if (booking.getStatus() != BookingStatus.QUOTE) {
        throw BookingStateMachine.notAllowed(booking.getStatus());
      }
      reprice(booking, change);
    }
    if (change.notesSent()) {
      booking.replaceNotes(change.notes());
    }
    booking.touch(time.now());
    bookings.flush();
    audit.record(
        AuditAction.BOOKING_EDITED,
        AuditService.BOOKING,
        id,
        Map.of(
            "startAt", booking.getStartAt(),
            "endAt", booking.getEndAt(),
            "rentalTotal", booking.getRentalTotal(),
            "notesChanged", change.notesSent()));
    return booking;
  }

  private void reprice(Booking booking, Change change) {
    Instant now = time.now();
    Tenant shop = shops.current();
    RentalPeriod period =
        new RentalPeriod(
            change.startAt() == null ? booking.getStartAt() : change.startAt(),
            change.endAt() == null ? booking.getEndAt() : change.endAt());
    PeriodRules.requireBookable(period, now);
    List<LineRequest> requested =
        change.lines() == null
            ? lines.findByBookingId(booking.getId()).stream()
                .map(line -> new LineRequest(line.getItemId(), line.getQuantity(), null))
                .toList()
            : change.lines();
    List<FieldError> unknown = new ArrayList<>();
    if (change.customerId() != null && !customers.exists(change.customerId())) {
      unknown.add(new FieldError("customerId", "is unknown"));
    }
    Offer offer = offer(period, requested, shop, unknown);
    if (change.customerId() != null) {
      booking.assignTo(change.customerId());
    }
    booking.price(period, offer.days(), offer.totals());
    lines.deleteLines(booking.getId());
    saveLines(booking, offer);
    quotes
        .findOneById(booking.getId())
        .orElseThrow()
        .offer(booking.getRentalTotal(), Deadlines.quote(shop, booking.getStartAt(), now));
  }

  private List<FieldError> unknownCustomer(NewBooking request, List<FieldError> others) {
    List<FieldError> unknown = new ArrayList<>(others);
    if (request.customerId() != null && !customers.exists(request.customerId())) {
      unknown.add(new FieldError("customerId", "is unknown"));
    }
    return unknown;
  }

  private Offer offer(
      RentalPeriod period, List<LineRequest> requested, Tenant shop, List<FieldError> unknown) {
    requireDistinctItems(requested);
    Map<UUID, StockedItem> found = catalogue.find(itemIds(requested));
    List<FieldError> missing = new ArrayList<>(unknown);
    for (int i = 0; i < requested.size(); i++) {
      if (!found.containsKey(requested.get(i).itemId())) {
        missing.add(new FieldError("lines[" + i + "].itemId", "is unknown"));
      }
    }
    if (!missing.isEmpty()) {
      throw ProblemException.fields(ErrorCode.UNKNOWN_REFERENCE, missing);
    }
    List<StockedItem> items = requested.stream().map(line -> found.get(line.itemId())).toList();
    requireActive(items);
    requireWithinStock(requested, items);
    int days = PricingCalculator.rentalDays(period, shop.zone());
    List<PricedLine> priced =
        IntStream.range(0, items.size())
            .mapToObj(i ->
                new PricedLine(
                    items.get(i).item().getDailyRate(),
                    items.get(i).item().getDeposit(),
                    requested.get(i).quantity()))
            .toList();
    return new Offer(
        requested, items, days, PricingCalculator.price(priced, days, shop.getAdvancePercent()));
  }

  private static List<UUID> itemIds(List<LineRequest> requested) {
    return requested.stream().map(LineRequest::itemId).toList();
  }

  private static void requireDistinctItems(List<LineRequest> requested) {
    Set<UUID> seen = new HashSet<>();
    for (LineRequest line : requested) {
      if (!seen.add(line.itemId())) {
        throw new ProblemException(
            ErrorCode.DUPLICATE_ITEM, "Use one line per item and add the quantities.");
      }
    }
  }

  static void requireActive(List<StockedItem> items) {
    List<UUID> inactive =
        items.stream().filter(item -> !item.item().isActive()).map(StockedItem::id).toList();
    if (!inactive.isEmpty()) {
      throw new ProblemException(ErrorCode.ITEM_INACTIVE, "Remove the items that are not offered.")
          .with("itemIds", inactive);
    }
  }

  private static void requireWithinStock(List<LineRequest> requested, List<StockedItem> items) {
    List<StockConflict> tooLarge =
        IntStream.range(0, items.size())
            .filter(i -> requested.get(i).quantity() > items.get(i).stock())
            .mapToObj(i ->
                new StockConflict(
                    items.get(i).id(),
                    items.get(i).name(),
                    null,
                    null,
                    requested.get(i).quantity(),
                    items.get(i).stock(),
                    List.of()))
            .toList();
    if (!tooLarge.isEmpty()) {
      throw new ProblemException(
              ErrorCode.QUANTITY_EXCEEDS_STOCK, "The shop does not own that many.")
          .with("conflicts", tooLarge);
    }
  }

  private void audit(AuditAction action, Booking booking) {
    audit.record(
        action,
        AuditService.BOOKING,
        booking.getId(),
        Map.of(
            "source", booking.getSource(),
            "startAt", booking.getStartAt(),
            "endAt", booking.getEndAt(),
            "rentalTotal", booking.getRentalTotal(),
            "depositTotal", booking.getDepositTotal()));
  }
}
