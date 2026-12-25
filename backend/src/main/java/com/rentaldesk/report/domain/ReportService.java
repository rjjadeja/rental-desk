package com.rentaldesk.report.domain;

import com.rentaldesk.availability.domain.AvailabilityService;
import com.rentaldesk.availability.domain.PeriodRules;
import com.rentaldesk.booking.domain.BookingSummary;
import com.rentaldesk.booking.infra.BookingQueries;
import com.rentaldesk.common.domain.PageQuery;
import com.rentaldesk.common.domain.PageResponse;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.ledger.domain.LateFeeCalculator;
import com.rentaldesk.report.domain.RevenueReport.Month;
import com.rentaldesk.report.domain.UpcomingEntry.Type;
import com.rentaldesk.report.infra.ReportQueries;
import com.rentaldesk.report.infra.ReportQueries.Usage;
import com.rentaldesk.tenant.domain.ShopService;
import com.rentaldesk.tenant.domain.Tenant;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReportService {

  private static final Duration AFFECTED_WINDOW = Duration.ofHours(48);
  private static final int MAX_AFFECTED = 10;
  private static final int DEFAULT_MONTHS = 6;
  private static final int MAX_MONTHS = 24;
  private static final int DEFAULT_DAYS = 30;
  private static final int MAX_DAYS = 366;
  private static final int MIN_YEAR = 2000;
  private static final int MAX_YEAR = 2200;
  private static final double SECONDS_PER_HOUR = 3600;
  private static final double FULL = 100;

  private final BookingQueries bookings;
  private final ReportQueries reports;
  private final AvailabilityService availability;
  private final ShopService shops;
  private final TimeSource time;

  /** Handovers and returns of the next days, first due first. The type is null for both. */
  public PageResponse<UpcomingEntry> upcoming(int days, Type type, PageQuery page) {
    Instant now = time.now();
    Instant until = now.plus(Duration.ofDays(days));
    List<BookingSummary> handovers = type == Type.RETURN ? List.of() : bookings.dueHandovers(until);
    List<BookingSummary> returns =
        type == Type.HANDOVER ? List.of() : bookings.dueReturns(now, until);
    List<UpcomingEntry> entries =
        Stream.concat(
                handovers.stream()
                    .map(booking ->
                        new UpcomingEntry(
                            Type.HANDOVER,
                            booking.startAt(),
                            booking.startAt().isBefore(now),
                            booking)),
                returns.stream()
                    .map(
                        booking -> new UpcomingEntry(Type.RETURN, booking.endAt(), false, booking)))
            .sorted(
                Comparator.comparing(UpcomingEntry::dueAt)
                    .thenComparing(entry -> entry.booking().reference()))
            .toList();
    return slice(entries, page);
  }

  public PageResponse<OverdueEntry> overdue(PageQuery page) {
    Instant now = time.now();
    List<OverdueEntry> entries =
        bookings.overdue(now, page).stream().map(late -> overdueEntry(late, now)).toList();
    return PageResponse.of(entries, page, bookings.countOverdue(now));
  }

  private OverdueEntry overdueEntry(BookingQueries.Overdue late, Instant now) {
    int lateDays =
        LateFeeCalculator.lateDays(late.booking().endAt(), now, late.lateFeeRule().graceMinutes());
    return new OverdueEntry(
        late.booking(),
        lateDays,
        LateFeeCalculator.fee(late.lateFeeRule(), late.dailyTotal(), lateDays),
        availability.affectedBy(late.booking().id(), now, now.plus(AFFECTED_WINDOW)).stream()
            .limit(MAX_AFFECTED)
            .toList());
  }

  /** Revenue by month. Null parameters give the last six months. */
  public RevenueReport revenue(YearMonth from, YearMonth to) {
    Tenant shop = shops.current();
    ZoneId zone = shop.zone();
    YearMonth last = to == null ? YearMonth.from(shop.localDate(time.now())) : to;
    YearMonth first = from == null ? last.minusMonths(DEFAULT_MONTHS - 1L) : from;
    long count = ChronoUnit.MONTHS.between(first, last) + 1;
    if (count < 1 || count > MAX_MONTHS) {
      throw PeriodRules.invalid("The report covers 1 to 24 months.");
    }
    if (first.getYear() < MIN_YEAR || last.getYear() > MAX_YEAR) {
      throw PeriodRules.invalid("The report covers the years 2000 to 2200.");
    }
    List<Instant> bounds =
        LongStream.rangeClosed(0, count)
            .mapToObj(first::plusMonths)
            .map(month -> month.atDay(1).atStartOfDay(zone).toInstant())
            .toList();
    Map<Integer, RevenueFigures> figures = reports.revenue(bounds);
    List<Month> months = new ArrayList<>();
    RevenueFigures totals = RevenueFigures.ZERO;
    for (int i = 0; i < count; i++) {
      RevenueFigures month = figures.getOrDefault(i, RevenueFigures.ZERO);
      months.add(new Month(first.plusMonths(i).toString(), month));
      totals = totals.plus(month);
    }
    return new RevenueReport(shop.getCurrency(), shop.getTimezone(), months, totals);
  }

  /** Utilisation of active items, highest first. Null parameters give the last 30 days. */
  public PageResponse<UtilisationEntry> utilisation(LocalDate from, LocalDate to, PageQuery page) {
    Tenant shop = shops.current();
    LocalDate last = to == null ? shop.localDate(time.now()) : to;
    LocalDate first = from == null ? last.minusDays(DEFAULT_DAYS - 1L) : from;
    long days = ChronoUnit.DAYS.between(first, last) + 1;
    if (days < 1 || days > MAX_DAYS) {
      throw PeriodRules.invalid("The report covers 1 to 366 days.");
    }
    Instant start = first.atStartOfDay(shop.zone()).toInstant();
    Instant end = last.plusDays(1).atStartOfDay(shop.zone()).toInstant();
    double hours = Duration.between(start, end).toSeconds() / SECONDS_PER_HOUR;
    List<UtilisationEntry> entries =
        reports.usage(start, end).stream()
            .map(usage -> utilisationEntry(usage, hours))
            .sorted(
                Comparator.comparingDouble(UtilisationEntry::utilisationPercent)
                    .reversed()
                    .thenComparing(UtilisationEntry::itemName))
            .toList();
    return slice(entries, page);
  }

  private static UtilisationEntry utilisationEntry(Usage usage, double hours) {
    double booked = usage.bookedSeconds() / SECONDS_PER_HOUR;
    double capacity = usage.stock() * hours;
    double percent = capacity == 0 ? 0 : Math.min(FULL, booked * FULL / capacity);
    return new UtilisationEntry(
        usage.itemId(),
        usage.name(),
        usage.kind(),
        usage.stock(),
        oneDecimal(booked),
        oneDecimal(capacity),
        oneDecimal(percent),
        usage.bookings());
  }

  private static double oneDecimal(double value) {
    return Math.round(value * 10) / 10.0;
  }

  private static <T> PageResponse<T> slice(List<T> entries, PageQuery page) {
    List<T> items = entries.stream().skip(page.offset()).limit(page.size()).toList();
    return PageResponse.of(items, page, entries.size());
  }
}
