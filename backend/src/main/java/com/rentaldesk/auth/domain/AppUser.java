package com.rentaldesk.auth.domain;

import com.rentaldesk.common.domain.AssignedIdEntity;
import com.rentaldesk.tenant.domain.Role;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.TenantId;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AppUser extends AssignedIdEntity {

  @Id private UUID id;
  @TenantId private UUID tenantId;
  private String name;
  private String email;
  private String passwordHash;

  @Enumerated(EnumType.STRING)
  private Role role;

  private boolean active;
  private Instant createdAt;
  private Instant updatedAt;

  public static AppUser create(
      String name, String email, String passwordHash, Role role, Instant now) {
    AppUser user = new AppUser();
    user.id = UUID.randomUUID();
    user.name = name;
    user.email = email;
    user.passwordHash = passwordHash;
    user.role = role;
    user.active = true;
    user.createdAt = now;
    user.updatedAt = now;
    return user;
  }

  /** Changes the given values; null keeps the current one. */
  void change(String newName, Role newRole, Boolean newActive, String newHash, Instant now) {
    name = newName == null ? name : newName;
    role = newRole == null ? role : newRole;
    active = newActive == null ? active : newActive;
    passwordHash = newHash == null ? passwordHash : newHash;
    updatedAt = now;
  }

  boolean isActiveOwner() {
    return active && role == Role.OWNER;
  }
}
