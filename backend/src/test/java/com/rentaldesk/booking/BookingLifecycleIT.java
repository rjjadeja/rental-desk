package com.rentaldesk.booking;

import static com.rentaldesk.support.TestShop.line;
import static org.assertj.core.api.Assertions.assertThat;

import com.rentaldesk.booking.domain.ReservationMaintenance;
import com.rentaldesk.support.Api.Response;
import com.rentaldesk.support.IntegrationTest;
import com.rentaldesk.support.TestShop;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The way of a booking from hold to settled deposit, with the amounts of the design. */
class BookingLifecycleIT extends IntegrationTest {

  private static final String NOT_ALLOWED = "ACTION_NOT_ALLOWED_IN_STATUS";

  @Autowired private ReservationMaintenance maintenance;

  private TestShop shop;
  private String speaker;
  private String mixer;

  @BeforeEach
  void stock() {
    shop = newShop();
    speaker = shop.unique("Powered Speaker 15 inch", 4, 2);
    mixer = shop.unique("Audio Mixer 10 Channel", 2, 2, "600.00", "2000.00");
  }

  @AfterEach
  void ledgerAndReservationsAgree() {
    assertNoOverlaps();
  }

  /** Rented 14 to 16 January, rent and deposit paid, returned 39.5 hours late. */
  private String lateReturn() {
    String id =
        shop.hold(jan(14, 10), jan(16, 18), line(speaker, 2), line(mixer, 1)).expect(201).id();
    shop.confirm(id);
    clock.set(jan(14, 10));
    shop.signIn();
    shop.pay(id, "BALANCE", "4950.00").expect(201);
    shop.handOver(id).expect(200);
    clock.set(jan(18, 10));
    shop.signIn();
    Response returned = shop.giveBack(id, jan(18, 9).plus(Duration.ofMinutes(30))).expect(200);
    assertThat(returned.text("settlement/lateFee")).isEqualTo("4400.00");
    return id;
  }

  private Response damage(String id, String charge) {
    return shop.act(
        id,
        "damage-reports",
        Map.of(
            "lineId",
            shop.booking(id).text("lines/0/id"),
            "unitId",
            shop.booking(id).text("lines/0/units/0/unitId"),
            "note",
            "Torn speaker grille",
            "charge",
            charge));
  }

  @Test
  void caseAThePlannedDepositCoversTheCharges() {
    String id = lateReturn();
    damage(id, "1500.00").expect(201);
    Response before = shop.booking(id);
    assertThat(before.text("settlement/outstanding")).isEqualTo("5900.00");
    assertThat(before.text("settlement/depositToApply")).isEqualTo("5900.00");
    assertThat(before.text("settlement/depositToRefund")).isEqualTo("2100.00");

    shop.act(id, "close", Map.of()).expect(422, "PAYMENT_METHOD_REQUIRED");
    Response closed = shop.act(id, "close", Map.of("refundMethod", "UPI")).expect(200);

    assertThat(closed.text("status")).isEqualTo("CLOSED");
    assertThat(closed.text("settlement/outstanding")).isEqualTo("0.00");
    assertThat(closed.text("settlement/depositHeld")).isEqualTo("0.00");
    assertThat(closed.text("settlement/depositRefunded")).isEqualTo("2100.00");
    assertThat(closed.at("allowedActions").isEmpty()).isTrue();
    assertThat(sum(closed, "IN")).isEqualByComparingTo("14600.00");
    assertThat(sum(closed, "OUT")).isEqualByComparingTo("2100.00");
    assertThat(sum(closed, "CHARGE")).isEqualByComparingTo("5900.00");
  }

