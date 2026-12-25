package com.rentaldesk.booking.api;

import com.rentaldesk.booking.api.BookingRequests.CancelRequest;
import com.rentaldesk.booking.api.BookingRequests.CloseRequest;
import com.rentaldesk.booking.api.BookingRequests.ConfirmRequest;
import com.rentaldesk.booking.api.BookingRequests.DamageReportCreate;
import com.rentaldesk.booking.api.BookingRequests.HandoverRequest;
import com.rentaldesk.booking.api.BookingRequests.PaymentCreate;
import com.rentaldesk.booking.api.BookingRequests.ReassignUnitsRequest;
import com.rentaldesk.booking.api.BookingRequests.ReturnRequest;
import com.rentaldesk.booking.domain.BookingLifecycle;
import com.rentaldesk.booking.domain.BookingLifecycle.LateFeeOverride;
import com.rentaldesk.booking.domain.DamageRecorder;
import com.rentaldesk.common.api.Idempotent;
import com.rentaldesk.common.api.IdempotentResponses;
import com.rentaldesk.common.domain.Money;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.Texts;
import com.rentaldesk.ledger.domain.PaymentType;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/bookings/{bookingId}")
@RequiredArgsConstructor
class BookingLifecycleController {

  private static final String JSON = "application/json";

  private final BookingOperations operations;
  private final BookingLifecycle lifecycle;
  private final DamageRecorder damage;

  @Idempotent
  @PostMapping("/confirm")
  @Tag(name = "Bookings")
  @Operation(operationId = "confirmBooking", summary = "Record the advance and confirm")
  @ApiResponse(
      responseCode = "200",
      content = @Content(mediaType = JSON, schema = @Schema(implementation = BookingDetail.class)))
  ResponseEntity<String> confirm(
      @PathVariable UUID bookingId,
      @RequestHeader(IdempotentResponses.KEY_HEADER) String key,
      @Valid @RequestBody ConfirmRequest body,
      HttpServletRequest http) {
    BookingLifecycle.Advance advance =
        new BookingLifecycle.Advance(
            Money.parse(body.advance().amount()),
            body.advance().method(),
            Texts.optional(body.advance().reference()),
            key);
    return operations.changeOnce(
        IdempotentResponses.request(http, body),
        bookingId,
        HttpStatus.OK,
        id -> lifecycle.confirm(id, advance));
  }

  @PostMapping("/handover")
  @Tag(name = "Bookings")
  @Operation(operationId = "handOverBooking", summary = "Hand the items over")
  BookingDetail handOver(@PathVariable UUID bookingId, @Valid @RequestBody HandoverRequest body) {
    return operations.change(bookingId, id -> lifecycle.handOver(id, Texts.optional(body.note())));
  }

  @PostMapping("/return")
  @Tag(name = "Bookings")
  @Operation(operationId = "returnBooking", summary = "Take the items back")
  BookingDetail takeBack(@PathVariable UUID bookingId, @Valid @RequestBody ReturnRequest body) {
    BookingRequests.requireOwnerFor(body.lateFeeOverride());
    LateFeeOverride override =
        body.lateFeeOverride() == null
            ? null
            : new LateFeeOverride(
                Money.parse(body.lateFeeOverride().amount()), body.lateFeeOverride().reason());
    return operations.change(
        bookingId,
        id -> lifecycle.takeBack(id, body.returnedAt(), Texts.optional(body.note()), override));
  }

  @PostMapping("/close")
  @Tag(name = "Bookings")
  @Operation(operationId = "closeBooking", summary = "Settle the deposit and close")
  BookingDetail close(@PathVariable UUID bookingId, @Valid @RequestBody CloseRequest body) {
    BookingRequests.requireOwnerFor(body.writeOff());
    String reason = body.writeOff() == null ? null : body.writeOff().reason();
    return operations.change(bookingId, id -> lifecycle.close(id, body.refundMethod(), reason));
  }

  @PostMapping("/cancel")
  @Tag(name = "Bookings")
  @Operation(operationId = "cancelBooking", summary = "Cancel")
  BookingDetail cancel(@PathVariable UUID bookingId, @Valid @RequestBody CancelRequest body) {
    return operations.change(
        bookingId,
        id ->
            lifecycle.cancel(
                id, body.reason(), Money.parse(body.rentalRefund()), body.refundMethod()));
  }

  @PutMapping("/lines/{lineId}/units")
  @Tag(name = "Bookings")
  @Operation(operationId = "reassignUnits", summary = "Change the reserved units of a line")
  BookingDetail reassignUnits(
      @PathVariable UUID bookingId,
      @PathVariable UUID lineId,
      @Valid @RequestBody ReassignUnitsRequest body) {
    BookingRequests.requireUnique("unitIds", body.unitIds());
    return operations.reassignUnits(bookingId, lineId, body.unitIds());
  }

  @Idempotent
  @PostMapping("/payments")
  @Tag(name = "Ledger")
  @Operation(operationId = "recordPayment", summary = "Record a balance or deposit payment")
  @ApiResponse(
      responseCode = "201",
      content = @Content(mediaType = JSON, schema = @Schema(implementation = BookingDetail.class)))
  ResponseEntity<String> recordPayment(
      @PathVariable UUID bookingId,
      @RequestHeader(IdempotentResponses.KEY_HEADER) String key,
      @Valid @RequestBody PaymentCreate body,
      HttpServletRequest http) {
    BigDecimal amount = Money.parse(body.amount());
    if (!Money.isPositive(amount)) {
      throw ProblemException.invalid("amount", "must be above zero");
    }
    return operations.changeOnce(
        IdempotentResponses.request(http, body),
        bookingId,
        HttpStatus.CREATED,
        id ->
            lifecycle.recordPayment(
                id,
                PaymentType.valueOf(body.type().name()),
                amount,
                body.method(),
                Texts.optional(body.reference()),
                key));
  }

  @Idempotent
  @PostMapping("/damage-reports")
  @Tag(name = "Ledger")
  @Operation(operationId = "createDamageReport", summary = "Record damage")
  @ApiResponse(
      responseCode = "201",
      content = @Content(mediaType = JSON, schema = @Schema(implementation = BookingDetail.class)))
  ResponseEntity<String> recordDamage(
      @PathVariable UUID bookingId,
      @RequestHeader(IdempotentResponses.KEY_HEADER) String key,
      @Valid @RequestBody DamageReportCreate body,
      HttpServletRequest http) {
    BookingRequests.requireUnique("photoIds", body.photoIds());
    DamageRecorder.Input input =
        new DamageRecorder.Input(
            body.lineId(),
            body.unitId(),
            body.note(),
            Money.parse(body.charge()),
            body.photoIds(),
            body.markUnitNeedsRepair(),
            key);
    return operations.changeOnce(
        IdempotentResponses.request(http, body),
        bookingId,
        HttpStatus.CREATED,
        id -> damage.record(id, input));
  }
}
