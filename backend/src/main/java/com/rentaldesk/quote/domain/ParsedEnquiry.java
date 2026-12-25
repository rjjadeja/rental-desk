package com.rentaldesk.quote.domain;

import java.time.LocalDate;
import java.util.List;

/** What a parser, model or rules, has read in an enquiry. Dates and name are null when unknown. */
public record ParsedEnquiry(
    List<ParsedItem> items,
    LocalDate startDate,
    LocalDate endDate,
    String customerName,
    List<Ambiguity> ambiguities) {

  /**
   * One wish of the customer.
   *
   * @param phrase the wording without the quantity
   * @param catalogueName a name the model suggests, or null; only a hint
   * @param fromArticle true when the quantity was only "a" or "an", as in "for a wedding"
   */
  public record ParsedItem(
      String phrase, int quantity, String catalogueName, boolean fromArticle) {}

  /** Something a person has to look at. The line index is null when it concerns no line. */
  public record Ambiguity(Field field, Integer lineIndex, String message) {}

  /** What an ambiguity is about. */
  public enum Field {
    DATES,
    ITEM,
    QUANTITY,
    CUSTOMER,
    OTHER
  }
}
