package com.rentaldesk.reservation;

import static com.rentaldesk.support.TestShop.line;
import static com.rentaldesk.support.TestShop.order;
import static org.assertj.core.api.Assertions.assertThat;

import com.rentaldesk.booking.domain.ReservationMaintenance;
import com.rentaldesk.support.Api.Response;
import com.rentaldesk.support.IntegrationTest;
import com.rentaldesk.support.TestShop;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

/** Buffers, limits, expiry and idempotency of bookings and quotes. */
class ReservationRulesIT extends IntegrationTest {

  private static final String CONFLICT = "RESERVATION_CONFLICT";

  @Autowired private ReservationMaintenance maintenance;

  @AfterEach
  void nothingOverlaps() {
    assertNoOverlaps();
  }

  @ParameterizedTest
  @CsvSource({
    "2027-01-16T21:59:00+05:30, 2027-01-17T18:00:00+05:30, 409",
    "2027-01-16T22:00:00+05:30, 2027-01-17T18:00:00+05:30, 201",
    "2027-01-13T10:00:00+05:30, 2027-01-14T06:00:00+05:30, 201",
    "2027-01-13T10:00:00+05:30, 2027-01-14T08:00:00+05:30, 409"
  })
  void theBufferBelongsToTheReservation(String start, String end, int status) {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 1, 4);
    shop.hold(jan(14, 10), jan(16, 18), line(item, 1)).expect(201);
    Map<String, Object> body = order(jan(1, 0), jan(1, 0), line(item, 1));
    body.put("startAt", start);
    body.put("endAt", end);

    Response response = shop.owner.post("/api/v1/bookings", body).expect(status);

