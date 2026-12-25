package com.rentaldesk.catalogue.domain;

import com.rentaldesk.common.domain.AssignedIdEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.TenantId;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Item extends AssignedIdEntity {

  @Id private UUID id;
  @TenantId private UUID tenantId;
  private String name;
  private String description;

  @Enumerated(EnumType.STRING)
  private ItemKind kind;

  private BigDecimal dailyRate;
  private BigDecimal deposit;
  private int bufferHours;
  private Integer totalQuantity;
  private boolean active;
  @Version private int version;
  private Instant createdAt;
  private Instant updatedAt;

  /** The values an owner can edit. */
  public record Values(
      String name,
      String description,
      BigDecimal dailyRate,
      BigDecimal deposit,
      int bufferHours,
      Integer totalQuantity) {}

  static Item create(ItemKind kind, Values values, Instant now) {
    Item item = new Item();
    item.id = UUID.randomUUID();
    item.kind = kind;
    item.active = true;
    item.createdAt = now;
    item.apply(values, now);
    return item;
  }

  void apply(Values values, Instant now) {
    name = values.name();
    description = values.description();
    dailyRate = values.dailyRate();
    deposit = values.deposit();
    bufferHours = values.bufferHours();
    totalQuantity = values.totalQuantity();
    updatedAt = now;
  }

  void setActive(boolean active, Instant now) {
    this.active = active;
    this.updatedAt = now;
  }

  public boolean isUnique() {
    return kind == ItemKind.UNIQUE;
  }
}
