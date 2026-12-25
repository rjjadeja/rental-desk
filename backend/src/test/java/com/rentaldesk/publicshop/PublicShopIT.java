package com.rentaldesk.publicshop;

import static com.rentaldesk.support.TestShop.line;
import static org.assertj.core.api.Assertions.assertThat;

import com.rentaldesk.support.Api;
import com.rentaldesk.support.Api.Response;
import com.rentaldesk.support.IntegrationTest;
import com.rentaldesk.support.TestShop;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PublicShopIT extends IntegrationTest {

  private static Map<String, Object> request(String item, int quantity) {
    return new HashMap<>(
        Map.of(
            "name", "Visitor Name",
            "phone", "98000-11111",
            "email", "visitor@example.com",
            "startDate", "2027-01-14",
            "endDate", "2027-01-16",
            "lines", List.of(line(item, quantity)),
            "message", "For a school play"));
  }

  private static String path(TestShop shop) {
    return "/api/v1/public/shops/" + shop.slug;
  }

  @Test
  void aVisitorSeesItemsAndFreeQuantities() {
    TestShop shop = newShop();
    String camera = shop.unique("Camera", 2, 4);
    String retired = shop.bulk("Old Chair", 5, 0, "1.00", "0.00");
    shop.owner.delete("/api/v1/items/" + retired).expect(204);
    Response booking = shop.hold(jan(14, 10), jan(15, 18), line(camera, 1)).expect(201);
    Api visitor = visitor();

    Response page = visitor.get(path(shop)).expect(200);
    assertThat(page.text("earliestStartDate")).isEqualTo("2027-01-05");
    Response items = visitor.get(path(shop) + "/items").expect(200);
    assertThat(items.at("totalItems").asInt()).isEqualTo(1);
    Response free =
        visitor
            .get(path(shop) + "/availability?itemId=" + camera + "&from=2027-01-14&to=2027-01-16")
            .expect(200);
    assertThat(free.at("items/0/availableQuantity").asInt()).isEqualTo(1);
    assertThat(free.text("items/0/rentalPerUnit")).isEqualTo("2400.00");

    String everything = page.body().toString() + items.body() + free.body();
    assertThat(everything)
        .doesNotContain(
            "Test Customer",
            "9800000099",
            shop.email,
            "Test Owner",
            booking.id(),
            booking.text("reference"),
            "U-1");

    clock.set(jan(5, 11));
    assertThat(visitor.get(path(shop)).text("earliestStartDate")).isEqualTo("2027-01-06");
    visitor
        .get(path(shop) + "/availability?itemId=" + retired + "&from=2027-01-14&to=2027-01-16")
        .expect(404, "NOT_FOUND");
    visitor
        .get(path(shop) + "/availability?itemId=" + camera + "&from=2027-01-04&to=2027-01-16")
        .expect(422, "START_IN_PAST");
    visitor
        .get(path(shop) + "/availability?itemId=" + camera + "&from=2027-01-16&to=2027-01-14")
        .expect(422, "INVALID_PERIOD");
    visitor
        .get(path(shop) + "/availability?itemId=" + camera + "&from=2027-02-30&to=2027-03-01")
        .expect(400, "VALIDATION_FAILED");
    visitor.get("/api/v1/public/shops/no-such-shop").expect(404, "NOT_FOUND");
    visitor.get("/api/v1/public/shops/BAD!").expect(400, "VALIDATION_FAILED");
  }

  @Test
  void aRequestArrivesAsAQuoteAndReservesNothing() {
    TestShop shop = newShop();
    String camera = shop.unique("Camera", 1, 4);
    String key = UUID.randomUUID().toString();
    Api visitor = visitor();

    Response receipt =
        visitor.post(path(shop) + "/booking-requests", request(camera, 1), key).expect(201);
    Response again =
        visitor.post(path(shop) + "/booking-requests", request(camera, 1), key).expect(201);

    assertThat(again.header("Idempotent-Replayed")).isEqualTo("true");
    assertThat(receipt.text("estimatedTotal")).isEqualTo("2400.00");
    assertThat(receipt.at("rentalDays").asInt()).isEqualTo(3);
    Response list = shop.owner.get("/api/v1/bookings").expect(200);
    assertThat(list.at("totalItems").asInt()).isEqualTo(1);
    Response quote = shop.booking(list.text("items/0/id"));
    assertThat(quote.text("reference")).isEqualTo(receipt.text("reference"));
    assertThat(quote.text("status")).isEqualTo("QUOTE");
    assertThat(quote.text("source")).isEqualTo("PUBLIC");
    assertThat(quote.text("quote/sourceText")).isEqualTo("For a school play");
    assertThat(
            shop.owner.get("/api/v1/bookings/" + quote.id() + "/history").text("items/0/actorType"))
        .isEqualTo("PUBLIC");
    shop.hold(jan(14, 10), jan(16, 18), line(camera, 1)).expect(201);

    Response taken =
        visitor
            .post(path(shop) + "/booking-requests", request(camera, 1))
            .expect(409, "RESERVATION_CONFLICT");
    assertThat(taken.at("conflicts/0/unitId").isNull()).isTrue();
    assertThat(taken.body().toString()).doesNotContain("Test Customer", "RD-", "U-1");
  }

  @Test
  void aKnownPhoneNumberIsLinkedWithoutChangingOrRevealingTheCustomer() {
    TestShop shop = newShop();
    String camera = shop.unique("Camera", 2, 4);
    String known = shop.customer("Known Customer", "+91 98000 11111");

    Response receipt =
        visitor().post(path(shop) + "/booking-requests", request(camera, 1)).expect(201);

    assertThat(receipt.body().toString()).doesNotContain("Known");
    String id = shop.owner.get("/api/v1/bookings").text("items/0/id");
    Response quote = shop.booking(id);
    assertThat(quote.text("customer/id")).isEqualTo(known);
    assertThat(quote.text("notes")).isEqualTo("Requested by: Visitor Name");
    Response customer = shop.owner.get("/api/v1/customers/" + known).expect(200);
    assertThat(customer.text("name")).isEqualTo("Known Customer");
    assertThat(customer.at("email").isNull()).isTrue();
  }

  @Test
  void aRobotGetsAReceiptButNothingIsStored() {
    TestShop shop = newShop();
    String camera = shop.unique("Camera", 1, 4);
    Map<String, Object> body = request(camera, 1);
    body.put("website", "https://spam.example");

    Response receipt = visitor().post(path(shop) + "/booking-requests", body).expect(201);

    assertThat(receipt.text("reference")).startsWith("RD-");
    assertThat(shop.owner.get("/api/v1/bookings").at("totalItems").asInt()).isZero();
    assertThat(shop.owner.get("/api/v1/customers").at("totalItems").asInt()).isZero();
    assertThat(
            jdbc.sql("SELECT count(*) FROM idempotency_record WHERE tenant_id = :shop")
                .param("shop", shop.id)
                .query(Integer.class)
                .single())
        .isZero();
  }

  @Test
  void refusesInvalidRequests() {
    TestShop shop = newShop();
    String camera = shop.unique("Camera", 1, 4);
    Map<String, Object> noPhone = request(camera, 1);
    noPhone.put("phone", "(((((((((");
    Map<String, Object> past = request(camera, 1);
    past.put("startDate", "2027-01-04");
    Map<String, Object> unknown = request(UUID.randomUUID().toString(), 1);
    Api visitor = visitor();
    String path = path(shop) + "/booking-requests";
    visitor.post(path, noPhone).expect(400, "VALIDATION_FAILED");
    visitor.post(path, past).expect(422, "START_IN_PAST");
    visitor.post(path, unknown).expect(422, "UNKNOWN_REFERENCE");
    visitor.post(path, request(camera, 2)).expect(422, "QUANTITY_EXCEEDS_STOCK");
  }

  @Test
  void publicCallsAreLimitedPerClient() {
    TestShop shop = newShop();
    Api visitor = visitor();
    String path = path(shop) + "/booking-requests";
    Map<String, Object> empty = Map.of();
    for (int i = 0; i < 5; i++) {
      visitor.post(path, empty).expect(400);
    }
    Response limited = visitor.post(path, empty).expect(429, "RATE_LIMITED");
    assertThat(Integer.parseInt(limited.header("Retry-After"))).isBetween(1, 720);
    visitor().post(path, empty).expect(400);

    for (int i = 0; i < 60; i++) {
      visitor.get("/api/v1/public/config").expect(200);
    }
    visitor.get("/api/v1/public/config").expect(429, "RATE_LIMITED");
    visitor().get("/api/v1/public/config").expect(200);
  }
}
