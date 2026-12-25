package com.rentaldesk.catalogue.api;

import com.rentaldesk.catalogue.domain.CatalogueService;
import com.rentaldesk.catalogue.domain.Item;
import com.rentaldesk.catalogue.domain.ItemKind;
import com.rentaldesk.catalogue.domain.StockedItem;
import com.rentaldesk.common.api.OwnerOnly;
import com.rentaldesk.common.domain.Money;
import com.rentaldesk.common.domain.MoneyFormat;
import com.rentaldesk.common.domain.PageQuery;
import com.rentaldesk.common.domain.PageResponse;
import com.rentaldesk.common.domain.Texts;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/items")
@RequiredArgsConstructor
@Tag(name = "Catalogue")
class ItemController {

  private static final String MAX_AMOUNT = "1000000.00";

  private final CatalogueService catalogue;

  @Schema(name = "Item")
  record ItemResponse(
      UUID id,
      String name,
      String description,
      ItemKind kind,
      BigDecimal dailyRate,
      BigDecimal deposit,
      int bufferHours,
      int totalQuantity,
      boolean active,
      int version,
      Instant createdAt,
      Instant updatedAt) {

    static ItemResponse of(StockedItem stocked) {
      Item item = stocked.item();
      return new ItemResponse(
          item.getId(),
          item.getName(),
          item.getDescription(),
          item.getKind(),
          item.getDailyRate(),
          item.getDeposit(),
          item.getBufferHours(),
          stocked.stock(),
          item.isActive(),
          item.getVersion(),
          item.getCreatedAt(),
          item.getUpdatedAt());
    }
  }

  record ItemCreate(
      @NotNull @Size(min = 1, max = 120) String name,
      @Size(max = 1000) String description,
      @NotNull ItemKind kind,
      @NotNull @MoneyFormat(max = MAX_AMOUNT) String dailyRate,
      @NotNull @MoneyFormat(max = MAX_AMOUNT) String deposit,
      @NotNull @Min(0) @Max(720) Integer bufferHours,
      @Min(0) @Max(100000) Integer totalQuantity) {

    ItemCreate {
      name = Texts.strip(name);
      description = Texts.optional(description);
    }

    Item.Values values() {
      return new Item.Values(
          name,
          description,
          Money.parse(dailyRate),
          Money.parse(deposit),
          bufferHours,
          totalQuantity);
    }
  }

  record ItemUpdate(
      @NotNull @Size(min = 1, max = 120) String name,
      @Size(max = 1000) String description,
      @NotNull @MoneyFormat(max = MAX_AMOUNT) String dailyRate,
      @NotNull @MoneyFormat(max = MAX_AMOUNT) String deposit,
      @NotNull @Min(0) @Max(720) Integer bufferHours,
      @Min(0) @Max(100000) Integer totalQuantity,
      @NotNull Boolean active,
      @NotNull @Min(0) Integer version) {

    ItemUpdate {
      name = Texts.strip(name);
      description = Texts.optional(description);
    }

    Item.Values values() {
      return new Item.Values(
          name,
          description,
          Money.parse(dailyRate),
          Money.parse(deposit),
          bufferHours,
          totalQuantity);
    }
  }

  @GetMapping
  @Operation(operationId = "listItems", summary = "List items")
  PageResponse<ItemResponse> list(
      @Valid @ParameterObject PageQuery page,
      @RequestParam(required = false) @Size(max = 120) String q,
      @RequestParam(required = false) ItemKind kind,
      @RequestParam(defaultValue = "true") boolean active,
      @RequestParam(defaultValue = "name,asc") @Pattern(regexp = "(name|dailyRate),(asc|desc)")
          String sort) {
    String[] order = sort.split(",");
    Sort sorting = Sort.by(Sort.Direction.fromString(order[1]), order[0]).and(Sort.by("id"));
    return catalogue.list(
        new CatalogueService.ItemFilter(q, kind, active, sorting), page, ItemResponse::of);
  }

  @OwnerOnly
  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(operationId = "createItem", summary = "Add an item")
  ItemResponse create(@Valid @RequestBody ItemCreate request) {
    return ItemResponse.of(catalogue.create(request.kind(), request.values()));
  }

  @GetMapping("/{itemId}")
  @Operation(operationId = "getItem", summary = "Read an item")
  ItemResponse get(@PathVariable UUID itemId) {
    return ItemResponse.of(catalogue.get(itemId));
  }

  @OwnerOnly
  @PutMapping("/{itemId}")
  @Operation(operationId = "updateItem", summary = "Replace an item")
  ItemResponse update(@PathVariable UUID itemId, @Valid @RequestBody ItemUpdate request) {
    return ItemResponse.of(
        catalogue.update(itemId, request.version(), request.values(), request.active()));
  }

  @OwnerOnly
  @DeleteMapping("/{itemId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  @Operation(operationId = "deactivateItem", summary = "Deactivate an item")
  void deactivate(@PathVariable UUID itemId) {
    catalogue.deactivate(itemId);
  }
}