  @Test
  void caseBTheRestMustBePaidOrWrittenOffByAnOwner() {
    String id = lateReturn();
    damage(id, "5000.00").expect(201);
    Response refused = shop.act(id, "close", Map.of()).expect(409, "BALANCE_OUTSTANDING");
    assertThat(refused.text("amountDue")).isEqualTo("1400.00");

    Map<String, Object> writeOff = Map.of("writeOff", Map.of("reason", "Regular customer"));
    shop.staff().post("/api/v1/bookings/" + id + "/close", writeOff).expect(403, "FORBIDDEN");
    Response closed = shop.act(id, "close", writeOff).expect(200);

    assertThat(closed.text("settlement/writtenOff")).isEqualTo("1400.00");
    assertThat(closed.text("settlement/outstanding")).isEqualTo("0.00");
  }

  @Test
  void caseBThePaidShortfallAllowsClosing() {
    String id = lateReturn();
    damage(id, "5000.00").expect(201);
    shop.pay(id, "BALANCE", "1400.00").expect(201);

    Response closed = shop.act(id, "close", Map.of()).expect(200);

    assertThat(closed.text("settlement/depositApplied")).isEqualTo("8000.00");
    assertThat(closed.text("settlement/depositRefunded")).isEqualTo("0.00");
  }

  @Test
  void caseCALateFeePaidInCashLeavesMoreOfTheDeposit() {
    String id = lateReturn();
    damage(id, "1500.00").expect(201);
    shop.pay(id, "BALANCE", "4400.00").expect(201);

    Response closed = shop.act(id, "close", Map.of("refundMethod", "CASH")).expect(200);

    assertThat(closed.text("settlement/depositRefunded")).isEqualTo("6500.00");
  }

  @Test
  void onlyAnOwnerCanReduceTheLateFee() {
    String id =
        shop.hold(jan(14, 10), jan(16, 18), line(speaker, 2), line(mixer, 1)).expect(201).id();
    shop.confirm(id);
    clock.set(jan(14, 10));
    shop.signIn();
    shop.handOver(id).expect(200);
    clock.set(jan(18, 10));
    shop.signIn();
    Map<String, Object> request =
        Map.of("lateFeeOverride", Map.of("amount", "500.00", "reason", "Flooded road"));
    shop.staff().post("/api/v1/bookings/" + id + "/return", request).expect(403, "FORBIDDEN");
    shop.act(
            id,
            "return",
            Map.of("lateFeeOverride", Map.of("amount", "4400.01", "reason", "Too high")))
        .expect(422, "INVALID_LATE_FEE_OVERRIDE");

    Response returned = shop.act(id, "return", request).expect(200);

    assertThat(returned.text("settlement/lateFee")).isEqualTo("500.00");
    String history = history(id).toString();
    assertThat(history).contains("LATE_FEE_OVERRIDDEN", "4400.00", "500.00", "Flooded road");
  }

  @Test
  void paymentsAreLimitedToWhatIsDue() {
    String id =
        shop.hold(jan(14, 10), jan(16, 18), line(speaker, 2), line(mixer, 1)).expect(201).id();
    shop.pay(id, "BALANCE", "1.00").expect(409, NOT_ALLOWED);
    confirm(id, "1649.99").expect(422, "ADVANCE_OUT_OF_RANGE");
    confirm(id, "6600.01").expect(422, "ADVANCE_OUT_OF_RANGE");
    shop.act(id, "confirm", Map.of("advance", Map.of("amount", "1650.00")))
        .expect(422, "PAYMENT_METHOD_REQUIRED");
    confirm(id, "2000.00").expect(200);

    shop.pay(id, "BALANCE", "4600.01").expect(422, "PAYMENT_EXCEEDS_DUE");
    shop.pay(id, "DEPOSIT_IN", "8000.01").expect(422, "PAYMENT_EXCEEDS_DUE");
    shop.pay(id, "BALANCE", "0.00").expect(400, "VALIDATION_FAILED");
    shop.pay(id, "BALANCE", "1.234").expect(400, "VALIDATION_FAILED");
    shop.pay(id, "DEPOSIT_IN", "5000.00").expect(201);
    Response incomplete = shop.act(id, "handover", Map.of()).expect(409, "DEPOSIT_NOT_COLLECTED");
    assertThat(incomplete.text("amountDue")).isEqualTo("3000.00");

    Map<String, Object> rest = Map.of("type", "DEPOSIT_IN", "amount", "3000.00", "method", "UPI");
    String key = UUID.randomUUID().toString();
    String path = "/api/v1/bookings/" + id + "/payments";
    shop.owner.post(path, rest, key).expect(201);
    Response replay = shop.owner.post(path, rest, key).expect(201);
    assertThat(replay.header("Idempotent-Replayed")).isEqualTo("true");
    Response booking = shop.booking(id);
    assertThat(booking.text("settlement/depositReceived")).isEqualTo("8000.00");
    assertThat(booking.text("settlement/outstanding")).isEqualTo("4600.00");
    assertThat(booking.at("ledger").size()).isEqualTo(3);
  }

