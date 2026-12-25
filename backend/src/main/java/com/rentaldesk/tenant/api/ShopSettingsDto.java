package com.rentaldesk.tenant.api;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.rentaldesk.common.domain.Texts;
import com.rentaldesk.tenant.domain.ShopSettings;
import com.rentaldesk.tenant.domain.Tenant;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalTime;

@Schema(name = "ShopSettings")
public record ShopSettingsDto(
    @NotNull @Size(min = 2, max = 120) String name,
    @Size(max = 500) String description,
    @Pattern(regexp = Texts.PHONE) String contactPhone,
    @Pattern(regexp = Texts.EMAIL) @Size(max = 254) String contactEmail,
    @NotNull @Pattern(regexp = TIME) String pickupTime,
    @NotNull @Pattern(regexp = TIME) String returnTime,
    @NotNull @Min(1) @Max(168) Integer holdHours,
    @NotNull @Min(1) @Max(60) Integer quoteValidDays,
    @NotNull
        @DecimalMin("0")
        @DecimalMax("100")
        @Digits(integer = 3, fraction = 2)
        @Schema(type = "number")
        @JsonFormat(shape = JsonFormat.Shape.NUMBER)
        BigDecimal advancePercent,
    @NotNull @Valid LateFeeRuleDto lateFee) {

  private static final String TIME = "^([01]\\d|2[0-3]):[0-5]\\d$";

  public ShopSettingsDto {
    name = Texts.strip(name);
    description = Texts.optional(description);
    contactPhone = Texts.optional(contactPhone);
    contactEmail = Texts.email(contactEmail);
  }

  static ShopSettingsDto of(Tenant shop) {
    return new ShopSettingsDto(
        shop.getName(),
        shop.getDescription(),
        shop.getContactPhone(),
        shop.getContactEmail(),
        shop.getPickupTime().toString(),
        shop.getReturnTime().toString(),
        shop.getHoldHours(),
        shop.getQuoteValidDays(),
        shop.getAdvancePercent(),
        LateFeeRuleDto.of(shop.lateFeeRule()));
  }

  ShopSettings toSettings() {
    return new ShopSettings(
        name,
        description,
        contactPhone,
        contactEmail,
        LocalTime.parse(pickupTime),
        LocalTime.parse(returnTime),
        holdHours,
        quoteValidDays,
        advancePercent,
        lateFee.toRule());
  }
}
