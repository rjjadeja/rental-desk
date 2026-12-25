package com.rentaldesk.common.domain;

import java.util.List;
import java.util.function.Function;
import org.springframework.data.domain.Page;

public record PageResponse<T>(List<T> items, int page, int size, long totalItems, int totalPages) {

  public static <T> PageResponse<T> of(List<T> items, PageQuery query, long totalItems) {
    int pages = (int) ((totalItems + query.size() - 1) / query.size());
    return new PageResponse<>(items, query.page(), query.size(), totalItems, pages);
  }

  public static <E, T> PageResponse<T> of(Page<E> page, PageQuery query, Function<E, T> mapper) {
    return of(page.getContent().stream().map(mapper).toList(), query, page.getTotalElements());
  }
}
