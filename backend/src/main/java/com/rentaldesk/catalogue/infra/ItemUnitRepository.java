package com.rentaldesk.catalogue.infra;

import com.rentaldesk.catalogue.domain.ItemUnit;
import com.rentaldesk.catalogue.domain.UnitCondition;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ItemUnitRepository extends JpaRepository<ItemUnit, UUID> {

  /** Number of usable units of an item. */
  interface UnitCount {
    UUID getItemId();

    long getUnits();
  }

  Optional<ItemUnit> findByIdAndItemId(UUID id, UUID itemId);

  List<ItemUnit> findByItemIdAndActiveTrueOrderByTagAscIdAsc(UUID itemId);

  @Query(
      "SELECT u FROM ItemUnit u WHERE u.itemId = :itemId AND (:active IS NULL OR u.active = :active)")
  Page<ItemUnit> search(UUID itemId, Boolean active, Pageable page);

  @Query(
      """
      SELECT u.itemId AS itemId, count(u) AS units FROM ItemUnit u
      WHERE u.itemId IN :itemIds AND u.active AND u.condition <> :unusable
      GROUP BY u.itemId
      """)
  List<UnitCount> countUsable(Collection<UUID> itemIds, UnitCondition unusable);
}
