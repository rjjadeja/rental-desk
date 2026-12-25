package com.rentaldesk.report.api;

import com.rentaldesk.common.api.OwnerOnly;
import com.rentaldesk.common.domain.PageQuery;
import com.rentaldesk.common.domain.PageResponse;
import com.rentaldesk.report.domain.OverdueEntry;
import com.rentaldesk.report.domain.ReportService;
import com.rentaldesk.report.domain.RevenueReport;
import com.rentaldesk.report.domain.UpcomingEntry;
import com.rentaldesk.report.domain.UtilisationEntry;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.time.LocalDate;
import java.time.YearMonth;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reports")
@RequiredArgsConstructor
@Tag(name = "Reports")
class ReportController {

  private static final String MONTH = "^\\d{4}-(0[1-9]|1[0-2])$";

  private final ReportService reports;

  @GetMapping("/upcoming")
  @Operation(operationId = "getUpcoming", summary = "Handovers and returns due soon")
  PageResponse<UpcomingEntry> upcoming(
      @Valid @ParameterObject PageQuery page,
      @RequestParam(defaultValue = "7") @Min(1) @Max(30) int days,
      @RequestParam(required = false) UpcomingEntry.Type type) {
    return reports.upcoming(days, type, page);
  }

  @GetMapping("/overdue")
  @Operation(operationId = "getOverdue", summary = "Overdue returns")
  PageResponse<OverdueEntry> overdue(@Valid @ParameterObject PageQuery page) {
    return reports.overdue(page);
  }

  @OwnerOnly
  @GetMapping("/revenue")
  @Operation(operationId = "getRevenue", summary = "Revenue by month")
  RevenueReport revenue(
      @RequestParam(required = false) @Pattern(regexp = MONTH) String from,
      @RequestParam(required = false) @Pattern(regexp = MONTH) String to) {
    return reports.revenue(month(from), month(to));
  }

  @OwnerOnly
  @GetMapping("/utilisation")
  @Operation(operationId = "getUtilisation", summary = "Utilisation by item")
  PageResponse<UtilisationEntry> utilisation(
      @Valid @ParameterObject PageQuery page,
      @RequestParam(required = false) LocalDate from,
      @RequestParam(required = false) LocalDate to) {
    return reports.utilisation(from, to, page);
  }

  private static YearMonth month(String text) {
    return text == null ? null : YearMonth.parse(text);
  }
}
