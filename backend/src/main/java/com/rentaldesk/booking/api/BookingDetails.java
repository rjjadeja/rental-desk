package com.rentaldesk.booking.api;

import com.rentaldesk.booking.api.BookingDetail.Damage;
import com.rentaldesk.booking.api.BookingDetail.Line;
import com.rentaldesk.booking.api.BookingDetail.LineUnit;
import com.rentaldesk.booking.api.BookingDetail.QuoteInfo;
import com.rentaldesk.booking.domain.Booking;
import com.rentaldesk.booking.domain.BookingReader;
import com.rentaldesk.booking.domain.BookingReader.LineView;
import com.rentaldesk.booking.domain.BookingReader.View;
import com.rentaldesk.booking.domain.Quote;
import com.rentaldesk.catalogue.domain.Item;
import com.rentaldesk.common.domain.Money;
import com.rentaldesk.ledger.api.PhotoResponse;
import com.rentaldesk.ledger.domain.DamageService;
import java.math.BigDecimal;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Builds the detailed response of a booking. */
@Component
@RequiredArgsConstructor
public class BookingDetails {

  private final BookingReader reader;

  public BookingDetail load(UUID id) {
    View view = reader.read(id);
    Booking booking = view.booking();
    return new BookingDetail(
        view.summary(),
        view.lines().stream().map(BookingDetails::line).toList(),
        booking.getDailyTotal(),
        booking.getAdvanceDue(),
        booking.lateFeeRule(),
        booking.getConfirmedAt(),
        booking.getHandedOverAt(),
        booking.getReturnedAt(),
        booking.getClosedAt(),
        booking.getCancelledAt(),
        booking.getExpiredAt(),
        booking.getCancelReason(),
        booking.getNotes(),
        booking.getVersion(),
        quote(view.quote()),
        view.ledger(),
        view.damage().stream().map(BookingDetails::damage).toList(),
        view.settlement(),
        view.actions());
  }

  private static Line line(LineView view) {
    Item item = view.item();
    int days = view.rentalDays();
    BigDecimal lineTotal =
        view.line().getRate().multiply(BigDecimal.valueOf((long) view.line().getQuantity() * days));
    return new Line(
        view.line().getId(),
        item.getId(),
        item.getName(),
        item.getKind(),
        view.line().getQuantity(),
        view.line().getRate(),
        view.line().getDeposit(),
        Money.round(lineTotal),
        view.units().stream()
            .map(unit -> new LineUnit(unit.unitId(), unit.tag(), unit.condition()))
            .toList(),
        view.availableNow());
  }

  private static QuoteInfo quote(Quote quote) {
    return quote == null
        ? null
        : new QuoteInfo(
            quote.getSourceText(), quote.isAiUsed(), quote.getTotal(), quote.getValidUntil());
  }

  private static Damage damage(DamageService.ReportView report) {
    return new Damage(
        report.id(),
        report.lineId(),
        report.itemName(),
        report.unitId(),
        report.unitTag(),
        report.note(),
        report.charge(),
        report.photos().stream().map(PhotoResponse::of).toList(),
        report.recordedBy(),
        report.createdAt());
  }
}
