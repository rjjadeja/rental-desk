package com.rentaldesk.tenant.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.rentaldesk.tenant.domain.Currency;
import com.rentaldesk.tenant.domain.Tenant;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

@Schema(name = "Shop")
public record ShopResponse(
    UUID id,
    String slug,
    String timezone,
    Currency currency,
    @JsonProperty("isDemo") boolean demo,
    ShopSettingsDto settings) {

  public static ShopResponse of(Tenant shop) {
    return new ShopResponse(
        shop.getId(),
        shop.getSlug(),
        shop.getTimezone(),
        shop.getCurrency(),
        shop.isDemo(),
        ShopSettingsDto.of(shop));
  }
}
