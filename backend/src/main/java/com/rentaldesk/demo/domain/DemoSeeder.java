package com.rentaldesk.demo.domain;

import com.rentaldesk.availability.domain.RentalPeriod;
import com.rentaldesk.availability.domain.ReservedPeriod;
import com.rentaldesk.booking.domain.BookingStatus;
import com.rentaldesk.booking.domain.PricedLine;
import com.rentaldesk.booking.domain.PricingCalculator;
import com.rentaldesk.booking.domain.Totals;
import com.rentaldesk.catalogue.domain.ItemKind;
import com.rentaldesk.common.domain.AuditAction;
import com.rentaldesk.common.domain.AuditService;
import com.rentaldesk.common.domain.Money;
import com.rentaldesk.common.domain.Texts;
import com.rentaldesk.demo.domain.DemoData.Pick;
import com.rentaldesk.demo.domain.DemoData.Rental;
import com.rentaldesk.demo.domain.DemoData.Stock;
import com.rentaldesk.demo.infra.DemoRepository;
import com.rentaldesk.demo.infra.DemoRepository.Json;
import com.rentaldesk.ledger.domain.LateFeeCalculator;
import com.rentaldesk.ledger.domain.PaymentMethod;
import com.rentaldesk.ledger.domain.PaymentType;
import com.rentaldesk.ledger.domain.Settlement;
import com.rentaldesk.ledger.domain.SettlementCalculator;
import com.rentaldesk.ledger.domain.SettlementInput;
import com.rentaldesk.tenant.domain.Actor;
import com.rentaldesk.tenant.domain.Role;
import com.rentaldesk.tenant.domain.ShopSettings;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Fills the empty demo shop. */
@Component
@RequiredArgsConstructor
class DemoSeeder {

  static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
  static final ShopSettings SETTINGS = ShopSettings.defaults("Demo Rentals");

  private static final Map<String, Stock> ITEMS =
      DemoData.ITEMS.stream().collect(Collectors.toMap(Stock::key, Function.identity()));
  private static final Duration BOOKED_AHEAD = Duration.ofDays(5);
  private static final Duration UNTIL_CONFIRMED = Duration.ofHours(3);
  private static final Duration UNTIL_CLOSED = Duration.ofHours(2);
  private static final Duration LATE_BY = Duration.ofHours(16);
  private static final Duration EARLY_BY = Duration.ofHours(1);
  private static final Duration ASSUMED_DELAY = Duration.ofHours(24);
  private static final int REFERENCE_BASE = 8;

  /** The steps that a booking has behind it, by its status. */
  private static final Map<BookingStatus, Set<BookingStatus>> REACHED =
      Map.of(
          BookingStatus.CONFIRMED, EnumSet.of(BookingStatus.CONFIRMED),
          BookingStatus.HANDED_OVER,
              EnumSet.range(BookingStatus.CONFIRMED, BookingStatus.HANDED_OVER),
          BookingStatus.RETURNED, EnumSet.range(BookingStatus.CONFIRMED, BookingStatus.RETURNED),
          BookingStatus.CLOSED, EnumSet.range(BookingStatus.CONFIRMED, BookingStatus.CLOSED));

  private final DemoRepository rows;
  private final PasswordEncoder passwords;

  /** The moments of a booking. A moment that was not reached is null. */
  private record Times(
      RentalPeriod period,
      Instant created,
      Instant confirmed,
      Instant handedOver,
      Instant returned,
      Instant closed) {}

  void users(Instant now) {
    user(DemoShop.OWNER_ID, "Demo Owner", DemoShop.OWNER_EMAIL, Role.OWNER, now);
    user(DemoShop.STAFF_ID, "Demo Staff", DemoShop.STAFF_EMAIL, Role.STAFF, now);
  }

  private void user(UUID id, String name, String email, Role role, Instant now) {
    Map<String, Object> row = row(id, now);
    row.put("name", name);
    row.put("email", email);
    row.put("password_hash", passwords.encode(DemoShop.PASSWORD));
    row.put("role", role);
    row.put("active", true);
    rows.upsert("app_user", row);
  }

