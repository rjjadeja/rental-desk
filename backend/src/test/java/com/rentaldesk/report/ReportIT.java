package com.rentaldesk.report;

import static com.rentaldesk.support.TestShop.line;
import static org.assertj.core.api.Assertions.assertThat;

import com.rentaldesk.support.Api.Response;
import com.rentaldesk.support.IntegrationTest;
import com.rentaldesk.support.TestShop;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ReportIT extends IntegrationTest {

  @Test
  void upcomingListsHandoversAndReturnsInOrder() {
    TestShop shop = newShop();
    String chair = shop.bulk("Chair", 100, 0, "15.00", "0.00");
    String out = shop.hold(jan(5, 10), jan(7, 18), line(chair, 1)).expect(201).id();
    String missed = shop.hold(jan(5, 11), jan(9, 18), line(chair, 1)).expect(201).id();
    String soon = shop.hold(jan(8, 10), jan(9, 18), line(chair, 1)).expect(201).id();
    String far = shop.hold(jan(25, 10), jan(26, 18), line(chair, 1)).expect(201).id();
    shop.hold(jan(8, 10), jan(9, 18), line(chair, 1)).expect(201);
    for (String id : List.of(out, missed, soon, far)) {
      shop.confirm(id);
    }
    clock.set(jan(5, 12));
    shop.signIn();
    shop.act(out, "handover", Map.of()).expect(200);

    Response week = shop.owner.get("/api/v1/reports/upcoming").expect(200);
    assertThat(ids(week)).containsExactly(missed, out, soon);
    assertThat(week.at("items/0/late").asBoolean()).isTrue();
    assertThat(week.text("items/1/type")).isEqualTo("RETURN");
    assertThat(ids(shop.owner.get("/api/v1/reports/upcoming?days=30&type=HANDOVER")))
        .containsExactly(missed, soon, far);
    assertThat(ids(shop.owner.get("/api/v1/reports/upcoming?size=1&page=1"))).containsExactly(out);
    shop.owner.get("/api/v1/reports/upcoming?days=31").expect(400, "VALIDATION_FAILED");
  }

  @Test
  void overdueShowsTheFeeAndTheNextBookings() {
    TestShop shop = newShop();
    String camera = shop.unique("Camera", 1, 0);
    String late = shop.hold(jan(5, 10), jan(6, 18), line(camera, 1)).expect(201).id();
    String next = shop.hold(jan(9, 10), jan(10, 18), line(camera, 1)).expect(201).id();
    shop.confirm(late);
    shop.confirm(next);
    clock.set(jan(5, 10));
    shop.signIn();
    shop.handOver(late).expect(200);
    assertThat(shop.owner.get("/api/v1/reports/overdue").at("totalItems").asInt()).isZero();

    clock.set(jan(8, 9));
    shop.signIn();
    Response report = shop.owner.get("/api/v1/reports/overdue").expect(200);

    assertThat(report.at("totalItems").asInt()).isEqualTo(1);
    assertThat(report.text("items/0/booking/id")).isEqualTo(late);
    assertThat(report.at("items/0/booking/overdue").asBoolean()).isTrue();
    assertThat(report.at("items/0/lateDays").asInt()).isEqualTo(2);
    assertThat(report.text("items/0/estimatedLateFee")).isEqualTo("1600.00");
    assertThat(report.text("items/0/affectedBookings/0/id")).isEqualTo(next);
  }

  /** A shop at UTC+13 or more sees the entries of the last evening of a month in the next month. */
  @Test
  void revenueFollowsTheLedgerInTheTimezoneOfTheShop() {
    TestShop shop = newShop("Pacific/Kiritimati");
    String chair = shop.bulk("Chair", 100, 0, "100.00", "50.00");
    // 31 January 12:30 in UTC is 1 February 02:30 in the shop.
    clock.set(Instant.parse("2027-01-31T08:00:00Z"));
    shop.signIn();
    Instant start = clock.instant().plusSeconds(60);
    String id = shop.hold(start, start.plusSeconds(3600), line(chair, 10)).expect(201).id();
    shop.confirm(id);
    shop.pay(id, "DEPOSIT_IN", "500.00").expect(201);
    clock.set(Instant.parse("2027-01-31T08:05:00Z"));
    shop.act(id, "handover", Map.of()).expect(200);
    clock.set(Instant.parse("2027-01-31T12:30:00Z"));
    shop.signIn();
    Response returned = shop.act(id, "return", Map.of()).expect(200);
    String lateFee = returned.text("settlement/lateFee");
    assertThat(lateFee).isEqualTo("1000.00");
    shop.pay(id, "BALANCE", "1400.00").expect(201);
    Response closed = shop.act(id, "close", Map.of("refundMethod", "UPI")).expect(200);
    String applied = closed.text("settlement/depositApplied");

    Response report = shop.owner.get("/api/v1/reports/revenue?from=2027-01&to=2027-03").expect(200);

    assertThat(report.at("months").size()).isEqualTo(3);
    JsonNode january = report.at("months/0");
    JsonNode february = report.at("months/1");
    assertThat(january.path("rentalReceived").asString()).isEqualTo("250.00");
    assertThat(january.path("bookingsClosed").asInt()).isZero();
    assertThat(february.path("month").asString()).isEqualTo("2027-02");
    assertThat(february.path("rentalReceived").asString()).isEqualTo("1400.00");
    assertThat(february.path("depositRetained").asString()).isEqualTo(applied);
    assertThat(february.path("lateFeesCharged").asString()).isEqualTo(lateFee);
    assertThat(report.text("months/2/total")).isEqualTo("0.00");
    assertThat(report.text("totals/total")).isEqualTo("2000.00");
    assertThat(shop.owner.get("/api/v1/reports/revenue").at("months").size()).isEqualTo(6);
    shop.owner.get("/api/v1/reports/revenue?from=2027-03&to=2027-01").expect(422, "INVALID_PERIOD");
    shop.owner.get("/api/v1/reports/revenue?from=2024-01&to=2027-01").expect(422, "INVALID_PERIOD");
    shop.owner.get("/api/v1/reports/revenue?from=2027-13").expect(400, "VALIDATION_FAILED");
  }

  @Test
  void utilisationIsBetweenZeroAndHundred() {
    TestShop shop = newShop();
    String camera = shop.unique("Camera", 2, 12);
    shop.bulk("Chair", 10, 0, "15.00", "0.00");
    String id = shop.hold(jan(6, 0), jan(8, 0), line(camera, 1)).expect(201).id();
    assertThat(utilisation(shop, "?from=2027-01-06&to=2027-01-07", 0)).isZero();
    shop.confirm(id);

    assertThat(utilisation(shop, "?from=2027-01-06&to=2027-01-07", 0)).isEqualTo(50.0);
    assertThat(utilisation(shop, "?from=2027-01-07&to=2027-01-08", 0)).isEqualTo(25.0);
    assertThat(utilisation(shop, "?from=2027-01-07&to=2027-01-08", 1)).isZero();
    Response report =
        shop.owner.get("/api/v1/reports/utilisation?from=2027-01-07&to=2027-01-08").expect(200);
    assertThat(report.at("items/0/bookedHours").asDouble()).isEqualTo(24.0);
    assertThat(report.at("items/0/capacityHours").asDouble()).isEqualTo(96.0);
    shop.owner
        .get("/api/v1/reports/utilisation?from=2027-01-07&to=2027-01-06")
        .expect(422, "INVALID_PERIOD");
    shop.owner.get("/api/v1/reports/utilisation").expect(200);
  }

  private static double utilisation(TestShop shop, String query, int index) {
    return shop.owner
        .get("/api/v1/reports/utilisation" + query)
        .expect(200)
        .at("items/" + index + "/utilisationPercent")
        .asDouble();
  }

  private static List<String> ids(Response report) {
    return report
        .at("items")
        .valueStream()
        .map(entry -> entry.path("booking").path("id").asString())
        .toList();
  }
}
