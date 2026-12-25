package com.rentaldesk.catalogue.api;

import com.rentaldesk.catalogue.domain.CatalogueService;
import com.rentaldesk.catalogue.domain.ItemUnit;
import com.rentaldesk.catalogue.domain.UnitCondition;
import com.rentaldesk.common.api.OwnerOnly;
import com.rentaldesk.common.domain.PageQuery;
import com.rentaldesk.common.domain.PageResponse;
import com.rentaldesk.common.domain.Texts;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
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
@RequestMapping("/api/v1/items/{itemId}/units")
@RequiredArgsConstructor
@Tag(name = "Catalogue")
class UnitController {

  private final CatalogueService catalogue;

  @Schema(name = "ItemUnit")
  record UnitResponse(
      UUID id, UUID itemId, String tag, UnitCondition condition, String notes, boolean active) {

    static UnitResponse of(ItemUnit unit) {
      return new UnitResponse(
          unit.getId(),
          unit.getItemId(),
          unit.getTag(),
          unit.getCondition(),
          unit.getNotes(),
          unit.isActive());
    }
  }

  record UnitCreate(
      @NotNull @Size(min = 1, max = 60) String tag,
      UnitCondition condition,
      @Size(max = 500) String notes) {

    UnitCreate {
      tag = Texts.strip(tag);
      condition = condition == null ? UnitCondition.GOOD : condition;
      notes = Texts.optional(notes);
    }
  }

  record UnitUpdate(
      @NotNull @Size(min = 1, max = 60) String tag,
      @NotNull UnitCondition condition,
      @Size(max = 500) String notes,
      @NotNull Boolean active) {

    UnitUpdate {
      tag = Texts.strip(tag);
      notes = Texts.optional(notes);
    }
  }

  @GetMapping
  @Operation(operationId = "listUnits", summary = "List the units of an item")
  PageResponse<UnitResponse> list(
      @PathVariable UUID itemId,
      @Valid @ParameterObject PageQuery page,
      @RequestParam(required = false) Boolean active) {
    return catalogue.listUnits(itemId, active, page, UnitResponse::of);
  }

  @OwnerOnly
  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(operationId = "createUnit", summary = "Add a unit")
  UnitResponse create(@PathVariable UUID itemId, @Valid @RequestBody UnitCreate request) {
    return UnitResponse.of(
        catalogue.createUnit(itemId, request.tag(), request.condition(), request.notes()));
  }

  @OwnerOnly
  @PutMapping("/{unitId}")
  @Operation(operationId = "updateUnit", summary = "Replace a unit")
  UnitResponse update(
      @PathVariable UUID itemId,
      @PathVariable UUID unitId,
      @Valid @RequestBody UnitUpdate request) {
    return UnitResponse.of(
        catalogue.updateUnit(
            itemId,
            unitId,
            new CatalogueService.UnitValues(
                request.tag(), request.condition(), request.notes(), request.active())));
  }

  @OwnerOnly
  @DeleteMapping("/{unitId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  @Operation(operationId = "deactivateUnit", summary = "Deactivate a unit")
  void deactivate(@PathVariable UUID itemId, @PathVariable UUID unitId) {
    catalogue.deactivateUnit(itemId, unitId);
  }
}