  @Test
  void cancellingFreesTheStockAndRefundsTheDeposit() {
    String id =
        shop.hold(jan(14, 10), jan(16, 18), line(speaker, 4), line(mixer, 1)).expect(201).id();
    shop.confirm(id);
    shop.pay(id, "DEPOSIT_IN", "14000.00").expect(201);
    shop.act(
            id,
            "cancel",
            Map.of("reason", "Rain", "rentalRefund", "9999.00", "refundMethod", "UPI"))
        .expect(422, "REFUND_EXCEEDS_PAID");
    shop.act(id, "cancel", Map.of("reason", "Rain")).expect(422, "PAYMENT_METHOD_REQUIRED");

    Response cancelled =
        shop.act(
                id,
                "cancel",
                Map.of("reason", "Rain", "rentalRefund", "1000.00", "refundMethod", "UPI"))
            .expect(200);

    assertThat(cancelled.text("status")).isEqualTo("CANCELLED");
    assertThat(cancelled.text("settlement/rentalPaid")).isEqualTo("1850.00");
    assertThat(cancelled.text("settlement/depositHeld")).isEqualTo("0.00");
    assertThat(cancelled.text("settlement/outstanding")).isEqualTo("0.00");
    shop.hold(jan(14, 10), jan(16, 18), line(speaker, 4)).expect(201);
  }

  @Test
  void illegalStepsAreRefusedInEveryStatus() {
    Map<String, Object> cancel = Map.of("reason", "Test");
    String quote = shop.quote(jan(14, 10), jan(16, 18), line(speaker, 1)).expect(201).id();
    assertIllegal(quote, "QUOTE", "confirm", "handover", "return", "close");

    String id = shop.hold(jan(14, 10), jan(16, 18), line(speaker, 1)).expect(201).id();
    assertIllegal(id, "HOLD", "accept", "handover", "return", "close");
    shop.confirm(id);
    assertIllegal(id, "CONFIRMED", "accept", "confirm", "return", "close");
    clock.set(jan(14, 10));
    shop.signIn();
    shop.handOver(id).expect(200);
    assertIllegal(id, "HANDED_OVER", "accept", "confirm", "handover", "close", "cancel");
    damage(id, "10.00").expect(409, NOT_ALLOWED);
    clock.set(jan(15, 10));
    shop.signIn();
    shop.act(id, "return", Map.of()).expect(200);
    assertIllegal(id, "RETURNED", "accept", "confirm", "handover", "return", "cancel");
    shop.pay(id, "BALANCE", shop.booking(id).text("settlement/outstanding")).expect(201);
    shop.act(id, "close", Map.of("refundMethod", "UPI")).expect(200);
    assertIllegal(id, "CLOSED", "accept", "confirm", "handover", "return", "close", "cancel");
    shop.act(quote, "cancel", cancel).expect(200);
    assertIllegal(quote, "CANCELLED", "accept", "confirm", "handover", "return", "close", "cancel");
  }

