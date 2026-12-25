package com.rentaldesk.tenant.domain;

import com.rentaldesk.common.domain.AssignedIdEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** A shop with its settings. */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Tenant extends AssignedIdEntity {

  @Id private UUID id;
  private String name;
  private String slug;
  private String timezone;

  @Enumerated(EnumType.STRING)
  private Currency currency;

  private String description;
  private String contactPhone;
  private String contactEmail;
  private LocalTime pickupTime;
  private LocalTime returnTime;
  private int holdHours;
  private int quoteValidDays;
  private BigDecimal advancePercent;

  @Enumerated(EnumType.STRING)
  private LateFeeType lateFeeType;

  private BigDecimal lateFeeValue;
  private int lateGraceMinutes;
  private boolean isDemo;
  private Instant createdAt;
  private Instant updatedAt;

  public static Tenant create(
      UUID id, String name, String slug, ZoneId zone, Currency currency, Instant now) {
    Tenant tenant = new Tenant();
    tenant.id = id;
    tenant.slug = slug;
    tenant.timezone = zone.getId();
    tenant.currency = currency;
    tenant.createdAt = now;
    tenant.apply(ShopSettings.defaults(name), now);
    return tenant;
  }

  public void apply(ShopSettings settings, Instant now) {
    name = settings.name();
    description = settings.description();
    contactPhone = settings.contactPhone();
    contactEmail = settings.contactEmail();
    pickupTime = settings.pickupTime();
    returnTime = settings.returnTime();
    holdHours = settings.holdHours();
    quoteValidDays = settings.quoteValidDays();
    advancePercent = settings.advancePercent();
    lateFeeType = settings.lateFee().type();
    lateFeeValue = settings.lateFee().value();
    lateGraceMinutes = settings.lateFee().graceMinutes();
    updatedAt = now;
  }

  public ZoneId zone() {
    return ZoneId.of(timezone);
  }

  public LateFeeRule lateFeeRule() {
    return new LateFeeRule(lateFeeType, lateFeeValue, lateGraceMinutes);
  }

  /** The moment at which a rental that starts on this day begins. */
  public Instant pickupOn(LocalDate day) {
    return day.atTime(pickupTime).atZone(zone()).toInstant();
  }

  /** The moment at which a rental that ends on this day is due back. */
  public Instant returnOn(LocalDate day) {
    return day.atTime(returnTime).atZone(zone()).toInstant();
  }

  public LocalDate localDate(Instant instant) {
    return instant.atZone(zone()).toLocalDate();
  }
}
