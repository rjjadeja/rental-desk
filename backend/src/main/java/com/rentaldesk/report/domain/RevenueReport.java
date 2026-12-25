package com.rentaldesk.report.domain;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.rentaldesk.tenant.domain.Currency;
import java.util.List;

/** Revenue by month in the shop timezone. */
public record RevenueReport(
    Currency currency, String timezone, List<Month> months, RevenueFigures totals) {

  /** The figures of one month, written as yyyy-MM. */
  public record Month(String month, @JsonUnwrapped RevenueFigures figures) {}
}
