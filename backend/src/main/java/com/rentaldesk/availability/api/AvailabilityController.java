package com.rentaldesk.availability.api;

import com.rentaldesk.availability.domain.AvailabilityService;
import com.rentaldesk.availability.domain.PeriodRules;
import com.rentaldesk.availability.domain.RentalPeriod;
import com.rentaldesk.availability.domain.ReservationBlock;
import com.rentaldesk.catalogue.domain.ItemKind;
import com.rentaldesk.catalogue.domain.ItemUnit;
import com.rentaldesk.catalogue.domain.UnitCondition;
import com.rentaldesk.common.domain.TimeSource;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/availability")
@RequiredArgsConstructor
@Tag(name = "Availability")
class AvailabilityController {

  private static final int MAX_CALENDAR_DAYS = 92;

  private final AvailabilityService availability;
  private final TimeSource time;

  @Schema(name = "Availability")
  record AvailabilityResponse(
      UUID itemId,
      ItemKind kind,
      Instant from,
      Instant to,
      int totalQuantity,
      int availableQuantity,
      List<UnitAvailability> units) {}

  record UnitAvailability(UUID unitId, String tag, UnitCondition condition, boolean available) {}

  record CalendarUnit(UUID unitId, String tag, UnitCondition condition) {

    static CalendarUnit of(ItemUnit unit) {
      return new CalendarUnit(unit.getId(), unit.getTag(), unit.getCondition());
    }
  }

  @Schema(name = "AvailabilityCalendar")
  record CalendarResponse(
      UUID itemId,
      ItemKind kind,
      LocalDate from,
      LocalDate to,
      String timezone,
      List<AvailabilityService.Day> days,
      List<CalendarUnit> units,
      List<ReservationBlock> blocks) {}

  @GetMapping
  @Operation(operationId = "getAvailability", summary = "Free quantity and units for a period")
  AvailabilityResponse free(
      @RequestParam UUID itemId, @RequestParam Instant from, @RequestParam Instant to) {
    RentalPeriod period = new RentalPeriod(from, to);
    PeriodRules.requireValid(period, time.now());
    AvailabilityService.Free free = availability.free(itemId, period);
    return new AvailabilityResponse(
        itemId,
        free.item().item().getKind(),
        period.startAt(),
        period.endAt(),
        free.item().stock(),
        free.quantity(),
        free.units().stream()
            .map(state ->
                new UnitAvailability(
                    state.unit().getId(),
                    state.unit().getTag(),
                    state.unit().getCondition(),
                    state.available()))
            .toList());
  }

  @GetMapping("/calendar")
  @Operation(operationId = "getAvailabilityCalendar", summary = "Calendar of one item")
  CalendarResponse calendar(
      @RequestParam UUID itemId, @RequestParam LocalDate from, @RequestParam LocalDate to) {
    if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) >= MAX_CALENDAR_DAYS) {
      throw PeriodRules.invalid("The calendar shows 1 to 92 days.");
    }
    AvailabilityService.Calendar calendar = availability.calendar(itemId, from, to);
    return new CalendarResponse(
        itemId,
        calendar.item().item().getKind(),
        from,
        to,
        calendar.zone().getId(),
        calendar.days(),
        calendar.units().stream().map(CalendarUnit::of).toList(),
        calendar.blocks());
  }
}