    if (status == 409) {
      assertThat(response.text("code")).isEqualTo(CONFLICT);
      assertThat(Instant.parse(response.text("conflicts/0/periods/0/to"))).isEqualTo(jan(16, 22));
    }
  }

  @Test
  void refusesInvalidPeriodsAndLines() {
    TestShop shop = newShop();
    String camera = shop.unique("Camera", 2, 0);
    String chair = shop.bulk("Chair", 10, 0, "15.00", "0.00");
    Instant start = jan(10, 10);
    Instant end = jan(12, 18);

    shop.hold(end, start, line(camera, 1)).expect(422, "INVALID_PERIOD");
    shop.hold(start, start, line(camera, 1)).expect(422, "INVALID_PERIOD");
    shop.hold(start, start.plus(Duration.ofDays(91)), line(camera, 1))
        .expect(422, "INVALID_PERIOD");
    shop.hold(jan(400, 10), jan(401, 10), line(camera, 1)).expect(422, "INVALID_PERIOD");
    shop.hold(jan(4, 10), end, line(camera, 1)).expect(422, "START_IN_PAST");
    shop.hold(clock.instant().minus(Duration.ofMinutes(14)), end, line(camera, 1)).expect(201);
    shop.hold(start, end, line(chair, 0)).expect(400, "VALIDATION_FAILED");
    shop.hold(start, end, line(chair, -1)).expect(400, "VALIDATION_FAILED");
    shop.hold(start, end, line(chair, 11)).expect(422, "QUANTITY_EXCEEDS_STOCK");
    shop.hold(start, end, line(chair, 1), line(chair, 2)).expect(422, "DUPLICATE_ITEM");
    Response unknown =
        shop.hold(start, end, line(chair, 1), line(UUID.randomUUID().toString(), 1))
            .expect(422, "UNKNOWN_REFERENCE");
    assertThat(unknown.text("errors/0/field")).isEqualTo("lines[1].itemId");

    Map<String, Object> longNotes = order(start, end, line(chair, 1));
    longNotes.put("notes", "x".repeat(2001));
    shop.owner.post("/api/v1/bookings", longNotes).expect(400, "VALIDATION_FAILED");
    Map<String, Object> twoCustomers = order(start, end, line(chair, 1));
    twoCustomers.put("customerId", UUID.randomUUID().toString());
    shop.owner.post("/api/v1/bookings", twoCustomers).expect(400, "VALIDATION_FAILED");
    Map<String, Object> noLines = order(start, end);
    shop.owner.post("/api/v1/bookings", noLines).expect(400, "VALIDATION_FAILED");
    Map<String, Object> unknownField = order(start, end, line(chair, 1));
    unknownField.put("price", "1.00");
    assertThat(shop.owner.post("/api/v1/bookings", unknownField).status()).isEqualTo(400);
    shop.owner.post("/api/v1/bookings", "{\"startAt\": ").expect(400, "MALFORMED_REQUEST");
    shop.owner
        .send("POST", "/api/v1/bookings", order(start, end, line(chair, 1)), Map.of())
        .expect(400, "IDEMPOTENCY_KEY_REQUIRED");
    shop.owner
        .post("/api/v1/bookings", order(start, end, line(chair, 1)), "short")
        .expect(400, "IDEMPOTENCY_KEY_REQUIRED");
    assertThat(shop.owner.get("/api/v1/bookings").at("totalItems").asInt()).isEqualTo(1);
  }

  @Test
  void staffCanChooseTheUnits() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 0, 0);
    String first = shop.unit(item, "A");
    String second = shop.unit(item, "B");
    String other = shop.unit(shop.unique("Lens", 0, 0), "C");
    Instant start = jan(10, 10);
    Instant end = jan(12, 18);

    Response booking =
        shop.hold(start, end, Map.of("itemId", item, "quantity", 1, "unitIds", List.of(second)))
            .expect(201);
    assertThat(booking.text("lines/0/units/0/unitId")).isEqualTo(second);
    shop.hold(start, end, Map.of("itemId", item, "quantity", 1, "unitIds", List.of(second)))
        .expect(409, CONFLICT);
    shop.hold(start, end, Map.of("itemId", item, "quantity", 1, "unitIds", List.of(other)))
        .expect(422, "UNIT_SELECTION_INVALID");
    shop.hold(start, end, Map.of("itemId", item, "quantity", 1, "unitIds", List.of(first, second)))
        .expect(422, "UNIT_SELECTION_INVALID");
    assertThat(shop.hold(start, end, line(item, 1)).expect(201).text("lines/0/units/0/unitId"))
        .isEqualTo(first);
  }

  @Test
  void aUnitThatNeedsRepairIsNotOffered() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 0, 0);
    String unit = shop.unit(item, "A");
    shop.owner
        .put(
            "/api/v1/items/" + item + "/units/" + unit,
            Map.of("tag", "A", "condition", "NEEDS_REPAIR", "active", true))
        .expect(200);

    shop.hold(jan(10, 10), jan(12, 18), line(item, 1)).expect(422, "QUANTITY_EXCEEDS_STOCK");
  }

  @Test
  void anExpiredHoldFreesTheItemEvenBeforeTheJob() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 1, 0);
    String expired = shop.hold(jan(10, 10), jan(12, 18), line(item, 1)).expect(201).id();
    shop.hold(jan(10, 10), jan(12, 18), line(item, 1)).expect(409, CONFLICT);

    clock.advance(Duration.ofHours(25));
    shop.signIn();

    shop.act(expired, "confirm", Map.of("advance", Map.of("amount", "600.00", "method", "UPI")))
        .expect(409, "HOLD_EXPIRED");
    shop.hold(jan(10, 10), jan(12, 18), line(item, 1)).expect(201);
    assertThat(shop.booking(expired).text("status")).isEqualTo("EXPIRED");
  }

  @Test
  void theJobExpiresHoldsAndQuotes() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 1, 0);
    String hold = shop.hold(jan(20, 10), jan(21, 18), line(item, 1)).expect(201).id();
    String quote = shop.quote(jan(20, 10), jan(21, 18), line(item, 1)).expect(201).id();

    clock.advance(Duration.ofHours(25));
    maintenance.expireDue();
    shop.signIn();
    assertThat(shop.booking(hold).text("status")).isEqualTo("EXPIRED");
    assertThat(shop.booking(quote).text("status")).isEqualTo("QUOTE");

    clock.advance(Duration.ofDays(7));
    shop.signIn();
    Response late = shop.booking(quote);
    assertThat(late.at("allowedActions").toString()).doesNotContain("ACCEPT");
    shop.owner.post("/api/v1/quotes/" + quote + "/accept", null).expect(409, "QUOTE_EXPIRED");
    maintenance.expireDue();
    assertThat(shop.booking(quote).text("status")).isEqualTo("EXPIRED");
  }

  @Test
  void aQuoteReservesNothingUntilItIsAccepted() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 1, 0);
    Response quote = shop.quote(jan(10, 10), jan(12, 18), line(item, 1)).expect(201);
    assertThat(quote.text("status")).isEqualTo("QUOTE");
    assertThat(quote.at("lines/0/availableNow").asBoolean()).isTrue();

    // The quoted price stays, also when the item becomes more expensive.
    shop.owner
        .put(
            "/api/v1/items/" + item,
            Map.of(
                "name",
                "Camera",
                "dailyRate",
                "999.00",
                "deposit",
                "0.00",
                "bufferHours",
                0,
                "active",
                true,
                "version",
                0))
        .expect(200);
    Response hold = shop.owner.post("/api/v1/quotes/" + quote.id() + "/accept", null).expect(200);
    assertThat(hold.text("status")).isEqualTo("HOLD");
    assertThat(hold.text("rentalTotal")).isEqualTo("2400.00");

    Response taken = shop.quote(jan(10, 10), jan(12, 18), line(item, 1)).expect(201);
    assertThat(taken.at("lines/0/availableNow").asBoolean()).isFalse();
    shop.owner.post("/api/v1/quotes/" + taken.id() + "/accept", null).expect(409, CONFLICT);
    assertThat(
            shop.act(taken.id(), "cancel", Map.of("reason", "Declined")).expect(200).text("status"))
        .isEqualTo("CANCELLED");
  }

  @Test
  void editingAQuoteCalculatesItAgainAndChecksTheVersion() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 3, 0);
    Response quote = shop.quote(jan(10, 10), jan(12, 18), line(item, 1)).expect(201);
    int version = quote.at("version").asInt();
    String path = "/api/v1/bookings/" + quote.id();

    Response edited =
        shop.owner
            .patch(
                path,
                Map.of("version", version, "lines", List.of(line(item, 2)), "notes", "Call first"))
            .expect(200);
    assertThat(edited.text("rentalTotal")).isEqualTo("4800.00");
    assertThat(edited.text("notes")).isEqualTo("Call first");
    assertThat(edited.at("version").asInt()).isGreaterThan(version);

    Response stale =
        shop.owner
            .patch(path, Map.of("version", version, "notes", "x"))
            .expect(409, "STALE_VERSION");
    assertThat(stale.at("currentVersion").asInt()).isEqualTo(edited.at("version").asInt());
    Response shorter =
        shop.owner
            .patch(
                path,
                Map.of("version", edited.at("version").asInt(), "endAt", jan(11, 18).toString()))
            .expect(200);
    assertThat(shorter.text("notes")).isEqualTo("Call first");
    Response cleared =
        shop.owner
            .patch(path, "{\"version\": " + shorter.at("version").asInt() + ", \"notes\": null}")
            .expect(200);
    assertThat(cleared.at("notes").isNull()).isTrue();
    shop.owner
        .patch(path, Map.of("version", cleared.at("version").asInt()))
        .expect(400, "VALIDATION_FAILED");
    shop.owner
        .patch(path, Map.of("version", cleared.at("version").asInt(), "notes", 5))
        .expect(400, "VALIDATION_FAILED");
  }

  @Test
  void aHoldCanOnlyHaveItsNotesEdited() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 1, 0);
    Response hold = shop.hold(jan(10, 10), jan(12, 18), line(item, 1)).expect(201);
    int version = hold.at("version").asInt();
    String path = "/api/v1/bookings/" + hold.id();

    shop.owner
        .patch(path, Map.of("version", version, "endAt", jan(13, 18).toString()))
        .expect(409, "ACTION_NOT_ALLOWED_IN_STATUS");
    shop.owner.patch(path, Map.of("version", version, "notes", "Side door")).expect(200);
  }

  @Test
  void aRepeatedRequestReturnsTheFirstAnswer() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 2, 0);
    Map<String, Object> body = order(jan(10, 10), jan(12, 18), line(item, 1));
    String key = UUID.randomUUID().toString();

    Response first = shop.owner.post("/api/v1/bookings", body, key).expect(201);
    Response second = shop.owner.post("/api/v1/bookings", body, key).expect(201);
    assertThat(first.header("Idempotent-Replayed")).isNull();
    assertThat(second.header("Idempotent-Replayed")).isEqualTo("true");
    assertThat(second.raw().body()).isEqualTo(first.raw().body());

    Map<String, Object> other = order(jan(10, 10), jan(13, 18), line(item, 1));
    shop.owner.post("/api/v1/bookings", other, key).expect(422, "IDEMPOTENCY_KEY_REUSED");
    shop.owner.post("/api/v1/quotes", body, key).expect(422, "IDEMPOTENCY_KEY_REUSED");
    assertThat(shop.owner.get("/api/v1/bookings").at("totalItems").asInt()).isEqualTo(1);
  }

  @Test
  void aFailedRequestDoesNotUseUpItsKey() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 1, 0);
    String blocking = shop.hold(jan(10, 10), jan(12, 18), line(item, 1)).expect(201).id();
    Map<String, Object> body = order(jan(10, 10), jan(12, 18), line(item, 1));
    String key = UUID.randomUUID().toString();
    shop.owner.post("/api/v1/bookings", body, key).expect(409, CONFLICT);

    shop.act(blocking, "cancel", Map.of("reason", "Changed plans")).expect(200);

    shop.owner.post("/api/v1/bookings", body, key).expect(201);
  }

  @Test
  void availabilityUsesTheHighestQuantityAtOneMoment() {
    TestShop shop = newShop();
    String chairs = shop.bulk("Chair", 10, 0, "15.00", "0.00");
    shop.hold(jan(10, 10), jan(11, 10), line(chairs, 6)).expect(201);
    shop.hold(jan(12, 10), jan(13, 10), line(chairs, 7)).expect(201);
    shop.quote(jan(10, 10), jan(13, 10), line(chairs, 3)).expect(201);

    assertThat(free(shop, chairs, jan(9, 10), jan(14, 10))).isEqualTo(3);
    assertThat(free(shop, chairs, jan(11, 10), jan(12, 10))).isEqualTo(10);
    shop.hold(jan(10, 10), jan(13, 10), line(chairs, 3)).expect(201);
    shop.hold(jan(10, 10), jan(13, 10), line(chairs, 1)).expect(409, CONFLICT);
  }

  @Test
  void theCalendarShowsDaysAndReservations() {
    TestShop shop = newShop();
    String camera = shop.unique("Camera", 2, 4);
    String unused = shop.bulk("Chair", 10, 0, "15.00", "0.00");
    String booking = shop.hold(jan(10, 10), jan(11, 22), line(camera, 1)).expect(201).id();

    Response calendar =
        shop.owner
            .get(
                "/api/v1/availability/calendar?itemId=" + camera + "&from=2027-01-09&to=2027-01-13")
            .expect(200);
    List<Integer> free = new ArrayList<>();
    calendar.at("days").forEach(day -> free.add(day.path("available").asInt()));
    assertThat(free).containsExactly(2, 1, 1, 1, 2);
    assertThat(calendar.at("blocks").size()).isEqualTo(1);
    assertThat(calendar.text("blocks/0/bookingId")).isEqualTo(booking);

    Response empty =
        shop.owner
            .get(
                "/api/v1/availability/calendar?itemId=" + unused + "&from=2027-01-09&to=2027-01-10")
            .expect(200);
    assertThat(empty.at("blocks").isEmpty()).isTrue();
    assertThat(empty.at("days/0/available").asInt()).isEqualTo(10);
    shop.owner
        .get("/api/v1/availability/calendar?itemId=" + unused + "&from=2027-01-09&to=2027-06-10")
        .expect(422, "INVALID_PERIOD");
  }

  private static int free(TestShop shop, String item, Instant from, Instant to) {
    return shop.owner
        .get("/api/v1/availability?itemId=" + item + "&from=" + from + "&to=" + to)
        .expect(200)
        .at("availableQuantity")
        .asInt();
  }
}
