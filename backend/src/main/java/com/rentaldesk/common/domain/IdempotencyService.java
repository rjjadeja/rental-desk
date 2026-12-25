package com.rentaldesk.common.domain;

import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.common.infra.TransactionRetry;
import com.rentaldesk.tenant.domain.TenantContext;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Makes a request safe to repeat. The key is stored in the same transaction as the work, so there
 * is no moment at which only one of the two is saved. A second request with the same key waits on
 * the insert until the first one has ended.
 */
@Service
public class IdempotencyService {

  private final TransactionRetry transactions;
  private final JdbcClient jdbc;
  private final TimeSource time;
  private final JsonMapper json;
  private final JsonMapper canonicalJson;

  public IdempotencyService(
      TransactionRetry transactions, JdbcClient jdbc, TimeSource time, JsonMapper json) {
    this.transactions = transactions;
    this.jdbc = jdbc;
    this.time = time;
    this.json = json;
    this.canonicalJson =
        json.rebuild()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();
  }

  /** What identifies a request. The path is the concrete one, with its identifiers. */
  public record Request(String key, String method, String path, Object body) {}

  /** A response as the exact text that is sent, now and on every replay. */
  public record Response(int status, String body, boolean replayed) {}

  public Response execute(Request request, int successStatus, Supplier<?> work) {
    String hash = hash(request);
    return transactions.write(() -> {
      if (!claim(request.key(), hash)) {
        return replay(request.key(), hash);
      }
      String body = json.writeValueAsString(work.get());
      store(request.key(), successStatus, body);
      return new Response(successStatus, body, false);
    });
  }

  private String hash(Request request) {
    return Hashes.sha256(
        String.join(
            "\n",
            request.method(),
            request.path(),
            canonicalJson.writeValueAsString(request.body())));
  }

  private boolean claim(String key, String hash) {
    return jdbc.sql(
                """
                INSERT INTO idempotency_record (tenant_id, idempotency_key, request_hash, created_at)
                VALUES (:tenantId, :key, :hash, :now)
                ON CONFLICT DO NOTHING
                """)
            .param("tenantId", TenantContext.tenantId())
            .param("key", key)
            .param("hash", hash)
            .param("now", Sql.time(time.now()))
            .update()
        == 1;
  }

  private Response replay(String key, String hash) {
    UUID tenantId = TenantContext.tenantId();
    Stored stored =
        jdbc.sql(
                """
                SELECT request_hash, response_status, response_body FROM idempotency_record
                WHERE tenant_id = :tenantId AND idempotency_key = :key
                """)
            .param("tenantId", tenantId)
            .param("key", key)
            .query((row, index) ->
                new Stored(
                    row.getString("request_hash"),
                    row.getInt("response_status"),
                    row.getString("response_body")))
            .single();
    if (!stored.hash().equals(hash)) {
      throw new ProblemException(
          ErrorCode.IDEMPOTENCY_KEY_REUSED, "Use a new key for a request with other content.");
    }
    return new Response(stored.status(), stored.body(), true);
  }

  private void store(String key, int status, String body) {
    jdbc.sql(
            """
            UPDATE idempotency_record SET response_status = :status, response_body = :body
            WHERE tenant_id = :tenantId AND idempotency_key = :key
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("key", key)
        .param("status", status)
        .param("body", body)
        .update();
  }

  private record Stored(String hash, int status, String body) {}
}
