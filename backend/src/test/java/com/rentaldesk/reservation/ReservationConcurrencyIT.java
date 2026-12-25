package com.rentaldesk.reservation;

import static com.rentaldesk.support.TestShop.line;
import static com.rentaldesk.support.TestShop.order;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rentaldesk.booking.domain.ReservationMaintenance;
import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.support.Api.Response;
import com.rentaldesk.support.IntegrationTest;
import com.rentaldesk.support.Parallel;
import com.rentaldesk.support.TestShop;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Proves that no double booking is possible. The requests go through the real server and real
 * parallel transactions, and the database is checked afterwards.
 */
class ReservationConcurrencyIT extends IntegrationTest {

  private static final int PARALLEL = 20;

  @Autowired private ReservationMaintenance maintenance;
  @Autowired private TransactionTemplate transaction;

  @AfterEach
  void nothingOverlaps() {
    assertNoOverlaps();
  }

  @RepeatedTest(10)
  void twentyRequestsForOneUnitGiveOneBooking() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 1, 4);
    List<Callable<Response>> tasks = new ArrayList<>();
    for (int i = 0; i < PARALLEL; i++) {
      // Different periods that all contain the night of the 15th.
      Instant start = jan(15, 10).minus(Duration.ofHours(i));
      Instant end = jan(16, 10).plus(Duration.ofHours(i % 7));
      tasks.add(() -> shop.hold(start, end, line(item, 1)));
    }

    List<Response> responses = Parallel.run(tasks);

    assertThat(responses).filteredOn(response -> response.status() == 201).hasSize(1);
    assertThat(responses)
        .filteredOn(response -> response.status() != 201)
        .hasSize(PARALLEL - 1)
        .allSatisfy(response -> {
          response.expect(409, "RESERVATION_CONFLICT");
          assertThat(response.at("conflicts/0/periods").size()).isPositive();
        });
    assertThat(activeUnitReservations(shop)).isEqualTo(1);
    assertThat(bookings(shop)).isEqualTo(1);
  }

  @RepeatedTest(5)
  void parallelRequestsFillAllUnitsAndNotMore() {
    TestShop shop = newShop();
    String item = shop.unique("Speaker", 3, 0);
    List<Response> responses =
        Parallel.run(times(10, () -> shop.hold(jan(10, 10), jan(12, 18), line(item, 1))));

    assertThat(responses).filteredOn(response -> response.status() == 201).hasSize(3);
    assertThat(responses).filteredOn(response -> response.status() == 409).hasSize(7);
    assertThat(activeUnitReservations(shop)).isEqualTo(3);
  }

  @RepeatedTest(5)
  void sixAndSixOfTenDoNotFitTogether() {
    TestShop shop = newShop();
    String chairs = shop.bulk("Chair", 10, 0, "15.00", "0.00");
    List<Response> responses =
        Parallel.run(times(2, () -> shop.hold(jan(10, 10), jan(12, 18), line(chairs, 6))));

    assertThat(responses).extracting(Response::status).containsExactlyInAnyOrder(201, 409);
    assertThat(peakReserved(chairs)).isEqualTo(6);
  }

  @RepeatedTest(5)
  void sixAndFourOfTenBothFit() {
    TestShop shop = newShop();
    String chairs = shop.bulk("Chair", 10, 0, "15.00", "0.00");
    List<Response> responses =
        Parallel.run(
            List.of(
                () -> shop.hold(jan(10, 10), jan(12, 18), line(chairs, 6)),
                () -> shop.hold(jan(11, 10), jan(13, 18), line(chairs, 4))));

    assertThat(responses).extracting(Response::status).containsExactly(201, 201);
    assertThat(peakReserved(chairs)).isEqualTo(10);
  }

  @RepeatedTest(5)
  void manySmallRequestsNeverExceedTheStock() {
    TestShop shop = newShop();
    String chairs = shop.bulk("Chair", 10, 2, "15.00", "0.00");
    List<Callable<Response>> tasks = new ArrayList<>();
    for (int i = 0; i < PARALLEL; i++) {
      int day = 10 + i % 3;
      tasks.add(() -> shop.hold(jan(day, 10), jan(day + 2, 18), line(chairs, 3)));
    }

    List<Response> responses = Parallel.run(tasks);

    assertThat(responses).extracting(Response::status).containsOnly(201, 409);
    assertThat(peakReserved(chairs)).isLessThanOrEqualTo(10);
  }

  @RepeatedTest(5)
  void oppositeItemOrderDoesNotDeadlock() {
    TestShop shop = newShop();
    String first = shop.unique("First", 10, 0);
    String second = shop.bulk("Second", 100, 0, "1.00", "0.00");
    List<Callable<Response>> tasks = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      boolean reversed = i % 2 == 0;
      tasks.add(() ->
          reversed
              ? shop.hold(jan(10, 10), jan(12, 18), line(second, 5), line(first, 1))
              : shop.hold(jan(10, 10), jan(12, 18), line(first, 1), line(second, 5)));
    }

    assertThat(Parallel.run(tasks)).extracting(Response::status).containsOnly(201);
    assertThat(peakReserved(second)).isEqualTo(50);
  }

  @RepeatedTest(5)
  void theSameKeyInParallelCreatesOneBooking() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 5, 0);
    Map<String, Object> body = order(jan(10, 10), jan(12, 18), line(item, 1));
    String key = UUID.randomUUID().toString();
    List<Response> responses =
        Parallel.run(times(8, () -> shop.owner.post("/api/v1/bookings", body, key)));

    assertThat(responses).extracting(Response::status).containsOnly(201);
    assertThat(responses).extracting(response -> response.body().toString()).hasSize(8);
    assertThat(responses.stream().map(response -> response.body().toString()).distinct())
        .hasSize(1);
    assertThat(responses)
        .filteredOn(response -> "true".equals(response.header("Idempotent-Replayed")))
        .hasSize(7);
    assertThat(bookings(shop)).isEqualTo(1);
    assertThat(activeUnitReservations(shop)).isEqualTo(1);
  }

  @RepeatedTest(5)
  void parallelAcceptsOfTwoQuotesGiveOneHold() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 1, 0);
    String first = shop.quote(jan(10, 10), jan(12, 18), line(item, 1)).expect(201).id();
    String second = shop.quote(jan(11, 10), jan(13, 18), line(item, 1)).expect(201).id();
    List<Response> responses =
        Parallel.run(
            List.of(
                () -> shop.owner.post("/api/v1/quotes/" + first + "/accept", null),
                () -> shop.owner.post("/api/v1/quotes/" + second + "/accept", null)));

    assertThat(responses).extracting(Response::status).containsExactlyInAnyOrder(200, 409);
    assertThat(activeUnitReservations(shop)).isEqualTo(1);
  }

  @RepeatedTest(5)
  void confirmationAndExpiryEndInOneState() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 1, 0);
    String id = shop.hold(jan(20, 10), jan(21, 18), line(item, 1)).expect(201).id();
    Instant deadline = Instant.parse(shop.booking(id).text("holdExpiresAt"));
    clock.set(deadline.minusSeconds(10));
    shop.signIn();
    clock.set(deadline.minusMillis(30));

    List<Response> responses =
        Parallel.run(
            List.of(
                () ->
                    shop.act(
                        id,
                        "confirm",
                        Map.of("advance", Map.of("amount", "400.00", "method", "UPI"))),
                () -> {
                  Thread.sleep(30);
                  maintenance.expireDue();
                  return null;
                }));

    String status = shop.booking(id).text("status");
    if (responses.getFirst().status() == 200) {
      assertThat(status).isEqualTo("CONFIRMED");
      assertThat(activeUnitReservations(shop)).isEqualTo(1);
    } else {
      responses.getFirst().expect(409);
      maintenance.expireDue();
      assertThat(shop.booking(id).text("status")).isEqualTo("EXPIRED");
      assertThat(activeUnitReservations(shop)).isZero();
    }
  }

  @RepeatedTest(3)
  void parallelPaymentsNeverExceedWhatIsDue() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 1, 0);
    String id = shop.hold(jan(10, 10), jan(10, 18), line(item, 1)).expect(201).id();
    shop.confirm(id);
    List<Response> responses = Parallel.run(times(6, () -> shop.pay(id, "BALANCE", "400.00")));

    // 800.00 rent minus 200.00 advance leaves 600.00, so only one payment of 400.00 fits.
    assertThat(responses).filteredOn(response -> response.status() == 201).hasSize(1);
    assertThat(responses).filteredOn(response -> response.status() == 422).hasSize(5);
    assertThat(shop.booking(id).text("settlement/outstanding")).isEqualTo("200.00");
  }

  @Test
  void theDatabaseItselfRefusesAnOverlap() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 1, 0);
    shop.hold(jan(10, 10), jan(12, 18), line(item, 1)).expect(201);

    assertThatThrownBy(() ->
            jdbc.sql(
                    """
                    INSERT INTO unit_reservation
                        (id, tenant_id, unit_id, booking_id, booking_line_id, period)
                    SELECT gen_random_uuid(), tenant_id, unit_id, booking_id, booking_line_id,
                        tstzrange(upper(period) - interval '1 second',
                            upper(period) + interval '1 day', '[)')
                    FROM unit_reservation WHERE tenant_id = :shop
                    """)
                .param("shop", shop.id)
                .update())
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("ex_unit_reservation_no_overlap");
  }

  /** A writer that ignores the item lock is stopped by the constraint, and the API explains it. */
  @RepeatedTest(3)
  void aReservationThatBypassesTheLockIsReportedAsConflict() throws Exception {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 1, 0);
    shop.hold(jan(10, 10), jan(12, 18), line(item, 1)).expect(201);
    try (ExecutorService thread = Executors.newSingleThreadExecutor()) {
      Future<Response> request =
          transaction.execute(status -> {
            jdbc.sql(
                    """
                    INSERT INTO unit_reservation
                        (id, tenant_id, unit_id, booking_id, booking_line_id, period)
                    SELECT gen_random_uuid(), tenant_id, unit_id, booking_id, booking_line_id,
                        tstzrange(:from, :to, '[)')
                    FROM unit_reservation WHERE tenant_id = :shop
                    """)
                .param("shop", shop.id)
                .param("from", Sql.time(jan(20, 10)))
                .param("to", Sql.time(jan(22, 18)))
                .update();
            Future<Response> waiting =
                thread.submit(() -> shop.hold(jan(21, 10), jan(23, 18), line(item, 1)));
            waitUntilARequestIsBlocked();
            return waiting;
          });

      Response response = request.get().expect(409, "RESERVATION_CONFLICT");
      assertThat(response.at("conflicts").size()).isEqualTo(1);
      assertThat(activeUnitReservations(shop)).isEqualTo(2);
    }
  }

  private void waitUntilARequestIsBlocked() {
    Awaitility.await()
        .atMost(Duration.ofSeconds(4))
        .until(() ->
            jdbc.sql("SELECT count(*) FROM pg_locks WHERE NOT granted")
                    .query(Integer.class)
                    .single()
                > 0);
  }

  private int activeUnitReservations(TestShop shop) {
    return jdbc.sql("SELECT count(*) FROM unit_reservation WHERE tenant_id = :shop AND active")
        .param("shop", shop.id)
        .query(Integer.class)
        .single();
  }

  private int bookings(TestShop shop) {
    return jdbc.sql("SELECT count(*) FROM booking WHERE tenant_id = :shop")
        .param("shop", shop.id)
        .query(Integer.class)
        .single();
  }

  private static List<Callable<Response>> times(int count, Callable<Response> task) {
    return Collections.nCopies(count, task);
  }
}
