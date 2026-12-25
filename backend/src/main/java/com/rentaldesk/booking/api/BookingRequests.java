package com.rentaldesk.booking.api;

import com.rentaldesk.availability.domain.RentalPeriod;
import com.rentaldesk.booking.domain.BookingService;
import com.rentaldesk.booking.domain.BookingSource;
import com.rentaldesk.booking.domain.NewBooking;
import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.MoneyFormat;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.Texts;
import com.rentaldesk.customer.api.CustomerInput;
import com.rentaldesk.ledger.domain.PaymentMethod;
import com.rentaldesk.tenant.domain.TenantContext;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Request bodies of the booking endpoints. */
public final class BookingRequests {

  private static final String NEW_CUSTOMER = "newCustomer";

  private BookingRequests() {}

  /** An item with a quantity. */
  public record LineInput(@NotNull UUID itemId, @NotNull @Min(1) @Max(100000) Integer quantity) {

    public NewBooking.LineRequest toLine() {
      return new NewBooking.LineRequest(itemId, quantity, null);
    }
  }

  record BookingLineInput(
      @NotNull UUID itemId,
      @NotNull @Min(1) @Max(100000) Integer quantity,
      @Size(max = 100) List<@NotNull UUID> unitIds) {

    NewBooking.LineRequest toLine() {
      return new NewBooking.LineRequest(itemId, quantity, unitIds);
    }
  }

  record BookingCreate(
      UUID customerId,
      @Valid CustomerInput newCustomer,
      @NotNull Instant startAt,
      @NotNull Instant endAt,
      @NotNull @Size(min = 1, max = 20) List<@NotNull @Valid BookingLineInput> lines,
      @Size(max = 2000) String notes) {

    BookingCreate {
      notes = Texts.optional(notes);
    }

    NewBooking toBooking(String idempotencyKey) {
      requireOneCustomer(customerId, newCustomer);
      for (int i = 0; i < lines.size(); i++) {
        if (lines.get(i).unitIds() != null) {
          requireUnique("lines[" + i + "].unitIds", lines.get(i).unitIds());
        }
      }
      return new NewBooking(
          BookingSource.STAFF,
          customerId,
          newCustomer == null ? null : newCustomer.toDetails(NEW_CUSTOMER + ".phone"),
          new RentalPeriod(startAt, endAt),
          lines.stream().map(BookingLineInput::toLine).toList(),
          notes,
          idempotencyKey);
    }
  }

  /** Absent fields are unchanged. Notes sent as null are cleared. */
  record BookingUpdate(
      @NotNull @Min(0) Integer version,
      UUID customerId,
      Instant startAt,
      Instant endAt,
      @Size(min = 1, max = 20) List<@NotNull @Valid LineInput> lines,
      @Schema(implementation = String.class) JsonNode notes) {

    private static final int MAX_NOTES = 2000;

    BookingService.Change toChange() {
      if (customerId == null
          && startAt == null
          && endAt == null
          && lines == null
          && notes == null) {
        throw ProblemException.invalid("body", "must contain at least one change");
      }
      return new BookingService.Change(
          version,
          customerId,
          startAt,
          endAt,
          lines == null ? null : lines.stream().map(LineInput::toLine).toList(),
          notes != null,
          notesText());
    }

    /** A plain string field could not tell absent notes from notes sent as null. */
    private String notesText() {
      if (notes == null || notes.isNull()) {
        return null;
      }
      if (!notes.isString()) {
        throw ProblemException.invalid("notes", "has a wrong format");
      }
      if (notes.stringValue().length() > MAX_NOTES) {
        throw ProblemException.invalid("notes", "size must be between 0 and " + MAX_NOTES);
      }
      return Texts.optional(notes.stringValue());
    }
  }

  record ConfirmRequest(@NotNull @Valid AdvanceInput advance) {}

  record AdvanceInput(
      @NotNull @MoneyFormat String amount,
      PaymentMethod method,
      @Size(max = 100) String reference) {}

  record HandoverRequest(@Size(max = 500) String note) {}

  record ReturnRequest(
      Instant returnedAt,
      @Size(max = 500) String note,
      @Valid LateFeeOverrideInput lateFeeOverride) {}

  record LateFeeOverrideInput(
      @NotNull @MoneyFormat String amount, @NotNull @Size(min = 3, max = 300) String reason) {}

  record CancelRequest(
      @NotNull @Size(min = 1, max = 500) String reason,
      @MoneyFormat String rentalRefund,
      PaymentMethod refundMethod) {

    CancelRequest {
      reason = Texts.strip(reason);
    }
  }

  record CloseRequest(PaymentMethod refundMethod, @Valid WriteOff writeOff) {}

  record WriteOff(@NotNull @Size(min = 3, max = 300) String reason) {}

  /** The payments that staff enter themselves. */
  enum PaymentInputType {
    BALANCE,
    DEPOSIT_IN
  }

  record PaymentCreate(
      @NotNull PaymentInputType type,
      @NotNull @MoneyFormat String amount,
      @NotNull PaymentMethod method,
      @Size(max = 100) String reference) {}

  record DamageReportCreate(
      @NotNull UUID lineId,
      UUID unitId,
      @NotNull @Size(min = 3, max = 1000) String note,
      @NotNull @MoneyFormat(max = "10000000.00") String charge,
      @Size(max = 4) List<@NotNull UUID> photoIds,
      Boolean markUnitNeedsRepair) {

    DamageReportCreate {
      note = Texts.strip(note);
      photoIds = photoIds == null ? List.of() : photoIds;
      markUnitNeedsRepair = Boolean.TRUE.equals(markUnitNeedsRepair);
    }
  }

  record ReassignUnitsRequest(@NotNull @Size(min = 1, max = 100) List<@NotNull UUID> unitIds) {}

  public static void requireOneCustomer(UUID customerId, CustomerInput newCustomer) {
    if ((customerId == null) == (newCustomer == null)) {
      throw ProblemException.invalid(
          "customerId", "send exactly one of customerId and newCustomer");
    }
  }

  static void requireUnique(String field, List<UUID> ids) {
    if (new HashSet<>(ids).size() != ids.size()) {
      throw ProblemException.invalid(field, "must not contain duplicates");
    }
  }

  /** Only an owner may give up money. Checked after the body was validated. */
  static void requireOwnerFor(Object exception) {
    if (exception != null && !TenantContext.actor().isOwner()) {
      throw new ProblemException(ErrorCode.FORBIDDEN, "Only an owner of the shop can do this.");
    }
  }
}
