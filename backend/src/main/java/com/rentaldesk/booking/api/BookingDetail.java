package com.rentaldesk.booking.api;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.rentaldesk.booking.domain.BookingAction;
import com.rentaldesk.booking.domain.BookingSummary;
import com.rentaldesk.catalogue.domain.ItemKind;
import com.rentaldesk.catalogue.domain.UnitCondition;
import com.rentaldesk.ledger.api.PhotoResponse;
import com.rentaldesk.ledger.domain.LedgerEntry;
import com.rentaldesk.ledger.domain.Settlement;
import com.rentaldesk.tenant.domain.LateFeeRule;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A booking with everything the booking screen shows. */
public record BookingDetail(
    @JsonUnwrapped BookingSummary summary,
    List<Line> lines,
    BigDecimal dailyTotal,
    BigDecimal advanceDue,
    LateFeeRule lateFeeRule,
    Instant confirmedAt,
    Instant handedOverAt,
    Instant returnedAt,
    Instant closedAt,
    Instant cancelledAt,
    Instant expiredAt,
    String cancelReason,
    String notes,
    int version,
    QuoteInfo quote,
    List<LedgerEntry> ledger,
    List<Damage> damageReports,
    Settlement settlement,
    List<BookingAction> allowedActions) {

  /** One item of the booking. */
  @Schema(name = "BookingLine")
  public record Line(
      UUID id,
      UUID itemId,
      String itemName,
      ItemKind kind,
      int quantity,
      BigDecimal rate,
      BigDecimal depositPerUnit,
      BigDecimal lineTotal,
      List<LineUnit> units,
      Boolean availableNow) {}

  /** A unit that is reserved for a line. */
  public record LineUnit(UUID unitId, String tag, UnitCondition condition) {}

  /** The offer behind a booking that started as a quote. */
  public record QuoteInfo(
      String sourceText, boolean aiUsed, BigDecimal total, Instant validUntil) {}

  /** A damage report with its photos. */
  @Schema(name = "DamageReport")
  public record Damage(
      UUID id,
      UUID lineId,
      String itemName,
      UUID unitId,
      String unitTag,
      String note,
      BigDecimal charge,
      List<PhotoResponse> photos,
      String recordedBy,
      Instant createdAt) {}
}
