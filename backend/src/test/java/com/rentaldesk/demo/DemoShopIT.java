package com.rentaldesk.demo;

import static com.rentaldesk.support.TestShop.line;
import static org.assertj.core.api.Assertions.assertThat;

import com.rentaldesk.demo.domain.DemoResetService;
import com.rentaldesk.support.Api;
import com.rentaldesk.support.Api.Response;
import com.rentaldesk.support.IntegrationTest;
import com.rentaldesk.support.MutableClock;
import com.rentaldesk.support.TestShop;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class DemoShopIT extends IntegrationTest {

  @Autowired private DemoResetService demo;

  private Api owner;
  private String refreshToken;

  @BeforeEach
  void resetAndSignIn() {
    clock.set(MutableClock.START.plus(Duration.ofHours(3)));
    jdbc.sql("UPDATE tenant SET demo_reset_at = NULL WHERE is_demo").update();
    demo.resetIfDue();
    owner = visitor();
    signIn();
  }

  private void signIn() {
    JsonNode account = visitor().get("/api/v1/public/config").expect(200).at("demo");
    Response session =
        visitor()
            .post(
                "/api/v1/auth/login",
                Map.of(
                    "email", account.path("email").asString(),
                    "password", account.path("password").asString()))
            .expect(200);
    owner.setToken(session.text("accessToken"));
    refreshToken = session.text("refreshToken");
  }

  @Test
  void theDemoShopHasBookingsInEveryStatus() {
    Map<String, Integer> statuses = new TreeMap<>();
    Response page = owner.get("/api/v1/bookings?size=100").expect(200);
    page.at("items")
        .forEach(item -> statuses.merge(item.path("status").asString(), 1, Integer::sum));

    assertThat(statuses)
        .isEqualTo(
            Map.of(
                "QUOTE", 2,
                "HOLD", 1,
                "CONFIRMED", 3,
                "HANDED_OVER", 3,
                "RETURNED", 1,
                "CLOSED", 12,
                "CANCELLED", 1,
                "EXPIRED", 1));
    for (JsonNode item : page.at("items")) {
      Response booking = owner.get("/api/v1/bookings/" + item.path("id").asString()).expect(200);
      if ("CLOSED".equals(booking.text("status"))) {
        assertThat(booking.text("settlement/outstanding")).isEqualTo("0.00");
        assertThat(booking.text("settlement/depositHeld")).isEqualTo("0.00");
      }
    }
    assertThat(owner.get("/api/v1/me").at("shop/isDemo").asBoolean()).isTrue();
    assertThat(owner.get("/api/v1/items").at("totalItems").asInt()).isEqualTo(10);
    assertNoOverlaps();
  }

  @Test
  void theReportsHaveData() {
    Response overdue = owner.get("/api/v1/reports/overdue").expect(200);
    assertThat(overdue.at("totalItems").asInt()).isEqualTo(2);
    assertThat(overdue.at("items/1/affectedBookings").size()).isEqualTo(1);
    Response revenue = owner.get("/api/v1/reports/revenue").expect(200);
    assertThat(revenue.at("totals/bookingsClosed").asInt()).isGreaterThanOrEqualTo(10);
    assertThat(owner.get("/api/v1/reports/utilisation").at("items/0/utilisationPercent").asDouble())
        .isPositive();
    assertThat(owner.get("/api/v1/reports/upcoming").at("totalItems").asInt()).isEqualTo(4);
  }

  @Test
  void theLateLensStoryWorks() {
    maintenance.lengthenOverdue();
    clock.set(jan(5, 13));
    signIn();
    Response overdue = owner.get("/api/v1/reports/overdue");
    String late = overdue.text("items/1/booking/id");
    String waiting = overdue.text("items/1/affectedBookings/0/id");
    Response booking = owner.get("/api/v1/bookings/" + waiting).expect(200);
    String path = "/api/v1/bookings/" + waiting;
    owner.post(path + "/handover", Map.of()).expect(409, "ITEMS_NOT_RETURNED");

    String lens = booking.text("lines/0/itemId");
    String spare =
        owner
            .get("/api/v1/items/" + lens + "/units")
            .at("items")
            .valueStream()
            .filter(unit -> "LENS-02".equals(unit.path("tag").asString()))
            .findFirst()
            .orElseThrow()
            .path("id")
            .asString();
    owner
        .put(
            path + "/lines/" + booking.text("lines/0/id") + "/units",
            Map.of("unitIds", List.of(spare)))
        .expect(200);
    owner.post(path + "/handover", Map.of()).expect(200);
    owner.post("/api/v1/bookings/" + late + "/return", Map.of()).expect(200);
    assertNoOverlaps();
  }

  @Test
  void theFullCycleWorksWithTheDemoAccount() {
    // The first mixer is still out with the oldest late booking.
    String late = owner.get("/api/v1/reports/overdue").text("items/0/booking/id");
    owner.post("/api/v1/bookings/" + late + "/return", Map.of()).expect(200);
    Response enquiry =
        owner
            .post(
                "/api/v1/enquiries/parse",
                Map.of(
                    "text",
                    "need 2 speakers and a mixer from 14th to 16th for a wedding, Rakesh"
                        + " 9811111111"))
            .expect(200);
    assertThat(enquiry.text("rentalTotal")).isEqualTo("6600.00");
    assertThat(enquiry.text("startAt")).isEqualTo(jan(14, 10).toString());
    assertThat(enquiry.text("endAt")).isEqualTo(jan(16, 18).toString());
    Map<String, Object> body = new HashMap<>();
    body.put("enquiryId", enquiry.text("enquiryId"));
    body.put("newCustomer", Map.of("name", "Rakesh", "phone", "9811111111"));
    body.put("startAt", enquiry.text("startAt"));
    body.put("endAt", enquiry.text("endAt"));
    body.put(
        "lines",
        List.of(
            line(enquiry.text("lines/0/item/itemId"), 2),
            line(enquiry.text("lines/1/item/itemId"), 1)));
    String id = owner.post("/api/v1/quotes", body).expect(201).id();
    String path = "/api/v1/bookings/" + id;
    owner.post("/api/v1/quotes/" + id + "/accept", null).expect(200);
    owner
        .post(path + "/confirm", Map.of("advance", Map.of("amount", "1650.00", "method", "UPI")))
        .expect(200);
    for (Map<String, String> payment :
        List.of(
            Map.of("type", "BALANCE", "amount", "4950.00", "method", "CASH"),
            Map.of("type", "DEPOSIT_IN", "amount", "8000.00", "method", "UPI"))) {
      owner.post(path + "/payments", payment).expect(201);
    }
    clock.set(jan(14, 10));
    signIn();
    owner.post(path + "/handover", Map.of()).expect(200);
    clock.set(jan(18, 9));
    signIn();
    Response returned = owner.post(path + "/return", Map.of()).expect(200);
    owner
        .post(
            path + "/damage-reports",
            Map.of(
                "lineId",
                returned.text("lines/0/id"),
                "unitId",
                returned.text("lines/0/units/0/unitId"),
                "note",
                "Torn grille",
                "charge",
                "1500.00"))
        .expect(201);
    Response closed = owner.post(path + "/close", Map.of("refundMethod", "UPI")).expect(200);

    assertThat(closed.text("status")).isEqualTo("CLOSED");
    assertThat(closed.text("settlement/depositRefunded")).isEqualTo("2100.00");
  }

  @Test
  void aResetRestoresTheSeedAndKeepsVisitorsSignedIn() {
    TestShop other = newShop();
    String otherItem = other.unique("Camera", 1, 0);
    other.hold(jan(10, 10), jan(12, 18), line(otherItem, 1)).expect(201);
    Response booking = owner.get("/api/v1/bookings?status=HOLD").expect(200);
    String hold = booking.text("items/0/id");
    owner
        .post("/api/v1/bookings/" + hold + "/cancel", Map.of("reason", "Playing around"))
        .expect(200);
    owner
        .post(
            "/api/v1/users",
            Map.of(
                "name", "Visitor",
                "email", "visitor@demo.example",
                "password", TestShop.PASSWORD,
                "role", "STAFF"))
        .expect(201);
    String me = owner.get("/api/v1/me").text("user/id");
    owner
        .patch("/api/v1/users/" + me, Map.of("password", "something-else-1"))
        .expect(403, "DEMO_RESTRICTED");

    demo.resetIfDue();
    assertThat(owner.get("/api/v1/bookings/" + hold).text("status")).isEqualTo("CANCELLED");

    clock.advance(Duration.ofHours(6));
    demo.resetIfDue();
    Response session =
        visitor().post("/api/v1/auth/refresh", Map.of("refreshToken", refreshToken)).expect(200);
    owner.setToken(session.text("accessToken"));
    assertThat(owner.get("/api/v1/bookings/" + hold).expect(200).text("status")).isEqualTo("HOLD");
    assertThat(owner.get("/api/v1/users").at("totalItems").asInt()).isEqualTo(2);
    other.signIn();
    assertThat(other.owner.get("/api/v1/bookings").at("totalItems").asInt()).isEqualTo(1);
  }
}
