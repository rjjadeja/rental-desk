package com.rentaldesk.tenant.domain;

import java.util.UUID;

/** Who causes a change. Only a signed in user has an id and a role. */
public record Actor(Type type, UUID userId, Role role) {

  public static final Actor SYSTEM = new Actor(Type.SYSTEM, null, null);
  public static final Actor PUBLIC = new Actor(Type.PUBLIC, null, null);

  /** Kinds of actors in the audit log. */
  public enum Type {
    USER,
    SYSTEM,
    PUBLIC
  }

  public static Actor user(UUID userId, Role role) {
    return new Actor(Type.USER, userId, role);
  }

  public boolean isOwner() {
    return role == Role.OWNER;
  }
}
