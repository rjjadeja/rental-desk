package com.rentaldesk.quote.domain;

import java.util.List;

/** Quantities written as digits or words. */
final class Numbers {

  static final List<String> WORDS =
      List.of(
          "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven",
          "twelve");

  private static final int MAX_DIGITS = 6;

  private Numbers() {}

  /** The value, or zero when the text is not a usable quantity. */
  static int parse(String text) {
    if (text.matches("\\d{1," + MAX_DIGITS + "}")) {
      return Integer.parseInt(text);
    }
    return WORDS.indexOf(text) + 1;
  }

  static boolean isArticle(String text) {
    return "a".equals(text) || "an".equals(text);
  }
}
