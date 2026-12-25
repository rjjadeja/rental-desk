package com.rentaldesk.quote.api;

import com.rentaldesk.availability.domain.RentalPeriod;
import com.rentaldesk.booking.api.BookingDetail;
import com.rentaldesk.booking.api.BookingDetails;
import com.rentaldesk.booking.api.BookingOperations;
import com.rentaldesk.booking.api.BookingRequests;
import com.rentaldesk.booking.api.BookingRequests.LineInput;
import com.rentaldesk.booking.domain.BookingSource;
import com.rentaldesk.booking.domain.NewBooking;
import com.rentaldesk.common.api.Idempotent;
import com.rentaldesk.common.api.IdempotentResponses;
import com.rentaldesk.common.domain.IdempotencyService;
import com.rentaldesk.common.domain.Texts;
import com.rentaldesk.customer.api.CustomerInput;
import com.rentaldesk.quote.domain.QuoteService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/quotes")
@RequiredArgsConstructor
@Tag(name = "Quotes")
class QuoteController {

  private final IdempotencyService idempotency;
  private final QuoteService quotes;
  private final BookingOperations operations;
  private final BookingDetails details;

  record QuoteCreate(
      UUID enquiryId,
      UUID customerId,
      @Valid CustomerInput newCustomer,
      @NotNull Instant startAt,
      @NotNull Instant endAt,
      @NotNull @Size(min = 1, max = 20) List<@NotNull @Valid LineInput> lines,
      @Size(max = 2000) String notes) {

    QuoteCreate {
      notes = Texts.optional(notes);
    }

    NewBooking toBooking(String idempotencyKey) {
      BookingRequests.requireOneCustomer(customerId, newCustomer);
      return new NewBooking(
          enquiryId == null ? BookingSource.STAFF : BookingSource.ENQUIRY,
          customerId,
          newCustomer == null ? null : newCustomer.toDetails("newCustomer.phone"),
          new RentalPeriod(startAt, endAt),
          lines.stream().map(LineInput::toLine).toList(),
          notes,
          idempotencyKey);
    }
  }

  @Idempotent
  @PostMapping
  @Operation(operationId = "createQuote", summary = "Create a quote")
  @ApiResponse(
      responseCode = "201",
      content =
          @Content(
              mediaType = "application/json",
              schema = @Schema(implementation = BookingDetail.class)))
  ResponseEntity<String> create(
      @RequestHeader(IdempotentResponses.KEY_HEADER) String key,
      @Valid @RequestBody QuoteCreate body,
      HttpServletRequest http) {
    NewBooking booking = body.toBooking(key);
    return IdempotentResponses.send(
        idempotency.execute(
            IdempotentResponses.request(http, body),
            HttpStatus.CREATED.value(),
            () -> details.load(quotes.create(booking, body.enquiryId()).getId())));
  }

  @PostMapping("/{quoteId}/accept")
  @Operation(operationId = "acceptQuote", summary = "Accept a quote and hold the items")
  BookingDetail accept(@PathVariable UUID quoteId) {
    return operations.accept(quoteId);
  }
}
