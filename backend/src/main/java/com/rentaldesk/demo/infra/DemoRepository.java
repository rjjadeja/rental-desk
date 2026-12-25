package com.rentaldesk.demo.infra;

import com.rentaldesk.availability.domain.ReservedPeriod;
import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.demo.domain.DemoShop;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Writes the rows of the demo shop directly, because the services refuse dates in the past. The
 * constraints of the database still apply.
 */
@Repository
@RequiredArgsConstructor
public class DemoRepository {

  private static final long RESET_LOCK = 5_441_001;

  /** Children first, so that no foreign key is violated. */
  private static final List<String> TABLES =
      List.of(
          "damage_photo",
          "payment",
          "damage_report",
          "unit_reservation",
          "bulk_reservation",
          "booking_line",
          "quote",
          "booking",
          "enquiry",
          "idempotency_record",
          "ai_cache",
          "ai_requests",
          "audit_log",
          "customer",
          "item_unit",
          "item");

  private final JdbcClient jdbc;

  /** A value of a jsonb column. */
  public record Json(String text) {}

  /** False when another instance is resetting the shop. The lock ends with the transaction. */
  public boolean tryLock() {
    jdbc.sql("SET LOCAL lock_timeout = '30s'").update();
    return jdbc.sql("SELECT pg_try_advisory_xact_lock(:key)")
        .param("key", RESET_LOCK)
        .query(Boolean.class)
        .single();
  }

  /** Creates the shop at the first start. */
  public void createShopIfMissing(Map<String, Object> values) {
    statement("INSERT INTO tenant" + columns(values) + " ON CONFLICT (id) DO NOTHING", values)
        .update();
  }

  /** Makes new requests of the shop wait, and waits for the running ones. */
  public Instant lockShopAndGetLastReset() {
    return jdbc.sql("SELECT demo_reset_at FROM tenant WHERE id = :tenantId FOR UPDATE")
        .param("tenantId", DemoShop.TENANT_ID)
        .query((row, index) -> new LastReset(Sql.instant(row, "demo_reset_at")))
        .single()
        .at();
  }

  private record LastReset(Instant at) {}

  /** Deletes everything except the shop, its two users and their sessions. */
  public void deleteContent() {
    for (String table : TABLES) {
      jdbc.sql("DELETE FROM " + table + " WHERE tenant_id = :tenantId")
          .param("tenantId", DemoShop.TENANT_ID)
          .update();
    }
    List<?> kept = List.of(DemoShop.OWNER_ID, DemoShop.STAFF_ID);
    jdbc.sql("DELETE FROM refresh_token WHERE tenant_id = :tenantId AND user_id NOT IN (:kept)")
        .param("tenantId", DemoShop.TENANT_ID)
        .param("kept", kept)
        .update();
    jdbc.sql("DELETE FROM app_user WHERE tenant_id = :tenantId AND id NOT IN (:kept)")
        .param("tenantId", DemoShop.TENANT_ID)
        .param("kept", kept)
        .update();
  }

  /** Inserts a row. */
  public void insert(String table, Map<String, Object> values) {
    statement("INSERT INTO " + table + columns(values), values).update();
  }

  /** Inserts a row, or gives the existing row with the same id these values. */
  public void upsert(String table, Map<String, Object> values) {
    String assignments =
        values.keySet().stream()
            .filter(column -> !"id".equals(column) && !"created_at".equals(column))
            .map(column -> column + " = excluded." + column)
            .collect(Collectors.joining(", "));
    statement(
            "INSERT INTO "
                + table
                + columns(values)
                + " ON CONFLICT (id) DO UPDATE SET "
                + assignments,
            values)
        .update();
  }

  private static String columns(Map<String, Object> values) {
    return " ("
        + String.join(", ", values.keySet())
        + ") VALUES ("
        + values.entrySet().stream()
            .map(entry -> placeholder(entry.getKey(), entry.getValue()))
            .collect(Collectors.joining(", "))
        + ")";
  }

  private static String placeholder(String column, Object value) {
    if (value instanceof ReservedPeriod) {
      return "tstzrange(:" + column + "_from, :" + column + "_to, '[)')";
    }
    return value instanceof Json ? "CAST(:" + column + " AS jsonb)" : ":" + column;
  }

  private JdbcClient.StatementSpec statement(String sql, Map<String, Object> values) {
    Map<String, Object> params = new HashMap<>();
    values.forEach((column, value) -> {
      switch (value) {
        case ReservedPeriod period -> {
          params.put(column + "_from", Sql.time(period.from()));
          params.put(column + "_to", Sql.time(period.to()));
        }
        case Json document -> params.put(column, document.text());
        case Instant instant -> params.put(column, Sql.time(instant));
        case Enum<?> constant -> params.put(column, constant.name());
        case null, default -> params.put(column, value);
      }
    });
    return jdbc.sql(sql).params(params);
  }
}
