package com.rentaldesk.catalogue.infra;

import com.rentaldesk.catalogue.domain.Item;
import com.rentaldesk.catalogue.domain.ItemKind;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ItemRepository extends JpaRepository<Item, UUID> {

  Optional<Item> findOneById(UUID id);

  List<Item> findByIdIn(Collection<UUID> ids);

  List<Item> findByActiveTrueOrderByNameAsc();

  @Query(
      """
      SELECT i FROM Item i
      WHERE i.active = :active AND (:kind IS NULL OR i.kind = :kind)
        AND lower(i.name) LIKE :pattern ESCAPE '\\'
      """)
  Page<Item> search(String pattern, ItemKind kind, boolean active, Pageable page);
}
