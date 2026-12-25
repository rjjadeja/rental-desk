package com.rentaldesk.booking.api;

import com.rentaldesk.booking.api.BookingRequests.BookingCreate;
import com.rentaldesk.booking.api.BookingRequests.BookingUpdate;
import com.rentaldesk.booking.domain.BookingReader;
import com.rentaldesk.booking.domain.BookingService;
import com.rentaldesk.booking.domain.BookingStatus;
import com.rentaldesk.booking.domain.BookingSummary;
import com.rentaldesk.booking.infra.BookingQueries.Filter;
import com.rentaldesk.booking.infra.BookingQueries.Order;
import com.rentaldesk.common.api.Idempotent;
import com.rentaldesk.common.api.IdempotentResponses;
import com.rentaldesk.common.domain.AuditEntry;
import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.PageQuery;
import com.rentaldesk.common.domain.PageResponse;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.tenant.domain.ShopService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/bookings")
@RequiredArgsConstructor
@Tag(name = "Bookings")
class BookingController {

  private final BookingOperations operations;
  private final BookingService bookings;
  private final BookingReader reader;
  private final BookingDetails details;
  private final ShopService shops;

  @GetMapping
  @Operation(operationId = "listBookings", summary = "List bookings")
  PageResponse<BookingSummary> list(
      @Valid @ParameterObject PageQuery page,
      @RequestParam(required = false) List<BookingStatus> status,
      @RequestParam(required = false) UUID customerId,
      @RequestParam(required = false) @Size(max = 120) String q,
      @RequestParam(required = false) LocalDate from,
      @RequestParam(required = false) LocalDate to,
      @RequestParam(defaultValue = "createdAt,desc")
          @Pattern(regexp = "startAt,asc|startAt,desc|createdAt,desc")
          String sort) {
    if (from != null && to != null && to.isBefore(from)) {
      throw new ProblemException(ErrorCode.INVALID_PERIOD, "The end is before the start.");
    }
    ZoneId zone = shops.current().zone();
    Instant endsAfter = from == null ? null : from.atStartOfDay(zone).toInstant();
    Instant startsBefore = to == null ? null : to.plusDays(1).atStartOfDay(zone).toInstant();
    Order order =
        switch (sort) {
          case "startAt,asc" -> Order.START_ASC;
          case "startAt,desc" -> Order.START_DESC;
          default -> Order.CREATED_DESC;
        };
    return reader.list(new Filter(status, customerId, q, endsAfter, startsBefore), order, page);
  }

  @Idempotent
  @PostMapping
  @Operation(operationId = "createBooking", summary = "Create a booking and hold the items")
  @ApiResponse(
      responseCode = "201",
      content =
          @Content(
              mediaType = "application/json",
              schema = @Schema(implementation = BookingDetail.class)))
  ResponseEntity<String> create(
      @RequestHeader(IdempotentResponses.KEY_HEADER) String key,
      @Valid @RequestBody BookingCreate body,
      HttpServletRequest http) {
    return operations.createHold(IdempotentResponses.request(http, body), body.toBooking(key));
  }

  @GetMapping("/{bookingId}")
  @Operation(operationId = "getBooking", summary = "Read a booking")
  BookingDetail get(@PathVariable UUID bookingId) {
    return details.load(bookingId);
  }

  @PatchMapping("/{bookingId}")
  @Operation(operationId = "updateBooking", summary = "Edit a booking")
  BookingDetail update(@PathVariable UUID bookingId, @Valid @RequestBody BookingUpdate body) {
    BookingService.Change change = body.toChange();
    return operations.change(bookingId, id -> bookings.edit(id, change));
  }

  @GetMapping("/{bookingId}/history")
  @Operation(operationId = "listBookingHistory", summary = "Audit entries of a booking")
  PageResponse<AuditEntry> history(
      @PathVariable UUID bookingId, @Valid @ParameterObject PageQuery page) {
    return reader.history(bookingId, page);
  }
}