  private void assertIllegal(String id, String status, String... actions) {
    Map<String, Object> bodies =
        Map.of(
            "confirm", Map.of("advance", Map.of("amount", "1.00", "method", "UPI")),
            "cancel", Map.of("reason", "Test"));
    for (String action : actions) {
      Response response =
          "accept".equals(action)
              ? shop.owner.post("/api/v1/quotes/" + id + "/accept", null)
              : shop.act(id, action, bodies.getOrDefault(action, Map.of()));
      // A booking that never was a quote is an unknown quote.
      if (response.status() == 404) {
        continue;
      }
      response.expect(409, "INVALID_TRANSITION");
      assertThat(response.text("currentStatus")).as(action).isEqualTo(status);
    }
  }

  @Test
  void handoverIsRefusedWhileTheUnitIsStillOut() {
    String late = shop.hold(jan(6, 10), jan(7, 18), line(mixer, 2)).expect(201).id();
    shop.confirm(late);
    String next = shop.hold(jan(8, 10), jan(9, 18), line(mixer, 1)).expect(201).id();
    shop.confirm(next);
    String nextLine = shop.booking(next).text("lines/0/id");
    clock.set(jan(6, 10));
    shop.signIn();
    shop.handOver(late).expect(200);

    clock.set(jan(8, 10));
    shop.signIn();
    maintenance.lengthenOverdue();
    shop.pay(next, "DEPOSIT_IN", "2000.00").expect(201);
    shop.act(next, "handover", Map.of()).expect(409, "ITEMS_NOT_RETURNED");
    assertThat(shop.owner.get("/api/v1/reports/overdue").text("items/0/affectedBookings/0/id"))
        .isEqualTo(next);
    // Nobody else can book the items that are still out.
    shop.hold(jan(8, 11), jan(8, 18), line(mixer, 1)).expect(409, "RESERVATION_CONFLICT");

    String spare = shop.unit(mixer, "SPARE");
    Response moved =
        shop.owner
            .put(
                "/api/v1/bookings/" + next + "/lines/" + nextLine + "/units",
                Map.of("unitIds", List.of(spare)))
            .expect(200);
    assertThat(moved.text("lines/0/units/0/unitId")).isEqualTo(spare);
    shop.act(next, "handover", Map.of()).expect(200);
    shop.act(late, "return", Map.of()).expect(200);
  }

  @Test
  void bulkItemsMustBeOnTheShelfAtHandover() {
    String chairs = shop.bulk("Chair", 10, 0, "15.00", "0.00");
    String late = shop.hold(jan(6, 10), jan(7, 18), line(chairs, 8)).expect(201).id();
    shop.confirm(late);
    String next = shop.hold(jan(8, 10), jan(9, 18), line(chairs, 5)).expect(201).id();
    shop.confirm(next);
    clock.set(jan(6, 10));
    shop.signIn();
    shop.handOver(late).expect(200);
    clock.set(jan(8, 10));
    shop.signIn();

    shop.act(next, "handover", Map.of()).expect(409, "ITEMS_NOT_RETURNED");
    shop.act(late, "return", Map.of()).expect(200);
    shop.act(next, "handover", Map.of()).expect(200);
  }

  @Test
  void anEarlyHandoverNeedsAFreeItem() {
    String first = shop.hold(jan(6, 10), jan(7, 18), line(mixer, 2)).expect(201).id();
    String second = shop.hold(jan(8, 10), jan(9, 18), line(mixer, 1)).expect(201).id();
    shop.confirm(second);
    shop.pay(second, "DEPOSIT_IN", "2000.00").expect(201);
    shop.act(second, "handover", Map.of()).expect(409, "RESERVATION_CONFLICT");

    shop.act(first, "cancel", Map.of("reason", "Changed plans")).expect(200);
    shop.act(second, "handover", Map.of()).expect(200);

    shop.hold(jan(6, 10), jan(7, 18), line(mixer, 2)).expect(409, "RESERVATION_CONFLICT");
  }

