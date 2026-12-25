package com.rentaldesk.availability.domain;

import com.rentaldesk.availability.infra.ReservationRepository;
import com.rentaldesk.catalogue.domain.CatalogueService;
import com.rentaldesk.catalogue.domain.ItemUnit;
import com.rentaldesk.catalogue.domain.StockedItem;
import com.rentaldesk.catalogue.domain.UnitCondition;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.tenant.domain.ShopService;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side of the reservations: what is free, and when. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AvailabilityService {

  private final CatalogueService catalogue;
  private final ReservationRepository reservations;
  private final ReservationService stock;
  private final ShopService shops;
  private final TimeSource time;

  /** Free stock of one item. The unit list is empty for counted items. */
  public record Free(StockedItem item, int quantity, List<UnitState> units) {}

  /** Whether one unit is free. */
  public record UnitState(ItemUnit unit, boolean available) {}

  /** Stock of one local day. */
  public record Day(LocalDate date, int total, int available) {}

  /** Calendar of one item. */
  public record Calendar(
      StockedItem item,
      ZoneId zone,
      List<Day> days,
      List<ItemUnit> units,
      List<ReservationBlock> blocks) {}

  public Free free(UUID itemId, RentalPeriod rental) {
    StockedItem item = catalogue.get(itemId);
    ReservedPeriod period = rental.withBuffer(item.item().getBufferHours());
    if (!item.item().isUnique()) {
      return new Free(item, stock.available(item, period), List.of());
    }
    Set<UUID> free = new HashSet<>(reservations.freeUnits(itemId, period));
    List<UnitState> units =
        catalogue.activeUnits(itemId).stream()
            .map(unit -> new UnitState(unit, free.contains(unit.getId())))
            .toList();
    return new Free(item, free.size(), units);
  }

  public int freeQuantity(StockedItem item, RentalPeriod rental) {
    return stock.available(item, rental.withBuffer(item.item().getBufferHours()));
  }

  public Calendar calendar(UUID itemId, LocalDate from, LocalDate to) {
    StockedItem item = catalogue.get(itemId);
    ZoneId zone = shops.current().zone();
    List<ItemUnit> units = catalogue.activeUnits(itemId);
    ReservedPeriod range =
        new ReservedPeriod(
            from.atStartOfDay(zone).toInstant(), to.plusDays(1).atStartOfDay(zone).toInstant());
    List<ReservationBlock> blocks = reservations.blocks(itemId, range, time.now());
    List<Day> days = new ArrayList<>();
    for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
      Instant start = day.atStartOfDay(zone).toInstant();
      Instant end = day.plusDays(1).atStartOfDay(zone).toInstant();
      int free =
          item.item().isUnique()
              ? freeUnits(units, blocks, start, end)
              : Math.max(0, item.stock() - peak(blocks, start, end));
      days.add(new Day(day, item.stock(), free));
    }
    return new Calendar(item, zone, days, units, blocks);
  }

  public List<AffectedBooking> affectedBy(UUID bookingId, Instant now, Instant startsBefore) {
    return reservations.affectedBy(bookingId, now, startsBefore);
  }

  private static int freeUnits(
      List<ItemUnit> units, List<ReservationBlock> blocks, Instant start, Instant end) {
    Set<UUID> taken = new HashSet<>();
    blocks.stream()
        .filter(block -> overlaps(block, start, end))
        .forEach(block -> taken.add(block.unitId()));
    return (int)
        units.stream()
            .filter(unit -> unit.getCondition() != UnitCondition.NEEDS_REPAIR)
            .filter(unit -> !taken.contains(unit.getId()))
            .count();
  }

  private static int peak(List<ReservationBlock> blocks, Instant start, Instant end) {
    Set<Instant> moments = new TreeSet<>(Set.of(start));
    blocks.stream()
        .map(ReservationBlock::from)
        .filter(from -> from.isAfter(start) && from.isBefore(end))
        .forEach(moments::add);
    return moments.stream()
        .mapToInt(moment ->
            blocks.stream()
                .filter(block -> !block.from().isAfter(moment) && moment.isBefore(block.to()))
                .mapToInt(ReservationBlock::quantity)
                .sum())
        .max()
        .orElse(0);
  }

  private static boolean overlaps(ReservationBlock block, Instant start, Instant end) {
    return new ReservedPeriod(block.from(), block.to()).overlaps(start, end);
  }
}
