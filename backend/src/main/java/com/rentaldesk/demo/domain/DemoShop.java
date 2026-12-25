package com.rentaldesk.demo.domain;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/** Fixed facts of the demo shop. The password is public on purpose. */
public final class DemoShop {

  public static final String SLUG = "demo-rentals";
  public static final String OWNER_EMAIL = "owner@demo.example";
  public static final String STAFF_EMAIL = "staff@demo.example";
  public static final String PASSWORD = "demo-password";
  public static final int RESET_HOURS = 6;
  public static final UUID TENANT_ID = id("tenant:demo-rentals");
  public static final UUID OWNER_ID = id("user:owner");
  public static final UUID STAFF_ID = id("user:staff");

  private static final int UUID_BYTES = 16;

  private DemoShop() {}

  public static boolean isSeededUser(UUID tenantId, UUID id) {
    return TENANT_ID.equals(tenantId) && (OWNER_ID.equals(id) || STAFF_ID.equals(id));
  }

  /** A name based identifier (version 5), so that links keep working after a reset. */
  public static UUID id(String name) {
    try {
      MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
      byte[] hash = sha1.digest(("rental-desk:" + name).getBytes(StandardCharsets.UTF_8));
      hash[6] = (byte) (hash[6] & 0x0f | 0x50);
      hash[8] = (byte) (hash[8] & 0x3f | 0x80);
      ByteBuffer buffer = ByteBuffer.wrap(hash, 0, UUID_BYTES);
      return new UUID(buffer.getLong(), buffer.getLong());
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("Every Java platform has SHA-1", e);
    }
  }
}
