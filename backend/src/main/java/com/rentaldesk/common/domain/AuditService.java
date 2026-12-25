package com.rentaldesk.common.domain;

import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.tenant.domain.Actor;
import com.rentaldesk.tenant.domain.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes one entry per change in the transaction of the change. The detail holds amounts, statuses,
 * dates and reasons, never names, phone numbers or emails.
 */
@Service
@RequiredArgsConstructor
public class AuditService {

  public static final String BOOKING = "BOOKING";
  public static final String ITEM = "ITEM";
  public static final String UNIT = "UNIT";
  public static final String SHOP = "SHOP";
  public static final String USER = "USER";

  private static final TypeReference<Map<String, Object>> DETAIL = new TypeReference<>() {};

  private final JdbcClient jdbc;
  private final JsonMapper json;
  private final TimeSource time;

  public void record(AuditAction action, String entityType, UUID entityId, Map<String, ?> detail) {
    Actor actor = TenantContext.actor();
    jdbc.sql(
            """
            INSERT INTO audit_log
                (tenant_id, actor_type, actor_user_id, action, entity_type, entity_id, detail, created_at)
            VALUES (:tenantId, :actorType, :userId, :action, :entityType, :entityId,
                CAST(:detail AS jsonb), :now)
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("actorType", actor.type().name())
        .param("userId", actor.userId())
        .param("action", action.name())
        .param("entityType", entityType)
        .param("entityId", entityId)
        .param("detail", json.writeValueAsString(detail))
        .param("now", Sql.time(time.now()))
        .update();
  }

  public PageResponse<AuditEntry> history(String entityType, UUID entityId, PageQuery page) {
    long total =
        jdbc.sql(
                """
                SELECT count(*) FROM audit_log
                WHERE tenant_id = :tenantId AND entity_type = :entityType AND entity_id = :entityId
                """)
            .param("tenantId", TenantContext.tenantId())
            .param("entityType", entityType)
            .param("entityId", entityId)
            .query(Long.class)
            .single();
    List<AuditEntry> entries =
        jdbc.sql(
                """
                SELECT a.id, a.action, a.actor_type, u.name AS actor_name, a.detail, a.created_at
                FROM audit_log a
                LEFT JOIN app_user u ON u.tenant_id = a.tenant_id AND u.id = a.actor_user_id
                WHERE a.tenant_id = :tenantId AND a.entity_type = :entityType
                  AND a.entity_id = :entityId
                ORDER BY a.id DESC
                LIMIT :size OFFSET :offset
                """)
            .param("tenantId", TenantContext.tenantId())
            .param("entityType", entityType)
            .param("entityId", entityId)
            .param("size", page.size())
            .param("offset", page.offset())
            .query((row, index) ->
                new AuditEntry(
                    row.getLong("id"),
                    row.getString("action"),
                    Actor.Type.valueOf(row.getString("actor_type")),
                    row.getString("actor_name"),
                    json.readValue(row.getString("detail"), DETAIL),
                    Sql.instant(row, "created_at")))
            .list();
    return PageResponse.of(entries, page, total);
  }
}
