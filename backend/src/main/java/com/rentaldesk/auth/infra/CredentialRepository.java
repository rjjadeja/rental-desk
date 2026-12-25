package com.rentaldesk.auth.infra;

import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.tenant.domain.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Sign in data. The lookups by email and by token hash happen before the shop is known. */
@Repository
@RequiredArgsConstructor
public class CredentialRepository {

  private final JdbcClient jdbc;

  /** A user who may sign in, with the shop. */
  public record Candidate(
      UUID tenantId, UUID userId, String passwordHash, String shopSlug, String shopName) {}

  /** A refresh token as it is stored. */
  public record StoredToken(
      UUID id,
      UUID tenantId,
      UUID userId,
      UUID familyId,
      Instant expiresAt,
      Instant familyExpiresAt,
      Instant rotatedAt,
      Instant revokedAt) {}

  public List<Candidate> findCandidates(String email, String slug, int limit) {
    return jdbc.sql(
            """
            SELECT u.tenant_id, u.id, u.password_hash, t.slug, t.name
            FROM app_user u JOIN tenant t ON t.id = u.tenant_id
            WHERE u.email = :email AND u.active
              AND (CAST(:slug AS varchar) IS NULL OR t.slug = :slug)
            ORDER BY u.created_at, u.id
            LIMIT :limit
            """)
        .param("email", email)
        .param("slug", slug)
        .param("limit", limit)
        .query((row, index) ->
            new Candidate(
                Sql.uuid(row, "tenant_id"),
                Sql.uuid(row, "id"),
                row.getString("password_hash"),
                row.getString("slug"),
                row.getString("name")))
        .list();
  }

  public Optional<StoredToken> findToken(String hash) {
    return jdbc.sql("SELECT * FROM refresh_token WHERE token_hash = :hash")
        .param("hash", hash)
        .query(CredentialRepository::token)
        .optional();
  }

  public StoredToken lockToken(UUID id) {
    return jdbc.sql(
            "SELECT * FROM refresh_token WHERE tenant_id = :tenantId AND id = :id FOR UPDATE")
        .param("tenantId", TenantContext.tenantId())
        .param("id", id)
        .query(CredentialRepository::token)
        .single();
  }

  public void insertToken(StoredToken token, String hash, Instant now) {
    jdbc.sql(
            """
            INSERT INTO refresh_token
                (id, tenant_id, user_id, family_id, token_hash, issued_at, expires_at, family_expires_at)
            VALUES (:id, :tenantId, :userId, :familyId, :hash, :now, :expiresAt, :familyExpiresAt)
            """)
        .param("id", token.id())
        .param("tenantId", token.tenantId())
        .param("userId", token.userId())
        .param("familyId", token.familyId())
        .param("hash", hash)
        .param("now", Sql.time(now))
        .param("expiresAt", Sql.time(token.expiresAt()))
        .param("familyExpiresAt", Sql.time(token.familyExpiresAt()))
        .update();
  }

  public void markRotated(UUID tokenId, Instant now) {
    jdbc.sql("UPDATE refresh_token SET rotated_at = :now WHERE tenant_id = :tenantId AND id = :id")
        .param("tenantId", TenantContext.tenantId())
        .param("id", tokenId)
        .param("now", Sql.time(now))
        .update();
  }

  public void revokeFamily(UUID familyId, Instant now) {
    jdbc.sql(
            """
            UPDATE refresh_token SET revoked_at = :now
            WHERE tenant_id = :tenantId AND family_id = :familyId AND revoked_at IS NULL
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("familyId", familyId)
        .param("now", Sql.time(now))
        .update();
  }

  public void revokeUser(UUID userId, Instant now) {
    jdbc.sql(
            """
            UPDATE refresh_token SET revoked_at = :now
            WHERE tenant_id = :tenantId AND user_id = :userId AND revoked_at IS NULL
            """)
        .param("tenantId", TenantContext.tenantId())
        .param("userId", userId)
        .param("now", Sql.time(now))
        .update();
  }

  /** Locks the active owners, so that two of them cannot step down at the same time. */
  public List<UUID> lockActiveOwners() {
    return jdbc.sql(
            """
            SELECT id FROM app_user
            WHERE tenant_id = :tenantId AND role = 'OWNER' AND active
            ORDER BY id FOR NO KEY UPDATE
            """)
        .param("tenantId", TenantContext.tenantId())
        .query(UUID.class)
        .list();
  }

  private static StoredToken token(ResultSet row, int index) throws SQLException {
    return new StoredToken(
        Sql.uuid(row, "id"),
        Sql.uuid(row, "tenant_id"),
        Sql.uuid(row, "user_id"),
        Sql.uuid(row, "family_id"),
        Sql.instant(row, "expires_at"),
        Sql.instant(row, "family_expires_at"),
        Sql.instant(row, "rotated_at"),
        Sql.instant(row, "revoked_at"));
  }
}
