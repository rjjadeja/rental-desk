package com.rentaldesk.support;

import com.rentaldesk.support.Api.Response;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A new shop with a signed in owner, and shortcuts for common requests. */
public final class TestShop {

  public static final String PASSWORD = "correct-horse-battery";

  public final Api owner;
  public final String slug;
  public final String email;
  public final UUID id;
  private final String baseUrl;

  private TestShop(String baseUrl, String timezone) {
    this.baseUrl = baseUrl;
    this.slug = "shop-" + UUID.randomUUID().toString().substring(0, 12);
    this.email = slug + "@example.com";
    this.owner = new Api(baseUrl);
    Response signup =
        owner
            .post(
                "/api/v1/auth/signup",
                Map.of(
                    "shopName", "Shop " + slug,
                    "slug", slug,
                    "ownerName", "Test Owner",
                    "email", email,
                    "password", PASSWORD,
                    "timezone", timezone,
                    "currency", "INR"))
            .expect(201);
    owner.setToken(signup.text("accessToken"));
    this.id = UUID.fromString(signup.text("shop/id"));
  }

  static TestShop create(String baseUrl, String timezone) {
    return new TestShop(baseUrl, timezone);
  }

  /** Signs the owner in again, for example after the clock was moved past the token lifetime. */
  public void signIn() {
    owner.setToken(login(email));
  }

  public Api staff() {
    String staffEmail = "staff-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    owner
        .post(
            "/api/v1/users",
            Map.of("name", "Staff", "email", staffEmail, "password", PASSWORD, "role", "STAFF"))
        .expect(201);
    Api staff = new Api(baseUrl);
    staff.setToken(login(staffEmail));
    return staff;
  }

  private String login(String userEmail) {
    return new Api(baseUrl)
        .post("/api/v1/auth/login", Map.of("email", userEmail, "password", PASSWORD))
        .expect(200)
        .text("accessToken");
  }

  /** An item with a number of units, 800.00 a day and 3000.00 deposit. */
  public String unique(String name, int units, int bufferHours) {
    return unique(name, units, bufferHours, "800.00", "3000.00");
  }

  public String unique(String name, int units, int bufferHours, String rate, String deposit) {
    String item =
        owner
            .post("/api/v1/items", item(name, "UNIQUE", rate, deposit, bufferHours))
            .expect(201)
            .id();
    for (int i = 1; i <= units; i++) {
      unit(item, "U-" + i);
    }
    return item;
  }

  public String unit(String itemId, String tag) {
    return owner.post("/api/v1/items/" + itemId + "/units", Map.of("tag", tag)).expect(201).id();
  }

  public String bulk(String name, int quantity, int bufferHours, String rate, String deposit) {
    Map<String, Object> body = item(name, "BULK", rate, deposit, bufferHours);
    body.put("totalQuantity", quantity);
    return owner.post("/api/v1/items", body).expect(201).id();
  }

  private static Map<String, Object> item(
      String name, String kind, String rate, String deposit, int bufferHours) {
    return new HashMap<>(
        Map.of(
            "name", name,
            "kind", kind,
            "dailyRate", rate,
            "deposit", deposit,
            "bufferHours", bufferHours));
  }

  public String customer(String name, String phone) {
    return owner.post("/api/v1/customers", Map.of("name", name, "phone", phone)).expect(201).id();
  }

  public static Map<String, Object> line(String itemId, int quantity) {
    return Map.of("itemId", itemId, "quantity", quantity);
  }

  /** The body of a booking or quote for a new customer. */
  @SafeVarargs
  public static Map<String, Object> order(
      Instant start, Instant end, Map<String, Object>... lines) {
    Map<String, Object> body = new HashMap<>();
    body.put("newCustomer", Map.of("name", "Test Customer", "phone", "9800000099"));
    body.put("startAt", start.toString());
    body.put("endAt", end.toString());
    body.put("lines", new ArrayList<>(List.of(lines)));
    return body;
  }

  @SafeVarargs
  public final Response hold(Instant start, Instant end, Map<String, Object>... lines) {
    return owner.post("/api/v1/bookings", order(start, end, lines));
  }

  @SafeVarargs
  public final Response quote(Instant start, Instant end, Map<String, Object>... lines) {
    return owner.post("/api/v1/quotes", order(start, end, lines));
  }

  public Response booking(String bookingId) {
    return owner.get("/api/v1/bookings/" + bookingId).expect(200);
  }

  public Response act(String bookingId, String action, Object body) {
    return owner.post("/api/v1/bookings/" + bookingId + "/" + action, body);
  }

  /** Confirms a hold and pays the advance that is due. */
  public Response confirm(String bookingId) {
    String due = booking(bookingId).text("advanceDue");
    Map<String, Object> advance = new HashMap<>(Map.of("amount", due));
    if (!"0.00".equals(due)) {
      advance.put("method", "UPI");
    }
    return act(bookingId, "confirm", Map.of("advance", advance)).expect(200);
  }

  public Response pay(String bookingId, String type, String amount) {
    return act(bookingId, "payments", Map.of("type", type, "amount", amount, "method", "CASH"));
  }

  /** Takes the deposit and hands the items over. */
  public Response handOver(String bookingId) {
    String deposit = booking(bookingId).text("depositTotal");
    if (!"0.00".equals(deposit)) {
      pay(bookingId, "DEPOSIT_IN", deposit).expect(201);
    }
    return act(bookingId, "handover", Map.of());
  }

  public Response giveBack(String bookingId, Instant returnedAt) {
    return act(bookingId, "return", Map.of("returnedAt", returnedAt.toString()));
  }
}
