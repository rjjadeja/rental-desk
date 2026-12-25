package com.rentaldesk.ai.infra;

import com.rentaldesk.ai.domain.LlmClient;
import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.tenant.domain.TenantContext;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Cached answers and the log of calls. The log never contains the text of an enquiry. */
@Repository
@RequiredArgsConstructor
public class AiRepository {

  private final JdbcClient jdbc;

  /** One attempt or cache hit. */
  public record Call(
      LlmClient client,
      String outcome,
      boolean cacheHit,
      long latencyMs,
      Integer inputTokens,
      Integer outputTokens) {}

  public Optional<String> cached(String key, Instant now) {
    return jdbc.sql(
            """
            SELECT response_json FROM ai_cache
            WHERE tenant_id = :tenantId AND cache_key = :key AND expires_at > :now
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("key", key)
        .param("now", Sql.time(now))
        .query(String.class)
        .optional();
  }

  public void cache(String key, String response, Instant now, Instant expiresAt) {
    jdbc.sql(
            """
            INSERT INTO ai_cache (cache_key, tenant_id, response_json, created_at, expires_at)
            VALUES (:key, :tenantId, CAST(:response AS jsonb), :now, :expiresAt)
            ON CONFLICT (cache_key) DO UPDATE
            SET response_json = excluded.response_json, created_at = excluded.created_at,
                expires_at = excluded.expires_at
            """)
        .param("key", key)
        .param("tenantId", TenantContext.tenantId())
        .param("response", response)
        .param("now", Sql.time(now))
        .param("expiresAt", Sql.time(expiresAt))
        .update();
  }

  public void log(Call call, Instant now) {
    jdbc.sql(
            """
            INSERT INTO ai_requests
                (tenant_id, purpose, provider, model, outcome, cache_hit, latency_ms, input_tokens,
                 output_tokens, created_at)
            VALUES (:tenantId, 'ENQUIRY_PARSE', :provider, :model, :outcome, :cacheHit, :latency,
                :inputTokens, :outputTokens, :now)
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("provider", call.client().provider())
        .param("model", call.client().model())
        .param("outcome", call.outcome())
        .param("cacheHit", call.cacheHit())
        .param("latency", (int) Math.min(call.latencyMs(), Integer.MAX_VALUE))
        .param("inputTokens", call.inputTokens())
        .param("outputTokens", call.outputTokens())
        .param("now", Sql.time(now))
        .update();
  }
}