  @Test
  void anEarlyReturnFreesTheItemAfterTheBuffer() {
    String id = shop.hold(jan(6, 10), jan(12, 18), line(mixer, 2)).expect(201).id();
    shop.confirm(id);
    clock.set(jan(6, 10));
    shop.signIn();
    shop.handOver(id).expect(200);
    clock.set(jan(7, 10));
    shop.signIn();
    shop.giveBack(id, jan(7, 11)).expect(422, "INVALID_RETURN_TIME");
    shop.giveBack(id, jan(6, 9)).expect(422, "INVALID_RETURN_TIME");
    shop.act(id, "return", Map.of()).expect(200);

    shop.hold(jan(7, 11), jan(8, 18), line(mixer, 1)).expect(409, "RESERVATION_CONFLICT");
    shop.hold(jan(7, 13), jan(8, 18), line(mixer, 2)).expect(201);
  }

  @Test
  void aRentalThatIsOverCannotBeHandedOver() {
    String id = shop.hold(jan(6, 10), jan(6, 18), line(mixer, 1)).expect(201).id();
    shop.confirm(id);
    clock.set(jan(7, 10));
    shop.signIn();
    shop.pay(id, "DEPOSIT_IN", "2000.00").expect(201);
    shop.act(id, "handover", Map.of()).expect(409, "RENTAL_PERIOD_ENDED");
  }

  @Test
  void aUnitThatBrokeMeanwhileCannotBeHandedOver() {
    String id = shop.hold(jan(6, 10), jan(6, 18), line(mixer, 1)).expect(201).id();
    shop.confirm(id);
    Response booking = shop.booking(id);
    shop.owner
        .put(
            "/api/v1/items/" + mixer + "/units/" + booking.text("lines/0/units/0/unitId"),
            Map.of(
                "tag",
                booking.text("lines/0/units/0/tag"),
                "condition",
                "NEEDS_REPAIR",
                "active",
                true))
        .expect(200);
    clock.set(jan(6, 10));
    shop.signIn();
    shop.handOver(id).expect(409, "UNIT_NEEDS_REPAIR");
  }

  @Test
  void newSettingsDoNotChangeExistingBookings() {
    String id = shop.hold(jan(14, 10), jan(16, 18), line(speaker, 1)).expect(201).id();
    Map<String, Object> settings = new HashMap<>();
    settings.put("name", "Renamed shop");
    settings.put("pickupTime", "09:00");
    settings.put("returnTime", "20:00");
    settings.put("holdHours", 48);
    settings.put("quoteValidDays", 3);
    settings.put("advancePercent", 50);
    settings.put("lateFee", Map.of("type", "FLAT_PER_DAY", "value", "100.00", "graceMinutes", 0));
    Response saved = shop.owner.put("/api/v1/shop", settings).expect(200);
    assertThat(saved.text("settings/name")).isEqualTo("Renamed shop");

    Response existing = shop.booking(id);
    assertThat(existing.text("advanceDue")).isEqualTo("600.00");
    assertThat(existing.text("lateFeeRule/type")).isEqualTo("PERCENT_OF_DAILY_RATE");
    Response created = shop.hold(jan(14, 10), jan(16, 18), line(speaker, 1)).expect(201);
    assertThat(created.text("advanceDue")).isEqualTo("1200.00");
    assertThat(created.text("lateFeeRule/type")).isEqualTo("FLAT_PER_DAY");

    settings.put("returnTime", "09:00");
    shop.owner.put("/api/v1/shop", settings).expect(400, "VALIDATION_FAILED");
    settings.put("returnTime", "20:00");
    settings.put(
        "lateFee", Map.of("type", "PERCENT_OF_DAILY_RATE", "value", "500.01", "graceMinutes", 0));
    shop.owner.put("/api/v1/shop", settings).expect(400, "VALIDATION_FAILED");
  }

