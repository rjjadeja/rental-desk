package com.rentaldesk.catalogue.domain;

import com.rentaldesk.catalogue.infra.ItemRepository;
import com.rentaldesk.catalogue.infra.ItemUnitRepository;
import com.rentaldesk.common.domain.AuditAction;
import com.rentaldesk.common.domain.AuditService;
import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.PageQuery;
import com.rentaldesk.common.domain.PageResponse;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.common.infra.TransactionRetry;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

/** Items and units. Anything that reduces stock takes the item lock before it checks. */
@Service
@RequiredArgsConstructor
public class CatalogueService {

  private final ItemRepository items;
  private final ItemUnitRepository units;
  private final ReservationGuard reservations;
  private final TransactionRetry transactions;
  private final AuditService audit;
  private final TimeSource time;

  /** Search conditions of the item list. */
  public record ItemFilter(String text, ItemKind kind, boolean active, Sort sort) {}

  /** The full new state of a unit. */
  public record UnitValues(String tag, UnitCondition condition, String notes, boolean active) {}

  public <T> PageResponse<T> list(ItemFilter filter, PageQuery page, Function<StockedItem, T> map) {
    String text = filter.text() == null ? "" : filter.text();
    Page<Item> found =
        items.search(
            Sql.contains(text), filter.kind(), filter.active(), page.sortedBy(filter.sort()));
    Map<UUID, StockedItem> stocked = withStock(found.getContent());
    return PageResponse.of(found, page, item -> map.apply(stocked.get(item.getId())));
  }

  public StockedItem get(UUID id) {
    Item item = items.findOneById(id).orElseThrow(ProblemException::notFound);
    return withStock(List.of(item)).get(id);
  }

  /** The items that exist in this shop, by id. Unknown ids are missing from the result. */
  public Map<UUID, StockedItem> find(Collection<UUID> ids) {
    return withStock(items.findByIdIn(ids));
  }

  public List<Item> activeItems() {
    return items.findByActiveTrueOrderByNameAsc();
  }

  public List<ItemUnit> activeUnits(UUID itemId) {
    return units.findByItemIdAndActiveTrueOrderByTagAscIdAsc(itemId);
  }

  private Map<UUID, StockedItem> withStock(List<Item> found) {
    Map<UUID, Integer> usable = new HashMap<>();
    List<UUID> unique = found.stream().filter(Item::isUnique).map(Item::getId).toList();
    if (!unique.isEmpty()) {
      units
          .countUsable(unique, UnitCondition.NEEDS_REPAIR)
          .forEach(count -> usable.put(count.getItemId(), (int) count.getUnits()));
    }
    return found.stream()
        .collect(
            Collectors.toMap(
                Item::getId,
                item ->
                    new StockedItem(
                        item,
                        item.isUnique()
                            ? usable.getOrDefault(item.getId(), 0)
                            : item.getTotalQuantity())));
  }

  public StockedItem create(ItemKind kind, Item.Values values) {
    requireQuantityFitsKind(kind, values.totalQuantity());
    return transactions.write(() -> {
      Item item = items.saveAndFlush(Item.create(kind, values, time.now()));
      audit.record(AuditAction.ITEM_CREATED, AuditService.ITEM, item.getId(), itemDetail(item));
      return withStock(List.of(item)).get(item.getId());
    });
  }

  public StockedItem update(UUID id, int version, Item.Values values, boolean active) {
    return transactions.write(() -> {
      Item item = lockedItem(id);
      if (item.getVersion() != version) {
        throw new ProblemException(ErrorCode.STALE_VERSION, "Reload the item and try again.")
            .with("currentVersion", item.getVersion());
      }
      requireQuantityFitsKind(item.getKind(), values.totalQuantity());
      if (!active && item.isActive()) {
        requireNoReservations(reservations.bookingsBlockingItem(id));
      }
      if (!item.isUnique() && values.totalQuantity() < item.getTotalQuantity()) {
        requireQuantityCoversReservations(id, values.totalQuantity());
      }
      item.apply(values, time.now());
      item.setActive(active, time.now());
      items.saveAndFlush(item);
      audit.record(AuditAction.ITEM_UPDATED, AuditService.ITEM, id, itemDetail(item));
      return withStock(List.of(item)).get(id);
    });
  }

  public void deactivate(UUID id) {
    transactions.run(() -> {
      Item item = lockedItem(id);
      if (item.isActive()) {
        requireNoReservations(reservations.bookingsBlockingItem(id));
        item.setActive(false, time.now());
        audit.record(AuditAction.ITEM_DEACTIVATED, AuditService.ITEM, id, Map.of());
      }
    });
  }

