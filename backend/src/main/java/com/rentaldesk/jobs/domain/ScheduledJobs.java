package com.rentaldesk.jobs.domain;

import com.rentaldesk.booking.domain.ReservationMaintenance;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.demo.domain.DemoResetService;
import com.rentaldesk.jobs.infra.CleanupQueries;
import com.rentaldesk.ledger.domain.PhotoStore;
import com.rentaldesk.tenant.domain.Actor;
import com.rentaldesk.tenant.domain.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Regular work. The host may stop the application between two runs, so everything also runs once at
 * startup, and no rule of the application depends on a job being on time.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty("rental-desk.jobs.enabled")
public class ScheduledJobs {

  private static final Duration UNUSED_PHOTOS = Duration.ofHours(24);

  private final ReservationMaintenance maintenance;
  private final CleanupQueries cleanup;
  private final PhotoStore photos;
  private final DemoResetService demo;
  private final TimeSource time;

  @EventListener(ApplicationReadyEvent.class)
  void runAtStartup() {
    attempt("expiry", this::expire);
    attempt("overdue", this::lengthenOverdue);
    attempt("cleanup", this::cleanUp);
    attempt("demo reset", demo::resetIfDue);
  }

  @Scheduled(initialDelay = 60, fixedDelay = 60, timeUnit = TimeUnit.SECONDS)
  void expire() {
    report("expired", maintenance.expireDue());
  }

  @Scheduled(initialDelay = 5, fixedDelay = 5, timeUnit = TimeUnit.MINUTES)
  void lengthenOverdue() {
    report("overdue", maintenance.lengthenOverdue());
  }

  @Scheduled(initialDelay = 1, fixedDelay = 1, timeUnit = TimeUnit.HOURS)
  void cleanUp() {
    Instant now = time.now();
    int deleted = cleanup.deleteOldRows(now);
    Instant limit = now.minus(UNUSED_PHOTOS);
    for (var shop : cleanup.shopsWithUnattachedPhotos(limit)) {
      deleted += TenantContext.call(shop, Actor.SYSTEM, () -> photos.deleteUnattachedBefore(limit));
    }
    report("deleted", deleted);
  }

  @Scheduled(cron = "${rental-desk.demo.reset-cron}", zone = "UTC")
  void resetDemo() {
    demo.resetIfDue();
  }

  private static void report(String result, int count) {
    if (count > 0) {
      log.info("Job finished, {}: {}", result, count);
    }
  }

  /** A failed job at startup must not stop the application; the schedule runs it again. */
  private static void attempt(String name, Runnable job) {
    try {
      job.run();
    } catch (RuntimeException e) {
      log.error("Job {} failed at startup", name, e);
    }
  }
}
