package com.rentaldesk.quote.api;

import com.rentaldesk.availability.domain.AvailabilityService;
import com.rentaldesk.availability.domain.PeriodRules;
import com.rentaldesk.availability.domain.RentalPeriod;
import com.rentaldesk.booking.api.BookingRequests.LineInput;
import com.rentaldesk.booking.domain.BookingService.Estimate;
import com.rentaldesk.booking.domain.PricingCalculator;
import com.rentaldesk.booking.domain.ReservationMaintenance;
import com.rentaldesk.catalogue.domain.CatalogueService;
import com.rentaldesk.catalogue.domain.Item;
import com.rentaldesk.catalogue.domain.StockedItem;
import com.rentaldesk.common.api.Idempotent;
import com.rentaldesk.common.api.IdempotentResponses;
import com.rentaldesk.common.domain.AppProperties;
import com.rentaldesk.common.domain.IdempotencyService;
import com.rentaldesk.common.domain.Money;
import com.rentaldesk.common.domain.PageQuery;
import com.rentaldesk.common.domain.PageResponse;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.Texts;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.customer.api.CustomerInput;
import com.rentaldesk.customer.domain.CustomerDetails;
import com.rentaldesk.demo.domain.DemoShop;
import com.rentaldesk.quote.domain.QuoteService;
import com.rentaldesk.quote.domain.QuoteService.PublicRequest;
import com.rentaldesk.quote.domain.QuoteService.Receipt;
import com.rentaldesk.tenant.domain.Currency;
import com.rentaldesk.tenant.domain.ShopService;
import com.rentaldesk.tenant.domain.Tenant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The shop page. It needs no sign in and never shows customers, units or bookings. */
@RestController
@RequestMapping("/api/v1/public")
@RequiredArgsConstructor
@SecurityRequirements
@Tag(name = "Public")
class PublicController {

  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

  private final ShopService shops;
  private final CatalogueService catalogue;
  private final AvailabilityService availability;
  private final ReservationMaintenance maintenance;
  private final IdempotencyService idempotency;
  private final QuoteService quotes;
  private final AppProperties properties;
  private final TimeSource time;

  record PublicConfig(boolean demoMode, DemoAccess demo) {}

  record DemoAccess(String shopSlug, String email, String password, int resetEveryHours) {}

  record PublicShop(
      String slug,
      String name,
      String description,
      String contactPhone,
      String contactEmail,
      String timezone,
      Currency currency,
      String pickupTime,
      String returnTime,
      LocalDate earliestStartDate,
      boolean isDemo) {}

  record PublicItem(
      UUID id, String name, String description, BigDecimal dailyRate, BigDecimal deposit) {

    static PublicItem of(StockedItem stocked) {
      Item item = stocked.item();
      return new PublicItem(
          item.getId(),
          item.getName(),
          item.getDescription(),
          item.getDailyRate(),
          item.getDeposit());
    }
  }

  record PublicAvailability(
      LocalDate from, LocalDate to, int rentalDays, List<PublicItemAvailability> items) {}

  record PublicItemAvailability(
      UUID itemId, int availableQuantity, BigDecimal rentalPerUnit, BigDecimal depositPerUnit) {}

  record PublicBookingRequest(
      @NotNull @Size(min = 1, max = 120) String name,
      @NotNull @Pattern(regexp = Texts.PHONE) String phone,
      @Pattern(regexp = Texts.EMAIL) @Size(max = 254) String email,
      @NotNull LocalDate startDate,
      @NotNull LocalDate endDate,
      @NotNull @Size(min = 1, max = 20) List<@NotNull @Valid LineInput> lines,
      @Size(max = 1000) String message,
      @Size(max = 200) String website) {

    PublicBookingRequest {
      name = Texts.strip(name);
      phone = Texts.strip(phone);
      email = Texts.email(email);
      message = Texts.optional(message);
      website = Texts.optional(website);
    }

    PublicRequest toRequest(Tenant shop, String idempotencyKey) {
      CustomerInput.requirePhoneDigits("phone", phone);
      return new PublicRequest(
          new CustomerDetails(name, phone, email, null),
          new RentalPeriod(shop.pickupOn(startDate), shop.returnOn(endDate)),
          lines.stream().map(LineInput::toLine).toList(),
          message,
          idempotencyKey);
    }
  }

  record PublicBookingReceipt(
      String reference,
      LocalDate startDate,
      LocalDate endDate,
      int rentalDays,
      BigDecimal estimatedTotal,
      BigDecimal depositTotal,
      Currency currency,
      Instant validUntil) {}

