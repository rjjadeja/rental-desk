package com.rentaldesk.catalogue;

import static com.rentaldesk.support.TestShop.line;
import static org.assertj.core.api.Assertions.assertThat;

import com.rentaldesk.support.Api.Response;
import com.rentaldesk.support.IntegrationTest;
import com.rentaldesk.support.TestShop;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Items, units and customers. */
class CatalogueIT extends IntegrationTest {

  private static Map<String, Object> update(String name, Integer quantity, int version) {
    Map<String, Object> body =
        new HashMap<>(
            Map.of(
                "name",
                name,
                "dailyRate",
                "20.00",
                "deposit",
                "5.00",
                "bufferHours",
                1,
                "active",
                true,
                "version",
                version));
    if (quantity != null) {
      body.put("totalQuantity", quantity);
    }
    return body;
  }

  @Test
  void itemsAreCreatedEditedAndDeactivated() {
    TestShop shop = newShop();
    String chair = shop.bulk("Chair", 10, 0, "15.00", "0.00");
    String path = "/api/v1/items/" + chair;

    Response edited = shop.owner.put(path, update("Banquet Chair", 12, 0)).expect(200);
    assertThat(edited.text("dailyRate")).isEqualTo("20.00");
    assertThat(edited.at("totalQuantity").asInt()).isEqualTo(12);
    Response stale = shop.owner.put(path, update("Other", 12, 0)).expect(409, "STALE_VERSION");
    assertThat(stale.at("currentVersion").asInt()).isEqualTo(edited.at("version").asInt());
    int version = edited.at("version").asInt();
    shop.owner.put(path, update("Chair", null, version)).expect(422, "ITEM_KIND_MISMATCH");
    shop.unique("Camera", 0, 0);
    shop.owner.put(path, update("camera", 12, version)).expect(409, "ITEM_NAME_TAKEN");

    shop.owner.delete(path).expect(204);
    shop.owner.delete(path).expect(204);
    assertThat(shop.owner.get(path).expect(200).at("active").asBoolean()).isFalse();
    assertThat(shop.owner.get("/api/v1/items").at("totalItems").asInt()).isEqualTo(1);
    assertThat(shop.owner.get("/api/v1/items?active=false").at("totalItems").asInt()).isEqualTo(1);
    shop.hold(jan(10, 10), jan(12, 18), line(chair, 1)).expect(409, "ITEM_INACTIVE");
  }

  @Test
  void reservationsProtectTheStock() {
    TestShop shop = newShop();
    String chair = shop.bulk("Chair", 10, 0, "15.00", "0.00");
    String camera = shop.unique("Camera", 1, 0);
    shop.hold(jan(10, 10), jan(12, 18), line(chair, 6), line(camera, 1)).expect(201);

    Response below =
        shop.owner
            .put("/api/v1/items/" + chair, update("Chair", 5, 0))
            .expect(409, "QUANTITY_BELOW_RESERVED");
    assertThat(below.at("reservedPeak").asInt()).isEqualTo(6);
    shop.owner.put("/api/v1/items/" + chair, update("Chair", 6, 0)).expect(200);
    Response active =
        shop.owner.delete("/api/v1/items/" + camera).expect(409, "HAS_ACTIVE_RESERVATIONS");
    assertThat(active.at("bookings").size()).isEqualTo(1);
    String unit = shop.owner.get("/api/v1/items/" + camera + "/units").text("items/0/id");
    shop.owner
        .delete("/api/v1/items/" + camera + "/units/" + unit)
        .expect(409, "HAS_ACTIVE_RESERVATIONS");

    clock.advance(Duration.ofHours(25));
    shop.signIn();
    String unused = shop.unique("Lens", 1, 0);
    shop.owner.delete("/api/v1/items/" + unused).expect(204);
  }

  @Test
  void unitsBelongToUniqueItems() {
    TestShop shop = newShop();
    String chair = shop.bulk("Chair", 10, 0, "15.00", "0.00");
    String camera = shop.unique("Camera", 0, 0);
    shop.owner
        .post("/api/v1/items/" + chair + "/units", Map.of("tag", "A"))
        .expect(422, "ITEM_KIND_MISMATCH");
    String unit = shop.unit(camera, "A");
    String path = "/api/v1/items/" + camera + "/units";
    shop.owner.post(path, Map.of("tag", "A")).expect(409, "UNIT_TAG_TAKEN");
    assertThat(stock(shop, camera)).isEqualTo(1);

    shop.owner
        .put(path + "/" + unit, Map.of("tag", "A2", "condition", "NEEDS_REPAIR", "active", true))
        .expect(200);
    assertThat(stock(shop, camera)).isZero();
    shop.owner
        .put(path + "/" + unit, Map.of("tag", "A2", "condition", "WORN", "active", true))
        .expect(200);
    assertThat(stock(shop, camera)).isEqualTo(1);
    shop.owner.delete(path + "/" + unit).expect(204);
    assertThat(stock(shop, camera)).isZero();
    assertThat(shop.owner.get(path + "?active=true").at("totalItems").asInt()).isZero();
  }

