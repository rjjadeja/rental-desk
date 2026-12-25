package com.rentaldesk.quote.domain;

import com.rentaldesk.quote.domain.ParsedEnquiry.Ambiguity;
import com.rentaldesk.quote.domain.ParsedEnquiry.Field;
import com.rentaldesk.quote.domain.ParsedEnquiry.ParsedItem;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads an enquiry without a language model: date expressions and numbers followed by words. */
public final class RuleBasedParser {

  private static final int DOZEN = 12;
  private static final int MAX_WORDS = 5;
  private static final int MAX_NAME_WORDS = 3;
  private static final int MAX_QUANTITY = 100_000;
  private static final int MAX_PHRASE = 120;

  private static final Pattern MASK = Pattern.compile("\\[(?:PHONE|EMAIL)]");
  private static final Pattern TOKEN =
      Pattern.compile("[\\p{L}\\p{N}]+(?:['-][\\p{L}\\p{N}]+)*|[,&+;.!?\\n]");
  private static final Pattern TIMES = Pattern.compile("\\b(\\d{1,6})\\s*x\\s+");
  private static final Pattern NAME =
      Pattern.compile(
          "\\b(?:name is|this is|i am|i'm|regards)[\\s,:-]+([\\p{L}][\\p{L}.' -]*)",
          Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

  private static final Set<String> STOP_WORDS =
      Set.of(
          "and", "from", "for", "on", "to", "with", "please", "at", "in", "by", "till", "until",
          "this", "next");

  /** After one of these a number belongs to the item, as in "mixer 10 channel". */
  private static final Set<String> MEASURES =
      Set.of(
          "inch",
          "inches",
          "ft",
          "feet",
          "foot",
          "channel",
          "channels",
          "w",
          "watt",
          "watts",
          "mm",
          "cm",
          "m",
          "seater");

  private static final Set<String> NOT_A_NAME =
      Set.of(
          "a",
          "an",
          "the",
          "looking",
          "searching",
          "planning",
          "interested",
          "trying",
          "having",
          "hosting",
          "arranging",
          "organising",
          "organizing",
          "getting",
          "going",
          "not",
          "just",
          "in",
          "for",
          "from",
          "and",
          "need",
          "calling",
          "writing",
          "about",
          "regarding",
          "urgent",
          "with",
          "my",
          "we",
          "i",
          "on",
          "at",
          "to");

  public ParsedEnquiry parse(String text, LocalDate today) {
    String withoutContacts = MASK.matcher(text).replaceAll(" , ");
    String lower = withoutContacts.toLowerCase(Locale.ROOT);
    DateExpressions.Found dates = DateExpressions.find(lower, today);
    List<Ambiguity> ambiguities = new ArrayList<>();
    if (dates.problem() != null) {
      ambiguities.add(new Ambiguity(Field.DATES, null, dates.problem()));
    }
    return new ParsedEnquiry(
        items(dates.rest()), dates.start(), dates.end(), name(withoutContacts), ambiguities);
  }

  private static List<ParsedItem> items(String text) {
    List<String> tokens =
        TOKEN
            .matcher(TIMES.matcher(text).replaceAll("$1 "))
            .results()
            .map(MatchResult::group)
            .toList();
    List<ParsedItem> items = new ArrayList<>();
    int position = 0;
    while (position < tokens.size()) {
      String token = tokens.get(position);
      boolean article = Numbers.isArticle(token);
      int quantity = article ? 1 : Numbers.parse(token);
      position++;
      if (quantity == 0) {
        continue;
      }
      if (position < tokens.size() && "dozen".equals(tokens.get(position))) {
        quantity *= DOZEN;
        article = false;
        position++;
      }
      List<String> words = phrase(tokens, position);
      position += words.size();
      if (!words.isEmpty() && quantity <= MAX_QUANTITY) {
        items.add(new ParsedItem(limit(String.join(" ", words)), quantity, null, article));
      }
    }
    return items;
  }

  private static List<String> phrase(List<String> tokens, int start) {
    List<String> words = new ArrayList<>();
    for (int i = start; i < tokens.size() && words.size() < MAX_WORDS; i++) {
      String token = tokens.get(i);
      boolean measure = i + 1 < tokens.size() && MEASURES.contains(tokens.get(i + 1));
      boolean newQuantity = !measure && (Numbers.isArticle(token) || Numbers.parse(token) > 0);
      if (STOP_WORDS.contains(token)
          || newQuantity
          || !Character.isLetterOrDigit(token.charAt(0))) {
        break;
      }
      words.add(token);
    }
    return words;
  }

  private static String limit(String phrase) {
    return phrase.length() <= MAX_PHRASE ? phrase : phrase.substring(0, MAX_PHRASE);
  }

  private static String name(String text) {
    Matcher matcher = NAME.matcher(text);
    while (matcher.find()) {
      List<String> words = new ArrayList<>();
      for (String word : matcher.group(1).strip().split("\\s+")) {
        if (NOT_A_NAME.contains(word.toLowerCase(Locale.ROOT)) || words.size() == MAX_NAME_WORDS) {
          break;
        }
        words.add(word);
        if (word.endsWith(".")) {
          break;
        }
      }
      if (!words.isEmpty()) {
        return limit(String.join(" ", words).replaceAll("[.\\s-]+$", ""));
      }
    }
    return null;
  }
}