  void content(Instant now) {
    DemoData.ITEMS.forEach(item -> item(item, now));
    for (int i = 0; i < DemoData.CUSTOMERS.size(); i++) {
      customer(i, now);
    }
    LocalDate today = now.atZone(ZONE).toLocalDate();
    List<Rental> rentals = DemoData.rentals();
    for (Rental rental : rentals) {
      new BookingWriter(rental, times(rental, today, now), rentals, today, now).write();
    }
  }

  private void item(Stock stock, Instant now) {
    Map<String, Object> row = row(DemoShop.id("item:" + stock.key()), now);
    row.put("name", stock.name());
    row.put("kind", stock.isUnique() ? ItemKind.UNIQUE : ItemKind.BULK);
    row.put("daily_rate", stock.rate());
    row.put("deposit", stock.deposit());
    row.put("buffer_hours", stock.bufferHours());
    row.put("total_quantity", stock.isUnique() ? null : stock.quantity());
    rows.insert("item", row);
    for (int number = 1; stock.isUnique() && number <= stock.quantity(); number++) {
      String tag = "%s-%02d".formatted(stock.tagPrefix(), number);
      Map<String, Object> unit = row(unitId(tag), now);
      unit.put("item_id", DemoShop.id("item:" + stock.key()));
      unit.put("tag", tag);
      rows.insert("item_unit", unit);
    }
  }

  private void customer(int index, Instant now) {
    String phone = "980000000" + (index + 1);
    Map<String, Object> row = row(customerId(index), now);
    row.put("name", DemoData.CUSTOMERS.get(index).name());
    row.put("phone", phone);
    row.put("phone_key", Texts.phoneKey(phone));
    row.put("email", DemoData.CUSTOMERS.get(index).email());
    rows.insert("customer", row);
  }

  private static Times times(Rental rental, LocalDate today, Instant now) {
    RentalPeriod period =
        new RentalPeriod(
            pickup(today, rental.firstDay()),
            today
                .plusDays(rental.lastDay())
                .atTime(SETTINGS.returnTime())
                .atZone(ZONE)
                .toInstant());
    Instant created =
        switch (rental.status()) {
          case QUOTE, HOLD -> now.minus(UNTIL_CONFIRMED);
          case CANCELLED, EXPIRED -> now.minus(Duration.ofDays(3));
          default -> period.startAt().minus(BOOKED_AHEAD);
        };
    Set<BookingStatus> reached = REACHED.getOrDefault(rental.status(), Set.of());
    Instant returned =
        rental.late() ? period.endAt().plus(LATE_BY) : period.endAt().minus(EARLY_BY);
    return new Times(
        period,
        created,
        reached.contains(BookingStatus.CONFIRMED) ? created.plus(UNTIL_CONFIRMED) : null,
        reached.contains(BookingStatus.HANDED_OVER) ? period.startAt() : null,
        reached.contains(BookingStatus.RETURNED) ? returned : null,
        reached.contains(BookingStatus.CLOSED) ? returned.plus(UNTIL_CLOSED) : null);
  }

  private static Instant pickup(LocalDate today, int day) {
    return today.plusDays(day).atTime(SETTINGS.pickupTime()).atZone(ZONE).toInstant();
  }

  private static UUID unitId(String tag) {
    return DemoShop.id("unit:" + tag);
  }

  private static UUID customerId(int index) {
    return DemoShop.id("customer:" + (index + 1));
  }

