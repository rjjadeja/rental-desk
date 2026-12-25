package com.rentaldesk.tenant;

import static com.rentaldesk.support.TestShop.line;
import static com.rentaldesk.support.TestShop.order;
import static org.assertj.core.api.Assertions.assertThat;

import com.rentaldesk.support.Api.Response;
import com.rentaldesk.support.IntegrationTest;
import com.rentaldesk.support.TestShop;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Whatever shop A knows about identifiers of shop B, it gets nothing. */
class TenantIsolationIT extends IntegrationTest {

  private static final String NOT_FOUND = "NOT_FOUND";
  private static final String UNKNOWN = "UNKNOWN_REFERENCE";

  @Test
  void identifiersOfAnotherShopDoNotExist() {
    TestShop attacker = newShop();
    TestShop victim = newShop();
    String item = victim.unique("Camera", 0, 0);
    String unit = victim.unit(item, "A");
    String customer = victim.customer("Private Person", "9811111111");
    Response booking = victim.hold(jan(10, 10), jan(12, 18), line(item, 1)).expect(201);
    String quote = victim.quote(jan(10, 10), jan(12, 18), line(item, 1)).expect(201).id();
    String user = victim.owner.get("/api/v1/me").text("user/id");
    String bookingPath = "/api/v1/bookings/" + booking.id();

    for (String path :
        List.of(
            "/api/v1/items/" + item,
            "/api/v1/items/" + item + "/units",
            "/api/v1/customers/" + customer,
            bookingPath,
            bookingPath + "/history",
            "/api/v1/availability?itemId=" + item + "&from=" + jan(10, 10) + "&to=" + jan(11, 10),
            "/api/v1/availability/calendar?itemId=" + item + "&from=2027-01-10&to=2027-01-11")) {
      attacker.owner.get(path).expect(404, NOT_FOUND);
    }

    Map<String, Object> itemBody =
        Map.of(
            "name",
            "Stolen",
            "dailyRate",
            "1.00",
            "deposit",
            "0.00",
            "bufferHours",
            0,
            "active",
            true,
            "version",
            0);
    attacker.owner.put("/api/v1/items/" + item, itemBody).expect(404, NOT_FOUND);
    attacker.owner.delete("/api/v1/items/" + item).expect(404, NOT_FOUND);
    attacker
        .owner
        .post("/api/v1/items/" + item + "/units", Map.of("tag", "X"))
        .expect(404, NOT_FOUND);
    attacker
        .owner
        .put(
            "/api/v1/items/" + item + "/units/" + unit,
            Map.of("tag", "X", "condition", "GOOD", "active", true))
        .expect(404, NOT_FOUND);
    attacker.owner.delete("/api/v1/items/" + item + "/units/" + unit).expect(404, NOT_FOUND);
    attacker.owner.put("/api/v1/customers/" + customer, Map.of("name", "X")).expect(404, NOT_FOUND);
    attacker.owner.patch("/api/v1/users/" + user, Map.of("name", "X")).expect(404, NOT_FOUND);
    attacker.owner.patch(bookingPath, Map.of("version", 0, "notes", "X")).expect(404, NOT_FOUND);
    attacker.owner.post("/api/v1/quotes/" + quote + "/accept", null).expect(404, NOT_FOUND);

    String line = booking.text("lines/0/id");
    Map<String, Map<String, Object>> actions =
        Map.of(
            "confirm", Map.of("advance", Map.of("amount", "600.00", "method", "UPI")),
            "handover", Map.of(),
            "return", Map.of(),
            "close", Map.of(),
            "cancel", Map.of("reason", "X"),
            "payments", Map.of("type", "BALANCE", "amount", "1.00", "method", "UPI"),
            "damage-reports", Map.of("lineId", line, "note", "Broken", "charge", "1.00"));
    actions.forEach(
        (action, body) -> attacker.act(booking.id(), action, body).expect(404, NOT_FOUND));
    attacker
        .owner
        .put(bookingPath + "/lines/" + line + "/units", Map.of("unitIds", List.of(unit)))
        .expect(404, NOT_FOUND);

    Response unchanged = victim.booking(booking.id());
    assertThat(unchanged.text("status")).isEqualTo("HOLD");
    assertThat(unchanged.at("version").asInt()).isEqualTo(booking.at("version").asInt());
  }

  @Test
  void referencesToAnotherShopAreUnknown() {
    TestShop attacker = newShop();
    TestShop victim = newShop();
    String foreignItem = victim.unique("Camera", 1, 0);
    String foreignCustomer = victim.customer("Private Person", "9811111111");
    String ownItem = attacker.unique("Camera", 0, 0);
    attacker.unit(ownItem, "A");
    String foreignEnquiry =
        victim
            .owner
            .post("/api/v1/enquiries/parse", Map.of("text", "1 camera tomorrow"))
            .expect(200)
            .text("enquiryId");
    String foreignUnit = victim.unit(foreignItem, "B");

    attacker.hold(jan(10, 10), jan(12, 18), line(foreignItem, 1)).expect(422, UNKNOWN);
    attacker.quote(jan(10, 10), jan(12, 18), line(foreignItem, 1)).expect(422, UNKNOWN);
    Map<String, Object> body = order(jan(10, 10), jan(12, 18), line(ownItem, 1));
    body.remove("newCustomer");
    body.put("customerId", foreignCustomer);
    attacker.owner.post("/api/v1/bookings", body).expect(422, UNKNOWN);
    Map<String, Object> quote = new HashMap<>(order(jan(10, 10), jan(12, 18), line(ownItem, 1)));
    quote.put("enquiryId", foreignEnquiry);
    attacker.owner.post("/api/v1/quotes", quote).expect(422, UNKNOWN);
    attacker
        .hold(
            jan(10, 10),
            jan(12, 18),
            Map.of("itemId", ownItem, "quantity", 1, "unitIds", List.of(foreignUnit)))
        .expect(422, "UNIT_SELECTION_INVALID");
    assertThat(attacker.owner.get("/api/v1/bookings").at("totalItems").asInt()).isZero();
  }

  @Test
  void listsShowOnlyTheOwnShop() {
    TestShop empty = newShop();
    TestShop busy = newShop();
    String item = busy.unique("Camera", 1, 0);
    busy.hold(jan(10, 10), jan(12, 18), line(item, 1)).expect(201);

    for (String path :
        List.of(
            "/api/v1/items",
            "/api/v1/customers",
            "/api/v1/bookings",
            "/api/v1/reports/upcoming?days=30",
            "/api/v1/reports/overdue",
            "/api/v1/reports/utilisation")) {
      Response page = empty.owner.get(path).expect(200);
      assertThat(page.at("totalItems").asInt()).as(path).isZero();
      assertThat(page.at("totalPages").asInt()).as(path).isZero();
      assertThat(page.at("items").isEmpty()).as(path).isTrue();
    }
    assertThat(empty.owner.get("/api/v1/reports/revenue").expect(200).text("totals/total"))
        .isEqualTo("0.00");
  }
}
