package com.rentaldesk.booking.domain;

import java.security.SecureRandom;

/** Short references for people, without letters and digits that are easily confused. */
public final class BookingReference {

  private static final String PREFIX = "RD-";
  private static final String ALPHABET = "ABCDEFGHJKMNPQRSTVWXYZ23456789";
  private static final int LENGTH = 6;
  private static final SecureRandom RANDOM = new SecureRandom();

  private BookingReference() {}

  public static String random() {
    StringBuilder text = new StringBuilder(PREFIX);
    RANDOM.ints(LENGTH, 0, ALPHABET.length()).forEach(index -> text.append(ALPHABET.charAt(index)));
    return text.toString();
  }
}
