package com.rentaldesk.quote.domain;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds phone numbers and emails by rules and hides them, so that no provider ever sees them. */
public final class ContactExtractor {

  private static final Pattern EMAIL =
      Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+", Pattern.UNICODE_CHARACTER_CLASS);
  private static final Pattern ISO_DATE = Pattern.compile("\\b\\d{4}-\\d{2}-\\d{2}\\b");
  private static final Pattern SOLID_PHONE = Pattern.compile("(?<![\\d/])\\+?\\d{8,15}(?![\\d/])");
  private static final Pattern SPACED_PHONE =
      Pattern.compile("(?<![\\d/-])\\+?\\d(?:[ -]?\\d){7,14}(?![\\d/-])");
  private static final char DATE_GUARD = '\u0001';

  private ContactExtractor() {}

  /** The contacts, null when absent, and the text without them. */
  public record Contacts(String phone, String email, String maskedText) {}

  public static Contacts extract(String text) {
    Matcher email = EMAIL.matcher(text);
    String foundEmail = email.find() ? email.group().toLowerCase(Locale.ROOT) : null;
    // An ISO date is eight digits with hyphens and would look like a phone number.
    String guarded =
        ISO_DATE
            .matcher(email.replaceAll("[EMAIL]"))
            .replaceAll(date -> date.group().replace('-', DATE_GUARD));
    String foundPhone = first(SOLID_PHONE, guarded);
    guarded = SOLID_PHONE.matcher(guarded).replaceAll("[PHONE]");
    if (foundPhone == null) {
      foundPhone = first(SPACED_PHONE, guarded);
    }
    guarded = SPACED_PHONE.matcher(guarded).replaceAll("[PHONE]");
    return new Contacts(foundPhone, foundEmail, guarded.replace(DATE_GUARD, '-'));
  }

  private static String first(Pattern pattern, String text) {
    Matcher matcher = pattern.matcher(text);
    return matcher.find() ? matcher.group() : null;
  }
}
