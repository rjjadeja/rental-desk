package com.rentaldesk.quote.infra;

import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.quote.domain.ItemCandidate;
import com.rentaldesk.tenant.domain.TenantContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Stored enquiries and the text search in the catalogue. */
@Repository
@RequiredArgsConstructor
public class EnquiryRepository {

  private final JdbcClient jdbc;

  /** An enquiry as stored. The reason is null when the model was used. */
  public record Enquiry(
      UUID id, String sourceText, String parsedJson, boolean aiUsed, String fallbackReason) {}

  public void save(Enquiry enquiry, Instant now) {
    jdbc.sql(
            """
            INSERT INTO enquiry
                (id, tenant_id, source_text, parsed_json, ai_used, fallback_reason, created_by,
                 created_at)
            VALUES (:id, :tenantId, :text, CAST(:parsed AS jsonb), :aiUsed, :reason, :userId, :now)
            """)
        .param("id", enquiry.id())
        .param("tenantId", TenantContext.tenantId())
        .param("text", enquiry.sourceText())
        .param("parsed", enquiry.parsedJson())
        .param("aiUsed", enquiry.aiUsed())
        .param("reason", enquiry.fallbackReason())
        .param("userId", TenantContext.actor().userId())
        .param("now", Sql.time(now))
        .update();
  }

  public Optional<Enquiry> find(UUID id) {
    return jdbc.sql(
            """
            SELECT id, source_text, parsed_json, ai_used, fallback_reason FROM enquiry
            WHERE tenant_id = :tenantId AND id = :id
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("id", id)
        .query((row, index) ->
            new Enquiry(
                Sql.uuid(row, "id"),
                row.getString("source_text"),
                row.getString("parsed_json"),
                row.getBoolean("ai_used"),
                row.getString("fallback_reason")))
        .optional();
  }

  /** The active items whose names fit a phrase best. */
  public List<ItemCandidate> bestMatches(String phrase, int limit) {
    return jdbc.sql(
            """
            SELECT id, name, word_similarity(lower(:phrase), lower(name)) AS score
            FROM item
            WHERE tenant_id = :tenantId AND active
            ORDER BY score DESC, name
            LIMIT :limit
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("phrase", phrase)
        .param("limit", limit)
        .query((row, index) ->
            new ItemCandidate(
                Sql.uuid(row, "id"), row.getString("name"), score(row.getBigDecimal("score"))))
        .list();
  }

  /** The active item with exactly this name, scored for the phrase. */
  public Optional<ItemCandidate> named(String name, String phrase) {
    return jdbc.sql(
            """
            SELECT id, name, word_similarity(lower(:phrase), lower(name)) AS score
            FROM item
            WHERE tenant_id = :tenantId AND active AND lower(name) = lower(:name)
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("phrase", phrase)
        .param("name", name)
        .query((row, index) ->
            new ItemCandidate(
                Sql.uuid(row, "id"), row.getString("name"), score(row.getBigDecimal("score"))))
        .optional();
  }

  /**
   * Names of active items, those that occur in the text first when there are more than the limit.
   */
  public List<String> namesFor(String text, int limit) {
    return jdbc.sql(
            """
            SELECT name FROM (
                SELECT name FROM item
                WHERE tenant_id = :tenantId AND active
                ORDER BY word_similarity(lower(name), lower(:text)) DESC, name
                LIMIT :limit) best
            ORDER BY name
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("text", text)
        .param("limit", limit)
        .query(String.class)
        .list();
  }

  private static BigDecimal score(BigDecimal value) {
    return value.setScale(2, RoundingMode.HALF_UP);
  }
}
