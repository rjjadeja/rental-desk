package com.rentaldesk.common.domain;

import java.util.Locale;

/** Cleans text input before it is validated. */
public final class Texts {

  public static final String PHONE = "^[0-9+() -]{7,30}$";
  public static final String SLUG = "^[a-z0-9][a-z0-9-]{1,48}[a-z0-9]$";
  public static final String EMAIL = "^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$";

  private static final int PHONE_KEY_LENGTH = 10;
  private static final int MIN_PHONE_DIGITS = 7;

  private Texts() {}

  public static String strip(String text) {
    return text == null ? null : text.strip();
  }

  /** An empty optional field means the same as an absent one. */
  public static String optional(String text) {
    return text == null || text.isBlank() ? null : text.strip();
  }

  public static String email(String text) {
    return text == null || text.isBlank() ? null : text.strip().toLowerCase(Locale.ROOT);
  }

  /** The last ten digits, used to recognise a phone number written in another way. */
  public static String phoneKey(String phone) {
    if (phone == null) {
      return null;
    }
    String digits = phone.replaceAll("\\D", "");
    if (digits.length() < MIN_PHONE_DIGITS) {
      return null;
    }
    return digits.substring(Math.max(0, digits.length() - PHONE_KEY_LENGTH));
  }

  public static String append(String notes, String addition, int maxLength) {
    if (addition == null) {
      return notes;
    }
    String joined = notes == null ? addition : notes + "\n" + addition;
    return joined.length() <= maxLength ? joined : joined.substring(0, maxLength);
  }
}
