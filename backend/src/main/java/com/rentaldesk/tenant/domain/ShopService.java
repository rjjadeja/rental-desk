package com.rentaldesk.tenant.domain;

import com.rentaldesk.common.domain.AuditAction;
import com.rentaldesk.common.domain.AuditService;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.common.infra.TransactionRetry;
import com.rentaldesk.tenant.infra.TenantRepository;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ShopService {

  private static final Set<String> RESERVED_SLUGS =
      Set.of(
          "admin", "api", "app", "demo", "health", "login", "public", "signup", "support", "www");
  private static final BigDecimal MAX_PERCENT = new BigDecimal("500");
  private static final int MIN_SLUG_LENGTH = 3;
  private static final int MAX_DERIVED_LENGTH = 44;

  private final TenantRepository tenants;
  private final TransactionRetry transactions;
  private final AuditService audit;
  private final TimeSource time;

  /** The shop of the current request. */
  public Tenant current() {
    return tenants.findById(TenantContext.tenantId()).orElseThrow(ProblemException::notFound);
  }

  /** Runs work for the shop of a public page. */
  public <T> T inShop(String slug, Function<Tenant, T> work) {
    Tenant tenant = tenants.findBySlug(slug).orElseThrow(ProblemException::notFound);
    return TenantContext.call(tenant.getId(), Actor.PUBLIC, () -> work.apply(tenant));
  }

  /** Must run in a transaction of the new shop. */
  public Tenant create(UUID id, String name, String slug, ZoneId zone, Currency currency) {
    return tenants.saveAndFlush(Tenant.create(id, name, slug, zone, currency, time.now()));
  }

  public Tenant update(ShopSettings settings) {
    if (!settings.returnTime().isAfter(settings.pickupTime())) {
      throw ProblemException.invalid("returnTime", "must be later than pickupTime");
    }
    if (settings.lateFee().type() == LateFeeType.PERCENT_OF_DAILY_RATE
        && settings.lateFee().value().compareTo(MAX_PERCENT) > 0) {
      throw ProblemException.invalid("lateFee.value", "must be at most 500 percent");
    }
    return transactions.write(() -> {
      Tenant tenant = current();
      tenant.apply(settings, time.now());
      audit.record(
          AuditAction.SHOP_UPDATED,
          AuditService.SHOP,
          tenant.getId(),
          Map.of(
              "advancePercent", settings.advancePercent(),
              "lateFeeType", settings.lateFee().type(),
              "lateFeeValue", settings.lateFee().value()));
      return tenant;
    });
  }

  public static void requireAllowedSlug(String slug) {
    if (RESERVED_SLUGS.contains(slug)) {
      throw ProblemException.invalid("slug", "is reserved");
    }
  }

  /** Turns the shop name into a free address, with a numeric suffix when it is taken. */
  public String deriveSlug(String shopName) {
    String ascii = Normalizer.normalize(shopName, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    String base =
        ascii.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    if (base.length() > MAX_DERIVED_LENGTH) {
      base = base.substring(0, MAX_DERIVED_LENGTH).replaceAll("-$", "");
    }
    if (base.length() < MIN_SLUG_LENGTH) {
      base = base.isEmpty() ? "shop" : "shop-" + base;
    }
    String slug = base;
    for (int suffix = 2; RESERVED_SLUGS.contains(slug) || tenants.existsBySlug(slug); suffix++) {
      slug = base + "-" + suffix;
    }
    return slug;
  }
}
