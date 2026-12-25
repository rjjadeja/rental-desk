package com.rentaldesk.jobs;

import static com.rentaldesk.support.TestShop.line;
import static org.assertj.core.api.Assertions.assertThat;

import com.rentaldesk.booking.domain.ReservationMaintenance;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.demo.domain.DemoResetService;
import com.rentaldesk.jobs.domain.ScheduledJobs;
import com.rentaldesk.jobs.infra.CleanupQueries;
import com.rentaldesk.ledger.domain.PhotoStore;
import com.rentaldesk.support.IntegrationTest;
import com.rentaldesk.support.TestShop;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

class ScheduledJobsIT extends IntegrationTest {

  @Autowired private ReservationMaintenance maintenance;
  @Autowired private CleanupQueries cleanup;
  @Autowired private PhotoStore photos;
  @Autowired private DemoResetService demo;
  @Autowired private TimeSource time;

  @Test
  void theStartupRunExpiresCleansAndSeeds() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 1, 0);
    String hold = shop.hold(jan(20, 10), jan(21, 18), line(item, 1)).expect(201).id();
    byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 0};
    String photo = shop.owner.upload(png).expect(201).id();
    shop.owner.post("/api/v1/enquiries/parse", Map.of("text", "1 camera tomorrow")).expect(200);
    assertThat(rows("enquiry", shop)).isEqualTo(1);
    assertThat(rows("idempotency_record", shop)).isEqualTo(1);

    clock.advance(Duration.ofDays(8));
    runStartupJobs();

    shop.signIn();
    assertThat(shop.booking(hold).text("status")).isEqualTo("EXPIRED");
    shop.owner.get("/api/v1/photos/" + photo).expect(404, "NOT_FOUND");
    for (String table : List.of("enquiry", "idempotency_record", "damage_photo")) {
      assertThat(rows(table, shop)).as(table).isZero();
    }
    assertThat(
            visitor().get("/api/v1/public/shops/demo-rentals").expect(200).at("isDemo").asBoolean())
        .isTrue();
  }

  private void runStartupJobs() {
    ScheduledJobs jobs = new ScheduledJobs(maintenance, cleanup, photos, demo, time);
    ReflectionTestUtils.invokeMethod(jobs, "runAtStartup");
  }

  private int rows(String table, TestShop shop) {
    return jdbc.sql("SELECT count(*) FROM " + table + " WHERE tenant_id = :shop")
        .param("shop", shop.id)
        .query(Integer.class)
        .single();
  }
}