  public <T> PageResponse<T> listUnits(
      UUID itemId, Boolean active, PageQuery page, Function<ItemUnit, T> mapper) {
    requireItem(itemId);
    return PageResponse.of(
        units.search(itemId, active, page.sortedBy(Sort.by("tag", "id"))), page, mapper);
  }

  public ItemUnit createUnit(UUID itemId, String tag, UnitCondition condition, String notes) {
    return transactions.write(() -> {
      if (!requireItem(itemId).isUnique()) {
        throw new ProblemException(ErrorCode.ITEM_KIND_MISMATCH, "Only a UNIQUE item has units.");
      }
      ItemUnit unit =
          units.saveAndFlush(ItemUnit.create(itemId, tag, condition, notes, time.now()));
      audit.record(
          AuditAction.UNIT_CREATED,
          AuditService.UNIT,
          unit.getId(),
          Map.of("itemId", itemId, "condition", condition));
      return unit;
    });
  }

  public ItemUnit updateUnit(UUID itemId, UUID unitId, UnitValues values) {
    return transactions.write(() -> {
      ItemUnit unit = lockedUnit(itemId, unitId);
      if (!values.active() && unit.isActive()) {
        requireNoReservations(reservations.bookingsBlockingUnit(unitId));
      }
      unit.apply(values.tag(), values.condition(), values.notes(), time.now());
      unit.setActive(values.active(), time.now());
      units.saveAndFlush(unit);
      audit.record(
          AuditAction.UNIT_UPDATED,
          AuditService.UNIT,
          unitId,
          Map.of("itemId", itemId, "condition", values.condition(), "active", values.active()));
      return unit;
    });
  }

  public void deactivateUnit(UUID itemId, UUID unitId) {
    transactions.run(() -> {
      ItemUnit unit = lockedUnit(itemId, unitId);
      if (unit.isActive()) {
        requireNoReservations(reservations.bookingsBlockingUnit(unitId));
        unit.setActive(false, time.now());
        audit.record(
            AuditAction.UNIT_DEACTIVATED, AuditService.UNIT, unitId, Map.of("itemId", itemId));
      }
    });
  }

  /** Marks a unit after damage. Runs in the transaction of the damage report. */
  public void markNeedsRepair(UUID itemId, UUID unitId) {
    units
        .findByIdAndItemId(unitId, itemId)
        .orElseThrow(ProblemException::notFound)
        .markNeedsRepair(time.now());
  }

  private Item requireItem(UUID id) {
    return items.findOneById(id).orElseThrow(ProblemException::notFound);
  }

  private Item lockedItem(UUID id) {
    reservations.lockItem(id);
    return requireItem(id);
  }

  private ItemUnit lockedUnit(UUID itemId, UUID unitId) {
    reservations.lockItem(itemId);
    return units.findByIdAndItemId(unitId, itemId).orElseThrow(ProblemException::notFound);
  }

  private static void requireQuantityFitsKind(ItemKind kind, Integer totalQuantity) {
    if ((kind == ItemKind.BULK) != (totalQuantity != null)) {
      throw new ProblemException(
          ErrorCode.ITEM_KIND_MISMATCH,
          "totalQuantity is required for a BULK item and not allowed for a UNIQUE item.");
    }
  }

  private static void requireNoReservations(List<ReservationGuard.BlockingBooking> blocking) {
    if (!blocking.isEmpty()) {
      throw new ProblemException(
              ErrorCode.HAS_ACTIVE_RESERVATIONS, "Cancel or finish these bookings first.")
          .with("bookings", blocking);
    }
  }

  private void requireQuantityCoversReservations(UUID itemId, int newQuantity) {
    int peak = reservations.reservedPeakFromNow(itemId);
    if (newQuantity < peak) {
      throw new ProblemException(
              ErrorCode.QUANTITY_BELOW_RESERVED, "Up to " + peak + " are reserved at one moment.")
          .with("reservedPeak", peak);
    }
  }

  private static Map<String, Object> itemDetail(Item item) {
    Map<String, Object> detail = new HashMap<>();
    detail.put("kind", item.getKind());
    detail.put("dailyRate", item.getDailyRate());
    detail.put("deposit", item.getDeposit());
    detail.put("bufferHours", item.getBufferHours());
    detail.put("active", item.isActive());
    if (item.getTotalQuantity() != null) {
      detail.put("totalQuantity", item.getTotalQuantity());
    }
    return detail;
  }
}