  private static int stock(TestShop shop, String item) {
    return shop.owner.get("/api/v1/items/" + item).at("totalQuantity").asInt();
  }

  @Test
  void refusesInvalidItems() {
    TestShop shop = newShop();
    for (Map<String, Object> change :
        List.<Map<String, Object>>of(
            Map.of("name", " "),
            Map.of("name", "x".repeat(121)),
            Map.of("description", "x".repeat(1001)),
            Map.of("dailyRate", "-1.00"),
            Map.of("dailyRate", "1000000.01"),
            Map.of("dailyRate", 15),
            Map.of("bufferHours", 721),
            Map.of("kind", "OTHER"))) {
      Map<String, Object> body =
          new HashMap<>(
              Map.of(
                  "name", "Chair",
                  "kind", "BULK",
                  "dailyRate", "15.00",
                  "deposit", "0.00",
                  "bufferHours", 0,
                  "totalQuantity", 5));
      body.putAll(change);
      assertThat(shop.owner.post("/api/v1/items", body).status()).as("%s", change).isEqualTo(400);
    }
  }

  @Test
  void pagesAreLimitedAndMayBeEmpty() {
    TestShop shop = newShop();
    for (int i = 0; i < 3; i++) {
      shop.bulk("Chair " + i, 1, 0, "1.00", "0.00");
    }
    Response capped = shop.owner.get("/api/v1/items?size=500").expect(200);
    assertThat(capped.at("size").asInt()).isEqualTo(100);
    assertThat(capped.at("items").size()).isEqualTo(3);
    Response beyond = shop.owner.get("/api/v1/items?size=2&page=9").expect(200);
    assertThat(beyond.at("items").isEmpty()).isTrue();
    assertThat(beyond.at("totalItems").asInt()).isEqualTo(3);
    assertThat(beyond.at("totalPages").asInt()).isEqualTo(2);
    shop.owner.get("/api/v1/items?page=-1").expect(400, "VALIDATION_FAILED");
    shop.owner.get("/api/v1/items?size=0").expect(400, "VALIDATION_FAILED");
    shop.owner.get("/api/v1/items?page=abc").expect(400, "VALIDATION_FAILED");
    assertThat(shop.owner.get("/api/v1/items?q=100%25").at("totalItems").asInt()).isZero();
    assertThat(shop.owner.get("/api/v1/items?q=chair%201").at("totalItems").asInt()).isEqualTo(1);
  }

  @Test
  void customersAreFoundByNamePhoneAndEmail() {
    TestShop shop = newShop();
    String id = shop.customer("Priya Rao", "+91 98111 11111");
    shop.customer("Someone Else", "9822222222");
    Response edited =
        shop.owner
            .put(
                "/api/v1/customers/" + id,
                Map.of(
                    "name", "Priya Rao", "phone", "+91 98111 11111", "email", "Priya@Example.com"))
            .expect(200);
    assertThat(edited.text("email")).isEqualTo("priya@example.com");

    for (String text : new String[] {"priya", "98111", "PRIYA@example"}) {
      Response found = shop.owner.get("/api/v1/customers?q=" + text).expect(200);
      assertThat(found.at("totalItems").asInt()).as(text).isEqualTo(1);
      assertThat(found.text("items/0/id")).isEqualTo(id);
    }
    shop.owner
        .post("/api/v1/customers", Map.of("name", "X", "phone", "(((((((("))
        .expect(400, "VALIDATION_FAILED");
    shop.owner
        .post("/api/v1/customers", Map.of("name", "bad \u0000 character"))
        .expect(400, "VALIDATION_FAILED");
  }

  @Test
  void bookingsCanBeFiltered() {
    TestShop shop = newShop();
    String chair = shop.bulk("Chair", 100, 0, "15.00", "0.00");
    String first = shop.hold(jan(10, 10), jan(12, 18), line(chair, 1)).expect(201).id();
    Response second = shop.quote(jan(20, 10), jan(21, 18), line(chair, 1)).expect(201);

    assertThat(ids(shop, "")).containsExactly(second.id(), first);
    assertThat(ids(shop, "?sort=startAt,asc")).containsExactly(first, second.id());
    assertThat(ids(shop, "?status=HOLD&status=CONFIRMED")).containsExactly(first);
    assertThat(ids(shop, "?q=" + second.text("reference").toLowerCase()))
        .containsExactly(second.id());
    assertThat(ids(shop, "?from=2027-01-12&to=2027-01-19")).containsExactly(first);
    assertThat(ids(shop, "?from=2027-01-13&to=2027-01-20")).containsExactly(second.id());
    assertThat(ids(shop, "?customerId=" + second.text("customer/id"))).containsExactly(second.id());
    shop.owner.get("/api/v1/bookings?status=LOST").expect(400, "VALIDATION_FAILED");
    shop.owner.get("/api/v1/bookings/not-an-id").expect(400, "VALIDATION_FAILED");
  }

  private static List<String> ids(TestShop shop, String query) {
    List<String> ids = new ArrayList<>();
    shop.owner
        .get("/api/v1/bookings" + query)
        .expect(200)
        .at("items")
        .forEach(item -> ids.add(item.path("id").asString()));
    return ids;
  }
}
