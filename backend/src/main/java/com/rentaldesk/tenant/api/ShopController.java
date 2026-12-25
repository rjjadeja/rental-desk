package com.rentaldesk.tenant.api;

import com.rentaldesk.common.api.OwnerOnly;
import com.rentaldesk.tenant.domain.ShopService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/shop")
@RequiredArgsConstructor
@Tag(name = "Shop")
class ShopController {

  private final ShopService shops;

  @GetMapping
  @Operation(operationId = "getShop", summary = "Shop settings")
  ShopResponse get() {
    return ShopResponse.of(shops.current());
  }

  @OwnerOnly
  @PutMapping
  @Operation(operationId = "updateShop", summary = "Replace the shop settings")
  ShopResponse update(@Valid @RequestBody ShopSettingsDto settings) {
    return ShopResponse.of(shops.update(settings.toSettings()));
  }
}