  private static Map<String, Object> row(UUID id, Instant created) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("id", id);
    row.put("tenant_id", DemoShop.TENANT_ID);
    row.put("created_at", created);
    return row;
  }

  /** Writes one booking with everything that belongs to it. */
  @RequiredArgsConstructor
  private final class BookingWriter {

    private final Rental rental;
    private final Times times;
    private final List<Rental> all;
    private final LocalDate today;
    private final Instant now;

    void write() {
      UUID id = DemoShop.id("booking:" + rental.key());
      Totals totals =
          PricingCalculator.price(
              rental.picks().stream()
                  .map(pick -> {
                    Stock stock = ITEMS.get(pick.item());
                    return new PricedLine(stock.rate(), stock.deposit(), pick.quantity());
                  })
                  .toList(),
              days(),
              SETTINGS.advancePercent());
      BigDecimal lateFee = lateFee(totals);
      BigDecimal damage = rental.damage() == null ? Money.ZERO : rental.damage().charge();
      Settlement settlement = settle(totals, lateFee, damage);
      booking(id, totals, lateFee, damage, settlement);
      if (rental.status() == BookingStatus.QUOTE) {
        quote(id, totals);
      }
      for (Pick pick : rental.picks()) {
        line(id, pick);
      }
      money(id, totals, lateFee, settlement);
      history(id, totals);
    }

    private int days() {
      return PricingCalculator.rentalDays(times.period(), ZONE);
    }

    private BigDecimal lateFee(Totals totals) {
      if (times.returned() == null) {
        return Money.ZERO;
      }
      int lateDays =
          LateFeeCalculator.lateDays(
              times.period().endAt(), times.returned(), SETTINGS.lateFee().graceMinutes());
      return LateFeeCalculator.fee(SETTINGS.lateFee(), totals.dailyTotal(), lateDays);
    }

    /** What closing the booking does with the deposit; rental and deposit are paid in full. */
    private Settlement settle(Totals totals, BigDecimal lateFee, BigDecimal damage) {
      return SettlementCalculator.settle(
          new SettlementInput(
              SettlementInput.Phase.SETTLING,
              totals.rentalTotal(),
              Map.of(
                  PaymentType.BALANCE,
                  totals.rentalTotal(),
                  PaymentType.DEPOSIT_IN,
                  totals.depositTotal(),
                  PaymentType.LATE_FEE,
                  lateFee,
                  PaymentType.DAMAGE_DEDUCTION,
                  damage),
              Money.ZERO,
              Money.ZERO));
    }

    private void booking(
        UUID id, Totals totals, BigDecimal lateFee, BigDecimal damage, Settlement settlement) {
      Map<String, Object> row = row(id, times.created());
      int number = Integer.parseInt(rental.key().substring(1));
      row.put(
          "reference", "RD-SEED" + (2 + number / REFERENCE_BASE) + (2 + number % REFERENCE_BASE));
      row.put("customer_id", customerId(rental.customer()));
      row.put("status", rental.status());
      row.put("source", rental.source());
      row.put("start_at", times.period().startAt());
      row.put("end_at", times.period().endAt());
      row.put("rental_days", days());
      row.put("daily_total", totals.dailyTotal());
      row.put("rental_total", totals.rentalTotal());
      row.put("deposit_total", totals.depositTotal());
      row.put("advance_due", totals.advanceDue());
      row.put("late_fee_type", SETTINGS.lateFee().type());
      row.put("late_fee_value", SETTINGS.lateFee().value());
      row.put("late_grace_minutes", SETTINGS.lateFee().graceMinutes());
      row.put("late_fee_total", lateFee);
      row.put("damage_total", damage);
      row.put("confirmed_at", times.confirmed());
      row.put("handed_over_at", times.handedOver());
      row.put("returned_at", times.returned());
      row.put("closed_at", times.closed());
      row.put("created_by", createdBy());
      if (times.closed() != null) {
        row.put("deposit_applied", settlement.depositToApply());
      }
      if (rental.status() != BookingStatus.QUOTE) {
        row.put("hold_expires_at", holdDeadline());
      }
      if (rental.status() == BookingStatus.CANCELLED) {
        row.put("cancelled_at", ended());
        row.put("cancel_reason", "The shoot was moved to another month");
      }
      if (rental.status() == BookingStatus.EXPIRED) {
        row.put("expired_at", ended());
      }
      rows.insert("booking", row);
    }

    private Instant holdDeadline() {
      return times.created().plus(Duration.ofHours(SETTINGS.holdHours()));
    }

    /** A cancelled booking ended before its deadline and an expired one at the deadline. */
    private Instant ended() {
      return rental.status() == BookingStatus.EXPIRED
          ? holdDeadline()
          : holdDeadline().minus(UNTIL_CONFIRMED);
    }

    private UUID createdBy() {
      return switch (rental.source()) {
        case PUBLIC -> null;
        case ENQUIRY, STAFF -> DemoShop.STAFF_ID;
      };
    }

    private void quote(UUID id, Totals totals) {
      Instant normal = times.created().plus(Duration.ofDays(SETTINGS.quoteValidDays()));
      Instant start = times.period().startAt();
      Map<String, Object> row = row(id, times.created());
      row.put(
          "source_text",
          createdBy() == null
              ? "Please deliver to the garden entrance if possible."
              : "Hi, need 2 speakers and a mixer for a sangeet, three days. Aarav");
      row.put("total", totals.rentalTotal());
      row.put("valid_until", normal.isBefore(start) ? normal : start);
      row.put("created_by", createdBy());
      rows.insert("quote", row);
    }

    private void line(UUID bookingId, Pick pick) {
      Stock stock = ITEMS.get(pick.item());
      UUID lineId = lineId(pick);
      Map<String, Object> line = row(lineId, times.created());
      line.remove("created_at");
      line.put("booking_id", bookingId);
      line.put("item_id", DemoShop.id("item:" + pick.item()));
      line.put("quantity", pick.quantity());
      line.put("rate", stock.rate());
      line.put("deposit", stock.deposit());
      line.put("buffer_hours", stock.bufferHours());
      rows.insert("booking_line", line);
      if (rental.status() == BookingStatus.QUOTE) {
        return;
      }
      if (!stock.isUnique()) {
        Map<String, Object> row = reservation(bookingId, lineId, pick.item(), null, stock);
        row.put("item_id", DemoShop.id("item:" + pick.item()));
        row.put("quantity", pick.quantity());
        rows.insert("bulk_reservation", row);
      }
      for (String tag : pick.tags()) {
        Map<String, Object> row = reservation(bookingId, lineId, tag, tag, stock);
        row.put("unit_id", unitId(tag));
        rows.insert("unit_reservation", row);
      }
    }

    private Map<String, Object> reservation(
        UUID bookingId, UUID lineId, String name, String tag, Stock stock) {
      Map<String, Object> row =
          row(DemoShop.id("reservation:" + rental.key() + ":" + name), times.created());
      row.put("booking_id", bookingId);
      row.put("booking_line_id", lineId);
      row.put(
          "active",
          rental.status() != BookingStatus.CANCELLED && rental.status() != BookingStatus.EXPIRED);
      row.put("period", reservedPeriod(tag, stock));
      return row;
    }

    /** An overdue item counts as out for one more day, but not into the next reservation. */
    private ReservedPeriod reservedPeriod(String tag, Stock stock) {
      Instant end = times.returned() == null ? times.period().endAt() : times.returned();
      if (rental.status() == BookingStatus.HANDED_OVER && end.isBefore(now)) {
        end = now.plus(ASSUMED_DELAY);
      }
      end = end.plus(Duration.ofHours(stock.bufferHours()));
      Instant next = tag == null ? null : nextStart(tag);
      return new ReservedPeriod(
          times.period().startAt(), next != null && next.isBefore(end) ? next : end);
    }

    private Instant nextStart(String tag) {
      return all.stream()
          .filter(other -> other.status() == BookingStatus.CONFIRMED)
          .filter(other -> other.firstDay() > rental.firstDay())
          .filter(other -> other.picks().stream().anyMatch(pick -> pick.tags().contains(tag)))
          .map(other -> pickup(today, other.firstDay()))
          .findFirst()
          .orElse(null);
    }

    private void money(UUID id, Totals totals, BigDecimal lateFee, Settlement settlement) {
      if (times.confirmed() == null) {
        return;
      }
      payment(id, PaymentType.ADVANCE, totals.advanceDue(), times.confirmed());
      if (rental.depositPaid()) {
        payment(id, PaymentType.DEPOSIT_IN, totals.depositTotal(), times.confirmed());
      }
      if (times.handedOver() != null) {
        payment(
            id,
            PaymentType.BALANCE,
            totals.rentalTotal().subtract(totals.advanceDue()),
            times.handedOver());
      }
      if (times.returned() != null) {
        payment(id, PaymentType.LATE_FEE, lateFee, times.returned());
        if (rental.damage() != null) {
          damage(id);
        }
      }
      if (times.closed() != null) {
        payment(id, PaymentType.DEPOSIT_REFUND, settlement.depositToRefund(), times.closed());
      }
    }

    private void damage(UUID bookingId) {
      Pick pick = rental.picks().getFirst();
      Map<String, Object> report = row(DemoShop.id("damage:" + rental.key()), times.returned());
      report.put("booking_id", bookingId);
      report.put("booking_line_id", lineId(pick));
      report.put("unit_id", unitId(pick.tags().getFirst()));
      report.put("note", rental.damage().note());
      report.put("charge", rental.damage().charge());
      report.put("recorded_by", DemoShop.STAFF_ID);
      rows.insert("damage_report", report);
      payment(bookingId, PaymentType.DAMAGE_DEDUCTION, rental.damage().charge(), times.returned());
    }

    private void payment(UUID bookingId, PaymentType type, BigDecimal amount, Instant at) {
      if (!Money.isPositive(amount)) {
        return;
      }
      boolean charge = type == PaymentType.LATE_FEE || type == PaymentType.DAMAGE_DEDUCTION;
      Map<String, Object> row = row(DemoShop.id("payment:" + rental.key() + ":" + type), at);
      row.put("booking_id", bookingId);
      row.put("type", type);
      row.put("amount", amount);
      row.put("method", charge ? null : PaymentMethod.UPI);
      row.put("recorded_by", DemoShop.STAFF_ID);
      if (type == PaymentType.DAMAGE_DEDUCTION) {
        row.put("damage_report_id", DemoShop.id("damage:" + rental.key()));
      }
      rows.insert("payment", row);
    }

    private void history(UUID id, Totals totals) {
      boolean quoted = rental.status() == BookingStatus.QUOTE;
      audit(
          id,
          quoted ? AuditAction.BOOKING_QUOTED : AuditAction.BOOKING_HELD,
          createdBy() == null ? Actor.Type.PUBLIC : Actor.Type.USER,
          "{\"rentalTotal\": \"" + totals.rentalTotal() + "\"}",
          times.created());
      audit(id, AuditAction.BOOKING_CONFIRMED, Actor.Type.USER, "{}", times.confirmed());
      audit(id, AuditAction.BOOKING_HANDED_OVER, Actor.Type.USER, "{}", times.handedOver());
      audit(id, AuditAction.BOOKING_RETURNED, Actor.Type.USER, "{}", times.returned());
      audit(id, AuditAction.BOOKING_CLOSED, Actor.Type.USER, "{}", times.closed());
      if (rental.status() == BookingStatus.CANCELLED) {
        audit(id, AuditAction.BOOKING_CANCELLED, Actor.Type.USER, "{}", ended());
      }
      if (rental.status() == BookingStatus.EXPIRED) {
        audit(id, AuditAction.BOOKING_EXPIRED, Actor.Type.SYSTEM, "{}", ended());
      }
    }

    private void audit(UUID id, AuditAction action, Actor.Type actor, String detail, Instant at) {
      if (at == null) {
        return;
      }
      Map<String, Object> row = row(id, at);
      row.remove("id");
      row.put("actor_type", actor);
      row.put("actor_user_id", actor == Actor.Type.USER ? DemoShop.STAFF_ID : null);
      row.put("action", action);
      row.put("entity_type", AuditService.BOOKING);
      row.put("entity_id", id);
      row.put("detail", new Json(detail));
      rows.insert("audit_log", row);
    }

    private UUID lineId(Pick pick) {
      return DemoShop.id("line:" + rental.key() + ":" + pick.item());
    }
  }
}
