package com.rentaldesk.availability.domain;

import com.rentaldesk.availability.infra.ReservationRepository;
import com.rentaldesk.availability.infra.ReservationRepository.UnitOut;
import com.rentaldesk.catalogue.domain.CatalogueService;
import com.rentaldesk.catalogue.domain.ItemUnit;
import com.rentaldesk.catalogue.domain.StockedItem;
import com.rentaldesk.catalogue.domain.UnitCondition;
import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.infra.SqlErrors;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Every change of reservations. The caller runs in a transaction and has locked the items with
 * {@link #lockItems}; availability is then read in the next statement, which sees everything that
 * the previous holder of the lock has committed.
 */
@Service
@RequiredArgsConstructor
public class ReservationService {

  private final ReservationRepository reservations;
  private final CatalogueService catalogue;

  public void lockItems(Collection<UUID> itemIds) {
    reservations.lockItems(itemIds);
  }

  /** Checks that chosen units exist, can be used and match the quantity, whatever the dates. */
  public void requireValidSelection(StockRequest request) {
    List<UUID> chosen = request.unitIds();
    if (chosen == null || chosen.isEmpty() && !request.isUnique()) {
      return;
    }
    if (!request.isUnique()) {
      throw invalidSelection("Units can be chosen only for a UNIQUE item.");
    }
    if (chosen.size() != request.quantity()) {
      throw invalidSelection("The number of units must equal the quantity.");
    }
    if (!usableUnits(request.item().id()).keySet().containsAll(chosen)) {
      throw invalidSelection("A chosen unit is unknown, inactive or needs repair.");
    }
  }

  /** Reserves all requests, or none of them and names every item that does not fit. */
  public void reserve(UUID bookingId, List<StockRequest> requests, RentalPeriod rental) {
    List<StockConflict> conflicts = new ArrayList<>();
    List<Runnable> inserts = new ArrayList<>();
    for (StockRequest request : requests) {
      ReservedPeriod period = rental.withBuffer(request.bufferHours());
      List<StockConflict> found = conflicts(request, period);
      conflicts.addAll(found);
      if (found.isEmpty()) {
        inserts.add(() -> insert(bookingId, request, period));
      }
    }
    if (!conflicts.isEmpty()) {
      throw conflict(conflicts);
    }
    inserts.forEach(Runnable::run);
  }

  private void insert(UUID bookingId, StockRequest request, ReservedPeriod period) {
    if (!request.isUnique()) {
      reservations.insertBulk(
          bookingId, request.lineId(), request.item().id(), request.quantity(), period);
      return;
    }
    List<UUID> free = reservations.freeUnits(request.item().id(), period);
    free.stream()
        .filter(unit -> request.unitIds() == null || request.unitIds().contains(unit))
        .limit(request.quantity())
        .forEach(unit -> reservations.insertUnit(bookingId, request.lineId(), unit, period));
  }

  /** What prevents these requests at this moment. Reserves nothing. */
  public List<StockConflict> findConflicts(List<StockRequest> requests, RentalPeriod rental) {
    return requests.stream()
        .flatMap(request -> conflicts(request, rental.withBuffer(request.bufferHours())).stream())
        .toList();
  }

  private List<StockConflict> conflicts(StockRequest request, ReservedPeriod period) {
    StockedItem item = request.item();
    if (request.unitIds() != null && request.isUnique()) {
      List<UUID> free = reservations.freeUnits(item.id(), period);
      Map<UUID, ItemUnit> units = usableUnits(item.id());
      return request.unitIds().stream()
          .filter(unit -> !free.contains(unit))
          .map(unit -> unitConflict(item, units.get(unit), period))
          .toList();
    }
    int available = available(item, period);
    if (available >= request.quantity()) {
      return List.of();
    }
    return List.of(
        new StockConflict(
            item.id(),
            item.name(),
            null,
            null,
            request.quantity(),
            available,
            reservations.takenPeriods(item.id(), null, period)));
  }

  private StockConflict unitConflict(StockedItem item, ItemUnit unit, ReservedPeriod period) {
    return new StockConflict(
        item.id(),
        item.name(),
        unit.getId(),
        unit.getTag(),
        1,
        0,
        reservations.takenPeriods(item.id(), unit.getId(), period));
  }

  int available(StockedItem item, ReservedPeriod period) {
    return item.item().isUnique()
        ? reservations.freeUnits(item.id(), period).size()
        : Math.max(0, item.stock() - reservations.bulkPeak(item.id(), period));
  }

  /**
   * Runs work that can hit the exclusion constraint. The item lock prevents that for code that
   * follows the lock order; for anything else the taken periods are read after the rollback.
   */
  public <T> T explainOverlap(Supplier<T> work, Supplier<List<StockConflict>> conflicts) {
    try {
      return work.get();
    } catch (RuntimeException e) {
      if (!SqlErrors.isOverlap(e)) {
        throw e;
      }
      throw conflict(conflicts.get());
    }
  }

  /** Replaces the units of one line. Units that stay keep their reservation. */
  public void reassign(UUID bookingId, StockRequest request, RentalPeriod rental) {
    List<UUID> current =
        reservations.reservedUnits(bookingId).stream()
            .filter(unit -> unit.lineId().equals(request.lineId()))
            .map(ReservedUnit::unitId)
            .toList();
    List<UUID> added = request.unitIds().stream().filter(id -> !current.contains(id)).toList();
    List<UUID> removed = current.stream().filter(id -> !request.unitIds().contains(id)).toList();
    if (!added.isEmpty()) {
      reserve(
          bookingId,
          List.of(
              new StockRequest(
                  request.lineId(), request.item(), added.size(), request.bufferHours(), added)),
          rental);
    }
    if (!removed.isEmpty()) {
      reservations.releaseUnits(request.lineId(), removed);
    }
  }

  public List<ReservedUnit> unitsOf(UUID bookingId) {
    return reservations.reservedUnits(bookingId);
  }

  /** Refuses a handover when a unit needs repair or something is still out with another booking. */
  public void requireOnShelf(UUID bookingId, List<StockRequest> requests) {
    Map<UUID, StockedItem> items =
        requests.stream()
            .map(StockRequest::item)
            .collect(Collectors.toMap(StockedItem::id, Function.identity()));
    List<StockConflict> broken =
        reservations.reservedUnits(bookingId).stream()
            .filter(unit -> unit.condition() == UnitCondition.NEEDS_REPAIR)
            .map(unit ->
                shelfConflict(items.get(unit.itemId()), unit.unitId(), unit.tag(), 1, 0, List.of()))
            .toList();
    if (!broken.isEmpty()) {
      throw new ProblemException(
              ErrorCode.UNIT_NEEDS_REPAIR, "Choose another unit or change its condition.")
          .with("conflicts", broken);
    }
    List<StockConflict> missing = new ArrayList<>();
    for (UnitOut out : reservations.unitsOutElsewhere(bookingId)) {
      missing.add(
          shelfConflict(
              items.get(out.itemId()), out.unitId(), out.tag(), 1, 0, List.of(out.period())));
    }
    for (StockRequest request : requests) {
      if (!request.isUnique()) {
        StockedItem item = request.item();
        int onShelf = Math.max(0, item.stock() - reservations.bulkQuantityOut(item.id()));
        if (request.quantity() > onShelf) {
          missing.add(
              shelfConflict(
                  item,
                  null,
                  null,
                  request.quantity(),
                  onShelf,
                  reservations.bulkPeriodsOut(item.id())));
        }
      }
    }
    if (!missing.isEmpty()) {
      throw new ProblemException(
              ErrorCode.ITEMS_NOT_RETURNED, "Something is still out with another booking.")
          .with("conflicts", missing);
    }
  }

  private static StockConflict shelfConflict(
      StockedItem item,
      UUID unitId,
      String tag,
      int requested,
      int available,
      List<ReservedPeriod> periods) {
    return new StockConflict(item.id(), item.name(), unitId, tag, requested, available, periods);
  }

  /** Starts the reservations of a booking now instead of at the agreed start. */
  public void startEarly(
      UUID bookingId, List<StockRequest> requests, Instant now, Instant agreedStart) {
    ReservedPeriod gap = new ReservedPeriod(now, agreedStart);
    List<ReservedUnit> units = reservations.reservedUnits(bookingId);
    List<StockConflict> conflicts =
        requests.stream()
            .map(request -> withUnits(request, units))
            .flatMap(request -> conflicts(request, gap).stream())
            .toList();
    if (!conflicts.isEmpty()) {
      throw conflict(conflicts);
    }
    reservations.moveStart(bookingId, now);
  }

  private static StockRequest withUnits(StockRequest request, List<ReservedUnit> units) {
    List<UUID> own =
        units.stream()
            .filter(unit -> unit.lineId().equals(request.lineId()))
            .map(ReservedUnit::unitId)
            .toList();
    return new StockRequest(
        request.lineId(),
        request.item(),
        request.quantity(),
        request.bufferHours(),
        own.isEmpty() ? null : own);
  }

  /** Moves the end of the reservations to a real or assumed return time plus buffer. */
  public void moveEnd(UUID bookingId, Instant rentalEnd) {
    reservations.moveEnd(bookingId, rentalEnd);
  }

  public void release(UUID bookingId) {
    reservations.release(bookingId);
  }

  private Map<UUID, ItemUnit> usableUnits(UUID itemId) {
    return catalogue.activeUnits(itemId).stream()
        .filter(unit -> unit.getCondition() != UnitCondition.NEEDS_REPAIR)
        .collect(Collectors.toMap(ItemUnit::getId, Function.identity()));
  }

  public static ProblemException conflict(List<StockConflict> conflicts) {
    return new ProblemException(
            ErrorCode.RESERVATION_CONFLICT, "Not everything is free in this period.")
        .with("conflicts", conflicts);
  }

  private static ProblemException invalidSelection(String detail) {
    return new ProblemException(ErrorCode.UNIT_SELECTION_INVALID, detail);
  }
}
