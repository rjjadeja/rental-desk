package com.rentaldesk.booking.domain;

import com.rentaldesk.availability.domain.ReservationService;
import com.rentaldesk.availability.domain.StockRequest;
import com.rentaldesk.booking.infra.BookingLineRepository;
import com.rentaldesk.booking.infra.BookingRepository;
import com.rentaldesk.booking.infra.QuoteRepository;
import com.rentaldesk.catalogue.domain.StockedItem;
import com.rentaldesk.common.domain.AuditAction;
import com.rentaldesk.common.domain.AuditService;
import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.Money;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.ledger.domain.LateFeeCalculator;
import com.rentaldesk.ledger.domain.LedgerService;
import com.rentaldesk.ledger.domain.Payment;
import com.rentaldesk.ledger.domain.PaymentMethod;
import com.rentaldesk.ledger.domain.PaymentType;
import com.rentaldesk.ledger.domain.Settlement;
import com.rentaldesk.tenant.domain.ShopService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The transitions of a booking. Each one locks the booking row first and reads the status after it
 * has the lock. Steps that add or lengthen reservations, or look at what is physically out, then
 * lock the items. The caller owns the transaction.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class BookingLifecycle {

  private final BookingRepository bookings;
  private final BookingLineRepository lines;
  private final QuoteRepository quotes;
  private final BookingStock stock;
  private final BookingMoney money;
  private final ReservationService reservations;
  private final LedgerService ledger;
  private final ShopService shops;
  private final AuditService audit;
  private final TimeSource time;

  /** Money that the customer hands over when the hold is confirmed. */
  public record Advance(BigDecimal amount, PaymentMethod method, String reference, String key) {}

  /** A lower late fee than the calculated one, decided by an owner. */
  public record LateFeeOverride(BigDecimal amount, String reason) {}

  /** QUOTE to HOLD. Prices stay as quoted; the buffer is taken from the item as it is now. */
  public void accept(UUID id) {
    Instant now = time.now();
    Booking booking = lock(id);
    boolean expiredByJob =
        booking.getStatus() == BookingStatus.EXPIRED && booking.getHoldExpiresAt() == null;
    boolean pastValidity =
        booking.getStatus() == BookingStatus.QUOTE
            && !now.isBefore(quotes.findOneById(id).orElseThrow().getValidUntil());
    if (expiredByJob || pastValidity) {
      throw new ProblemException(ErrorCode.QUOTE_EXPIRED, "Create a new quote.");
    }
    BookingStateMachine.next(booking.getStatus(), BookingAction.ACCEPT);
    List<BookingLine> booked = lines.findByBookingId(id);
    lockItems(booked);
    List<StockedItem> items = stock.requests(booked).stream().map(StockRequest::item).toList();
    BookingService.requireActive(items);
    for (int i = 0; i < booked.size(); i++) {
      booked.get(i).useBuffer(items.get(i).item().getBufferHours());
    }
    booking.accept(Deadlines.hold(shops.current(), booking.getStartAt(), now), now);
    bookings.flush();
    reservations.reserve(id, stock.requests(booked), booking.period());
    audit(
        AuditAction.QUOTE_ACCEPTED,
        id,
        Map.of(
            "rentalTotal", booking.getRentalTotal(), "holdExpiresAt", booking.getHoldExpiresAt()));
  }

  /** HOLD to CONFIRMED together with the advance. The deadline is checked here, not by the job. */
  public void confirm(UUID id, Advance advance) {
    Instant now = time.now();
    Booking booking = lock(id);
    BookingStatus status = booking.getStatus();
    boolean expiredByJob = status == BookingStatus.EXPIRED && booking.getHoldExpiresAt() != null;
    boolean pastDeadline =
        status == BookingStatus.HOLD && !now.isBefore(booking.getHoldExpiresAt());
    if (expiredByJob || pastDeadline) {
      throw new ProblemException(ErrorCode.HOLD_EXPIRED, "Book the items again.");
    }
    BookingStateMachine.next(status, BookingAction.CONFIRM);
    if (advance.amount().compareTo(booking.getAdvanceDue()) < 0
        || advance.amount().compareTo(booking.getRentalTotal()) > 0) {
      throw new ProblemException(
              ErrorCode.ADVANCE_OUT_OF_RANGE,
              "The advance must be between the amount due and the rental total.")
          .with("minimum", booking.getAdvanceDue())
          .with("maximum", booking.getRentalTotal());
    }
    if (Money.isPositive(advance.amount())) {
      requireMethod(advance.method());
      ledger.record(
          new Payment.Entry(
              id,
              PaymentType.ADVANCE,
              advance.amount(),
              advance.method(),
              advance.reference(),
              null,
              advance.key()));
    }
    booking.confirm(now);
    audit(AuditAction.BOOKING_CONFIRMED, id, Map.of("advance", advance.amount()));
  }

  /** CONFIRMED to HANDED_OVER. Looks at the shelf, not only at the calendar. */
  public void handOver(UUID id, String note) {
    Instant now = time.now();
    Booking booking = lock(id);
    BookingStateMachine.next(booking.getStatus(), BookingAction.HANDOVER);
    if (!now.isBefore(booking.getEndAt())) {
      throw new ProblemException(
          ErrorCode.RENTAL_PERIOD_ENDED, "The agreed end has passed. Cancel the booking.");
    }
    BigDecimal depositDue =
        booking.getDepositTotal().subtract(money.settlement(booking).depositReceived());
    if (Money.isPositive(depositDue)) {
      throw new ProblemException(
              ErrorCode.DEPOSIT_NOT_COLLECTED, "Record the rest of the deposit first.")
          .with("amountDue", depositDue);
    }
    List<BookingLine> booked = lines.findByBookingId(id);
    lockItems(booked);
    List<StockRequest> requests = stock.requests(booked);
    reservations.requireOnShelf(id, requests);
    if (now.isBefore(booking.getStartAt())) {
      reservations.startEarly(id, requests, now, booking.getStartAt());
    }
    booking.handOver(now);
    booking.addNote(note);
    audit(
        AuditAction.BOOKING_HANDED_OVER,
        id,
        Map.of("handedOverAt", now, "early", now.isBefore(booking.getStartAt())));
  }

  /** HANDED_OVER to RETURNED with the late fee. The override was already limited to owners. */
  public void takeBack(UUID id, Instant returnedAt, String note, LateFeeOverride override) {
    Instant now = time.now();
    Booking booking = lock(id);
    BookingStateMachine.next(booking.getStatus(), BookingAction.RETURN);
    Instant returned = returnedAt == null ? now : returnedAt;
    if (returned.isAfter(now) || !returned.isAfter(booking.getHandedOverAt())) {
      throw new ProblemException(
          ErrorCode.INVALID_RETURN_TIME,
          "The return must be after the handover and not later than now.");
    }
    int lateDays =
        LateFeeCalculator.lateDays(booking.getEndAt(), returned, booking.getLateGraceMinutes());
    BigDecimal calculated =
        LateFeeCalculator.fee(booking.lateFeeRule(), booking.getDailyTotal(), lateDays);
    if (override != null && override.amount().compareTo(calculated) > 0) {
      throw new ProblemException(
          ErrorCode.INVALID_LATE_FEE_OVERRIDE, "The calculated late fee is " + calculated + ".");
    }
    BigDecimal fee = override == null ? calculated : override.amount();
    lockItems(lines.findByBookingId(id));
    reservations.moveEnd(id, returned);
    ledger.record(Payment.Entry.of(id, PaymentType.LATE_FEE, fee, null));
    booking.takeBack(returned, fee, now);
    booking.addNote(note);
    audit(
        AuditAction.BOOKING_RETURNED,
        id,
        Map.of("returnedAt", returned, "lateDays", lateDays, "lateFee", fee));
    if (override != null) {
      audit(
          AuditAction.LATE_FEE_OVERRIDDEN,
          id,
          Map.of("calculated", calculated, "charged", fee, "reason", override.reason()));
    }
  }

  /** RETURNED to CLOSED. The deposit pays what is owed and the rest goes back. */
  public void close(UUID id, PaymentMethod refundMethod, String writeOffReason) {
    Booking booking = lock(id);
    BookingStateMachine.next(booking.getStatus(), BookingAction.CLOSE);
    Settlement settlement = money.settlement(booking);
    if (Money.isPositive(settlement.shortfall()) && writeOffReason == null) {
      throw new ProblemException(
              ErrorCode.BALANCE_OUTSTANDING, "The deposit does not cover what is owed.")
          .with("amountDue", settlement.shortfall());
    }
    if (Money.isPositive(settlement.depositToRefund())) {
      requireMethod(refundMethod);
      ledger.record(
          Payment.Entry.of(
              id, PaymentType.DEPOSIT_REFUND, settlement.depositToRefund(), refundMethod));
    }
    booking.close(settlement.depositToApply(), settlement.shortfall(), time.now());
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("depositApplied", settlement.depositToApply());
    detail.put("depositRefunded", settlement.depositToRefund());
    if (Money.isPositive(settlement.shortfall())) {
      detail.put("writtenOff", settlement.shortfall());
      detail.put("reason", writeOffReason);
    }
    audit(AuditAction.BOOKING_CLOSED, id, detail);
  }

  /** Frees the stock, gives back the whole deposit and the chosen part of the rent. */
  public void cancel(UUID id, String reason, BigDecimal rentalRefund, PaymentMethod refundMethod) {
    Booking booking = lock(id);
    BookingStateMachine.next(booking.getStatus(), BookingAction.CANCEL);
    Settlement settlement = money.settlement(booking);
    if (rentalRefund.compareTo(settlement.rentalPaid()) > 0) {
      throw new ProblemException(
              ErrorCode.REFUND_EXCEEDS_PAID, "Refund at most what was paid for the rental.")
          .with("maximum", settlement.rentalPaid());
    }
    BigDecimal depositRefund = settlement.depositHeld();
    if (Money.isPositive(rentalRefund.add(depositRefund))) {
      requireMethod(refundMethod);
    }
    ledger.record(Payment.Entry.of(id, PaymentType.RENTAL_REFUND, rentalRefund, refundMethod));
    ledger.record(Payment.Entry.of(id, PaymentType.DEPOSIT_REFUND, depositRefund, refundMethod));
    booking.cancel(reason, time.now());
    reservations.release(id);
    audit(
        AuditAction.BOOKING_CANCELLED,
        id,
        Map.of("reason", reason, "rentalRefund", rentalRefund, "depositRefund", depositRefund));
  }

  /** Records a balance or deposit payment, at most what is still due for its type. */
  public void recordPayment(
      UUID id,
      PaymentType type,
      BigDecimal amount,
      PaymentMethod method,
      String reference,
      String key) {
    Booking booking = lock(id);
    BookingStateMachine.requireAllowed(booking.getStatus(), BookingAction.ADD_PAYMENT);
    if (type == PaymentType.DEPOSIT_IN && booking.getStatus() != BookingStatus.CONFIRMED) {
      throw BookingStateMachine.notAllowed(booking.getStatus());
    }
    Settlement settlement = money.settlement(booking);
    BigDecimal due =
        type == PaymentType.DEPOSIT_IN
            ? booking.getDepositTotal().subtract(settlement.depositReceived())
            : settlement.outstanding();
    if (amount.compareTo(due) > 0) {
      throw new ProblemException(ErrorCode.PAYMENT_EXCEEDS_DUE, "Only " + due + " is still due.")
          .with("amountDue", due);
    }
    ledger.record(new Payment.Entry(id, type, amount, method, reference, null, key));
    booking.touch(time.now());
    audit(
        AuditAction.PAYMENT_RECORDED, id, Map.of("type", type, "amount", amount, "method", method));
  }

  /** Changes the units of a line, for example when one is still out or needs repair. */
  public void reassignUnits(UUID id, UUID lineId, List<UUID> unitIds) {
    Booking booking = lock(id);
    List<BookingLine> booked = lines.findByBookingId(id);
    BookingLine line =
        booked.stream()
            .filter(candidate -> candidate.getId().equals(lineId))
            .findFirst()
            .orElseThrow(ProblemException::notFound);
    BookingStateMachine.requireAllowed(booking.getStatus(), BookingAction.REASSIGN_UNITS);
    lockItems(List.of(line));
    StockRequest current = stock.requests(List.of(line)).getFirst();
    StockRequest wanted =
        new StockRequest(
            lineId, current.item(), line.getQuantity(), line.getBufferHours(), unitIds);
    reservations.requireValidSelection(wanted);
    reservations.reassign(id, wanted, booking.period());
    booking.touch(time.now());
    audit(AuditAction.UNITS_REASSIGNED, id, Map.of("lineId", lineId, "unitIds", unitIds));
  }

  private Booking lock(UUID id) {
    return bookings.lock(id).orElseThrow(ProblemException::notFound);
  }

  private void lockItems(List<BookingLine> booked) {
    reservations.lockItems(booked.stream().map(BookingLine::getItemId).toList());
  }

  private static void requireMethod(PaymentMethod method) {
    if (method == null) {
      throw new ProblemException(
          ErrorCode.PAYMENT_METHOD_REQUIRED, "Say how the money is paid or given back.");
    }
  }

  private void audit(AuditAction action, UUID id, Map<String, ?> detail) {
    audit.record(action, AuditService.BOOKING, id, detail);
  }
}