  @GetMapping("/config")
  @Operation(operationId = "getPublicConfig", summary = "Demo settings for the sign in page")
  PublicConfig config() {
    boolean demo = properties.demo().enabled();
    return new PublicConfig(
        demo,
        demo
            ? new DemoAccess(
                DemoShop.SLUG, DemoShop.OWNER_EMAIL, DemoShop.PASSWORD, DemoShop.RESET_HOURS)
            : null);
  }

  @GetMapping("/shops/{slug}")
  @Operation(operationId = "getPublicShop", summary = "Shop page header")
  PublicShop shop(@PathVariable @Pattern(regexp = Texts.SLUG) String slug) {
    return shops.inShop(slug, this::describe);
  }

  @GetMapping("/shops/{slug}/items")
  @Operation(operationId = "listPublicItems", summary = "Active items")
  PageResponse<PublicItem> items(
      @PathVariable @Pattern(regexp = Texts.SLUG) String slug,
      @Valid @ParameterObject PageQuery page,
      @RequestParam(required = false) @Size(max = 120) String q) {
    return shops.inShop(
        slug,
        shop ->
            catalogue.list(
                new CatalogueService.ItemFilter(q, null, true, Sort.by("name", "id")),
                page,
                PublicItem::of));
  }

  @GetMapping("/shops/{slug}/availability")
  @Operation(operationId = "getPublicAvailability", summary = "Free quantity for dates")
  PublicAvailability availability(
      @PathVariable @Pattern(regexp = Texts.SLUG) String slug,
      @RequestParam @Size(min = 1, max = 20) List<UUID> itemId,
      @RequestParam LocalDate from,
      @RequestParam LocalDate to) {
    return shops.inShop(slug, shop -> free(shop, itemId.stream().distinct().toList(), from, to));
  }

  @Idempotent
  @PostMapping("/shops/{slug}/booking-requests")
  @Operation(operationId = "createBookingRequest", summary = "Send a booking request")
  @ApiResponse(
      responseCode = "201",
      content =
          @Content(
              mediaType = "application/json",
              schema = @Schema(implementation = PublicBookingReceipt.class)))
  ResponseEntity<?> request(
      @PathVariable @Pattern(regexp = Texts.SLUG) String slug,
      @RequestHeader(IdempotentResponses.KEY_HEADER) String key,
      @Valid @RequestBody PublicBookingRequest body,
      HttpServletRequest http) {
    return shops.inShop(
        slug,
        shop -> {
          PublicRequest request = body.toRequest(shop, key);
          if (body.website() != null) {
            return ResponseEntity.status(HttpStatus.CREATED)
                .body(receipt(quotes.pretend(request), body, shop));
          }
          maintenance.refresh(body.lines().stream().map(LineInput::itemId).toList());
          return IdempotentResponses.send(
              idempotency.execute(
                  IdempotentResponses.request(http, body),
                  HttpStatus.CREATED.value(),
                  () -> receipt(quotes.request(request), body, shop)));
        });
  }

  private PublicShop describe(Tenant shop) {
    Instant now = time.now();
    LocalDate today = shop.localDate(now);
    return new PublicShop(
        shop.getSlug(),
        shop.getName(),
        shop.getDescription(),
        shop.getContactPhone(),
        shop.getContactEmail(),
        shop.getTimezone(),
        shop.getCurrency(),
        format(shop.getPickupTime()),
        format(shop.getReturnTime()),
        now.isAfter(shop.pickupOn(today)) ? today.plusDays(1) : today,
        shop.isDemo());
  }

  private static String format(LocalTime value) {
    return value.format(TIME);
  }

  private PublicAvailability free(Tenant shop, List<UUID> ids, LocalDate from, LocalDate to) {
    RentalPeriod period = new RentalPeriod(shop.pickupOn(from), shop.returnOn(to));
    PeriodRules.requireBookable(period, time.now());
    int days = PricingCalculator.rentalDays(period, shop.zone());
    Map<UUID, StockedItem> found = catalogue.find(ids);
    List<PublicItemAvailability> items =
        ids.stream()
            .map(id -> {
              StockedItem item = found.get(id);
              if (item == null || !item.item().isActive()) {
                throw ProblemException.notFound();
              }
              return new PublicItemAvailability(
                  id,
                  availability.freeQuantity(item, period),
                  Money.round(item.item().getDailyRate().multiply(BigDecimal.valueOf(days))),
                  item.item().getDeposit());
            })
            .toList();
    return new PublicAvailability(from, to, days, items);
  }

  private static PublicBookingReceipt receipt(
      Receipt receipt, PublicBookingRequest request, Tenant shop) {
    Estimate estimate = receipt.estimate();
    return new PublicBookingReceipt(
        receipt.reference(),
        request.startDate(),
        request.endDate(),
        estimate.days(),
        estimate.totals().rentalTotal(),
        estimate.totals().depositTotal(),
        shop.getCurrency(),
        estimate.validUntil());
  }
}