  @Test
  void damagePhotosAreStoredAndProtected() {
    String id = lateReturn();
    byte[] jpeg = new byte[2000];
    jpeg[0] = (byte) 0xFF;
    jpeg[1] = (byte) 0xD8;
    jpeg[2] = (byte) 0xFF;
    String photo = shop.owner.upload(jpeg).expect(201).id();
    shop.owner.upload("<svg></svg>".getBytes()).expect(422, "INVALID_IMAGE");
    byte[] tooLarge = new byte[1024 * 1024 + 1];
    System.arraycopy(jpeg, 0, tooLarge, 0, 3);
    shop.owner.upload(tooLarge).expect(413, "PAYLOAD_TOO_LARGE");
    TestShop other = newShop();
    String foreignPhoto = other.owner.upload(jpeg).expect(201).id();

    String path = "/api/v1/bookings/" + id + "/damage-reports";
    Map<String, Object> report = new HashMap<>();
    report.put("lineId", shop.booking(id).text("lines/0/id"));
    report.put("unitId", shop.booking(id).text("lines/0/units/0/unitId"));
    report.put("note", "Torn grille");
    report.put("charge", "250.00");
    report.put("markUnitNeedsRepair", true);
    report.put("photoIds", List.of(foreignPhoto));
    shop.owner.post(path, report).expect(422, "PHOTO_NOT_USABLE");
    report.put("photoIds", List.of(photo));
    Response booking = shop.owner.post(path, report).expect(201);

    assertThat(booking.text("damageReports/0/photos/0/id")).isEqualTo(photo);
    assertThat(booking.text("damageReports/0/charge")).isEqualTo("250.00");
    assertThat(booking.text("lines/0/units/0/condition")).isEqualTo("NEEDS_REPAIR");
    assertThat(booking.text("settlement/damage")).isEqualTo("250.00");
    shop.owner.post(path, report).expect(422, "PHOTO_NOT_USABLE");
    Response download = shop.owner.get("/api/v1/photos/" + photo).expect(200);
    assertThat(download.raw().body()).isEqualTo(jpeg);
    assertThat(download.header("Content-Type")).isEqualTo("image/jpeg");
    other.signIn();
    other.owner.get("/api/v1/photos/" + photo).expect(404, "NOT_FOUND");
  }

  @Test
  void theHistoryHasOneEntryPerStepWithoutPersonalData() {
    String id = lateReturn();
    damage(id, "1500.00").expect(201);
    shop.act(id, "close", Map.of("refundMethod", "UPI")).expect(200);

    Response history = history(id);
    List<String> actions = new ArrayList<>();
    history.at("items").forEach(entry -> actions.add(entry.path("action").asString()));
    assertThat(actions)
        .containsExactly(
            "BOOKING_CLOSED",
            "DAMAGE_RECORDED",
            "BOOKING_RETURNED",
            "BOOKING_HANDED_OVER",
            "PAYMENT_RECORDED",
            "PAYMENT_RECORDED",
            "BOOKING_CONFIRMED",
            "BOOKING_HELD");
    assertThat(history.body().toString()).doesNotContain("Test Customer", "9800000099");
    assertThat(history.text("items/0/actorName")).isEqualTo("Test Owner");
  }

  private Response history(String id) {
    return shop.owner.get("/api/v1/bookings/" + id + "/history").expect(200);
  }

  private Response confirm(String id, String amount) {
    return shop.act(id, "confirm", Map.of("advance", Map.of("amount", amount, "method", "UPI")));
  }

  private static BigDecimal sum(Response booking, String direction) {
    BigDecimal sum = BigDecimal.ZERO;
    for (var entry : booking.at("ledger")) {
      if (direction.equals(entry.path("direction").asString())) {
        sum = sum.add(new BigDecimal(entry.path("amount").asString()));
      }
    }
    return sum;
  }
}
