package com.rentaldesk.jobs.infra;

import com.rentaldesk.common.infra.Sql;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Deletes old rows of all shops. Every statement is short and safe to repeat. */
@Repository
@RequiredArgsConstructor
public class CleanupQueries {

  private static final Duration ONE_DAY = Duration.ofDays(1);
  private static final Duration ENQUIRIES = Duration.ofDays(7);
  private static final Duration TOKENS = Duration.ofDays(7);
  private static final Duration AI_REQUESTS = Duration.ofDays(90);

  private final JdbcClient jdbc;

  /** Applies the retention rules and returns the number of deleted rows. */
  public int deleteOldRows(Instant now) {
    return delete("DELETE FROM idempotency_record WHERE created_at < :limit", now.minus(ONE_DAY))
        + delete("DELETE FROM ai_cache WHERE expires_at < :limit", now)
        + delete("DELETE FROM enquiry WHERE created_at < :limit", now.minus(ENQUIRIES))
        + delete("DELETE FROM refresh_token WHERE family_expires_at < :limit", now.minus(TOKENS))
        + delete("DELETE FROM ai_requests WHERE created_at < :limit", now.minus(AI_REQUESTS));
  }

  /** Shops with photos that were uploaded before the limit but never used. */
  public List<UUID> shopsWithUnattachedPhotos(Instant limit) {
    return jdbc.sql(
            """
            SELECT DISTINCT tenant_id FROM damage_photo
            WHERE damage_report_id IS NULL AND created_at < :limit
            """)
        .param("limit", Sql.time(limit))
        .query(UUID.class)
        .list();
  }

  private int delete(String sql, Instant limit) {
    return jdbc.sql(sql).param("limit", Sql.time(limit)).update();
  }
}
