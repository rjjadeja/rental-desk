package com.rentaldesk.common.domain;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/** Page parameters. A size above the maximum is lowered, not refused. */
public record PageQuery(
    @Min(0) @Max(MAX_PAGE) @Schema(defaultValue = "0") Integer page,
    @Min(1) @Schema(defaultValue = "20") Integer size) {

  private static final int DEFAULT_SIZE = 20;
  private static final int MAX_SIZE = 100;
  private static final int MAX_PAGE = 10_000_000;

  public PageQuery {
    page = page == null ? 0 : page;
    size = size == null ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
  }

  public long offset() {
    return (long) page * size;
  }

  public PageRequest sortedBy(Sort sort) {
    return PageRequest.of(page, size, sort);
  }
}
