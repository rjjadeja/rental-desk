package com.rentaldesk.auth.api;

import com.rentaldesk.auth.domain.AppUser;
import com.rentaldesk.tenant.domain.Role;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(name = "User")
public record UserResponse(
    UUID id, String name, String email, Role role, boolean active, Instant createdAt) {

  static UserResponse of(AppUser user) {
    return new UserResponse(
        user.getId(),
        user.getName(),
        user.getEmail(),
        user.getRole(),
        user.isActive(),
        user.getCreatedAt());
  }
}
