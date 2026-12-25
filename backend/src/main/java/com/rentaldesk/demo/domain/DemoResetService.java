package com.rentaldesk.demo.domain;

import com.rentaldesk.common.domain.AppProperties;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.demo.infra.DemoRepository;
import com.rentaldesk.tenant.domain.Currency;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Creates the demo shop and restores its content regularly, in one transaction. */
@Slf4j
@Service
@RequiredArgsConstructor
public class DemoResetService {

  /** The schedule is not exact to the second, so a reset may come a minute early. */
  private static final Duration MIN_AGE =
      Duration.ofHours(DemoShop.RESET_HOURS).minus(Duration.ofMinutes(1));

  private final AppProperties properties;
  private final DemoRepository rows;
  private final DemoSeeder seeder;
  private final TimeSource time;
  private final PlatformTransactionManager transactions;

  /** Does nothing when demo mode is off, the last reset is recent, or another instance is at it. */
  public void resetIfDue() {
    if (!properties.demo().enabled()) {
      return;
    }
    boolean reset =
        Boolean.TRUE.equals(
            new TransactionTemplate(transactions).execute(status -> resetIn(time.now())));
    if (reset) {
      log.info("The demo shop was reset");
    }
  }

  private boolean resetIn(Instant now) {
    if (!rows.tryLock()) {
      return false;
    }
    rows.createShopIfMissing(shopRow(now));
    Instant last = rows.lockShopAndGetLastReset();
    if (last != null && last.isAfter(now.minus(MIN_AGE))) {
      return false;
    }
    rows.deleteContent();
    Map<String, Object> shop = shopRow(now);
    shop.put("demo_reset_at", now);
    rows.upsert("tenant", shop);
    seeder.users(now);
    seeder.content(now);
    return true;
  }

  private static Map<String, Object> shopRow(Instant now) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("id", DemoShop.TENANT_ID);
    row.put("slug", DemoShop.SLUG);
    row.put("name", DemoSeeder.SETTINGS.name());
    row.put("timezone", DemoSeeder.ZONE.getId());
    row.put("currency", Currency.INR);
    row.put("description", DemoSeeder.SETTINGS.description());
    row.put("contact_phone", DemoSeeder.SETTINGS.contactPhone());
    row.put("contact_email", DemoSeeder.SETTINGS.contactEmail());
    row.put("pickup_time", DemoSeeder.SETTINGS.pickupTime());
    row.put("return_time", DemoSeeder.SETTINGS.returnTime());
    row.put("hold_hours", DemoSeeder.SETTINGS.holdHours());
    row.put("quote_valid_days", DemoSeeder.SETTINGS.quoteValidDays());
    row.put("advance_percent", DemoSeeder.SETTINGS.advancePercent());
    row.put("late_fee_type", DemoSeeder.SETTINGS.lateFee().type());
    row.put("late_fee_value", DemoSeeder.SETTINGS.lateFee().value());
    row.put("late_grace_minutes", DemoSeeder.SETTINGS.lateFee().graceMinutes());
    row.put("is_demo", true);
    row.put("created_at", now);
    row.put("updated_at", now);
    return row;
  }
}
