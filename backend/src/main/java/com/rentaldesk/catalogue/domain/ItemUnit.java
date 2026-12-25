package com.rentaldesk.catalogue.domain;

import com.rentaldesk.common.domain.AssignedIdEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.TenantId;

/** One tracked piece of a UNIQUE item. */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ItemUnit extends AssignedIdEntity {

  @Id private UUID id;
  @TenantId private UUID tenantId;
  private UUID itemId;
  private String tag;

  @Enumerated(EnumType.STRING)
  private UnitCondition condition;

  private String notes;
  private boolean active;
  private Instant createdAt;
  private Instant updatedAt;

  static ItemUnit create(
      UUID itemId, String tag, UnitCondition condition, String notes, Instant now) {
    ItemUnit unit = new ItemUnit();
    unit.id = UUID.randomUUID();
    unit.itemId = itemId;
    unit.active = true;
    unit.createdAt = now;
    unit.apply(tag, condition, notes, now);
    return unit;
  }

  void apply(String newTag, UnitCondition newCondition, String newNotes, Instant now) {
    tag = newTag;
    condition = newCondition;
    notes = newNotes;
    updatedAt = now;
  }

  void setActive(boolean active, Instant now) {
    this.active = active;
    this.updatedAt = now;
  }

  void markNeedsRepair(Instant now) {
    condition = UnitCondition.NEEDS_REPAIR;
    updatedAt = now;
  }
}
