package com.rentaldesk.ledger.infra;

import com.rentaldesk.common.domain.Hashes;
import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.ledger.domain.PhotoInfo;
import com.rentaldesk.ledger.domain.PhotoStore;
import com.rentaldesk.tenant.domain.TenantContext;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Stores photos in PostgreSQL, because free hosting has no persistent disk. */
@Repository
@RequiredArgsConstructor
class DatabasePhotoStore implements PhotoStore {

  private final JdbcClient jdbc;

  @Override
  public PhotoInfo save(String contentType, byte[] data, UUID uploadedBy, Instant now) {
    UUID id = UUID.randomUUID();
    jdbc.sql(
            """
            INSERT INTO damage_photo
                (id, tenant_id, uploaded_by, content_type, byte_size, sha256, data, created_at)
            VALUES (:id, :tenantId, :uploadedBy, :contentType, :size, :sha256, :data, :now)
            """)
        .param("id", id)
        .param("tenantId", TenantContext.tenantId())
        .param("uploadedBy", uploadedBy)
        .param("contentType", contentType)
        .param("size", data.length)
        .param("sha256", Hashes.sha256(data))
        .param("data", data)
        .param("now", Sql.time(now))
        .update();
    return new PhotoInfo(id, null, contentType, data.length);
  }

  @Override
  public Optional<Photo> load(UUID id) {
    return jdbc.sql(
            "SELECT content_type, data FROM damage_photo WHERE tenant_id = :tenantId AND id = :id")
        .param("tenantId", TenantContext.tenantId())
        .param("id", id)
        .query((row, index) -> new Photo(row.getString("content_type"), row.getBytes("data")))
        .optional();
  }

  @Override
  public int deleteUnattachedBefore(Instant limit) {
    return jdbc.sql(
            """
            DELETE FROM damage_photo
            WHERE tenant_id = :tenantId AND damage_report_id IS NULL AND created_at < :limit
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("limit", Sql.time(limit))
        .update();
  }

  @Override
  public long usedBytes() {
    return jdbc.sql(
            "SELECT coalesce(sum(byte_size), 0) FROM damage_photo WHERE tenant_id = :tenantId")
        .param("tenantId", TenantContext.tenantId())
        .query(Long.class)
        .single();
  }

  @Override
  public int attach(UUID reportId, Collection<UUID> photoIds) {
    return jdbc.sql(
            """
            UPDATE damage_photo SET damage_report_id = :reportId
            WHERE tenant_id = :tenantId AND id IN (:photoIds) AND damage_report_id IS NULL
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("reportId", reportId)
        .param("photoIds", photoIds)
        .update();
  }

  @Override
  public List<PhotoInfo> ofReports(Collection<UUID> reportIds) {
    return jdbc.sql(
            """
            SELECT id, damage_report_id, content_type, byte_size FROM damage_photo
            WHERE tenant_id = :tenantId AND damage_report_id IN (:reportIds)
            ORDER BY created_at, id
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("reportIds", reportIds)
        .query(PhotoInfo.class)
        .list();
  }
}
