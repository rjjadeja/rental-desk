package com.rentaldesk.quote.domain;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads dates as customers write them. The day comes before the month. */
final class DateExpressions {

  private static final String MONTH =
      "(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?"
          + "|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)";
  private static final String ORDINAL = "(?:st|nd|rd|th)";
  private static final String WEEKDAY =
      "(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)";
  private static final String DAY = "(?:3[01]|[12]\\d|0?[1-9])";
  private static final String BARE_DAY = DAY + ORDINAL + "?";
  private static final String DATE =
      "(?:\\d{4}-\\d{2}-\\d{2}"
          + "|"
          + DAY
          + "/(?:1[0-2]|0?[1-9])(?:/\\d{4})?"
          + "|"
          + BARE_DAY
          + "\\s*(?:of\\s+)?"
          + MONTH
          + "\\b(?:\\s+\\d{4})?"
          + "|"
          + MONTH
          + "\\s+"
          + BARE_DAY
          + "\\b(?:,?\\s+\\d{4})?"
          + "|day after tomorrow|tomorrow|today"
          + "|(?:(?:this|next)\\s+)?"
          + WEEKDAY
          + "|"
          + DAY
          + ORDINAL
          + ")";
  private static final String TO = "\\s*(?:\\bto\\b|\\btill\\b|\\buntil\\b|-|\u2013)\\s*";

  /** Two plain numbers are dates only when no item follows, as in "10 to 12 chairs". */
  private static final String END_OF_RANGE =
      "(?=\\s*(?:$|[,.;!?\\n\\[]|(?:for|and|please|with|in|at)\\b))";

  private static final Pattern RANGE =
      Pattern.compile(
          "(?<![\\w/-])(?:(?<a1>"
              + DATE
              + ")"
              + TO
              + "(?<b1>"
              + DATE
              + "|"
              + BARE_DAY
              + ")"
              + "|(?<a2>"
              + BARE_DAY
              + ")"
              + TO
              + "(?<b2>"
              + DATE
              + ")"
              + "|(?<a3>"
              + BARE_DAY
              + ")"
              + TO
              + "(?<b3>"
              + BARE_DAY
              + ")"
              + END_OF_RANGE
              + ")(?![\\w/])");
  private static final Pattern SINGLE = Pattern.compile("(?<![\\w/-])" + DATE + "(?![\\w/])");
  private static final Pattern DURATION =
      Pattern.compile("\\bfor\\s+(\\d{1,2}|" + String.join("|", Numbers.WORDS) + ")\\s+days?\\b");

  private static final Pattern YEAR_FIRST = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})");
  private static final Pattern SLASHED = Pattern.compile("(\\d{1,2})/(\\d{1,2})(?:/(\\d{4}))?");
  private static final Pattern MONTH_NAME = Pattern.compile("[a-z]{3,}");
  private static final Pattern NUMBER = Pattern.compile("\\d+");
  private static final List<String> MONTHS =
      List.of("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec");
  private static final Map<String, Integer> RELATIVE =
      Map.of("today", 0, "tomorrow", 1, "day after tomorrow", 2);
  private static final int MAX_DAY = 31;
  private static final int MONTHS_PER_YEAR = 12;
  private static final int MONTH_KEY_LENGTH = 3;

  private DateExpressions() {}

  /**
   * The dates of a text.
   *
   * @param rest the text with every date and duration replaced by a comma
   * @param problem a question for the customer, or null
   */
  record Found(LocalDate start, LocalDate end, String rest, String problem) {}

  static Found find(String text, LocalDate today) {
    Matcher duration = DURATION.matcher(text);
    int days = duration.find() ? Numbers.parse(duration.group(1)) : 0;
    String withoutDuration = duration.replaceAll(" , ");
    Matcher range = RANGE.matcher(withoutDuration);
    Found found = null;
    if (range.find()) {
      found = range(range, today);
    }
    String rest =
        SINGLE.matcher(RANGE.matcher(withoutDuration).replaceAll(" , ")).replaceAll(" , ");
    if (found == null) {
      Matcher single = SINGLE.matcher(withoutDuration);
      found =
          single.find()
              ? single(single.group(), days, today)
              : new Found(null, null, null, "No dates were found.");
    }
    return new Found(found.start(), found.end(), rest, found.problem());
  }

  private static Found range(Matcher range, LocalDate today) {
    String first = group(range, "a1", "a2", "a3");
    String second = group(range, "b1", "b2", "b3");
    Expression from = Expression.read(first);
    Expression to = Expression.read(second);
    if (from == null || to == null) {
      return null;
    }
    LocalDate start = from.withMonthOf(to).onOrAfter(today, today);
    LocalDate end = start == null ? null : to.onOrAfter(start, today);
    return start == null || end == null
        ? null
        : new Found(start, end, null, nextWeekdayQuestion(from, to));
  }

  private static Found single(String text, int days, LocalDate today) {
    Expression expression = Expression.read(text);
    LocalDate start = expression == null ? null : expression.onOrAfter(today, today);
    if (start == null) {
      return new Found(null, null, null, "A date could not be read.");
    }
    if (days > 0) {
      return new Found(
          start, start.plusDays(days - 1L), null, nextWeekdayQuestion(expression, expression));
    }
    return new Found(start, start, null, "Only one date was found. Is it a rental of one day?");
  }

  private static String nextWeekdayQuestion(Expression from, Expression to) {
    return from.next() || to.next() ? "\"Next\" can mean this week or the week after." : null;
  }

  private static String group(Matcher matcher, String... names) {
    for (String name : names) {
      if (matcher.group(name) != null) {
        return matcher.group(name);
      }
    }
    throw new IllegalStateException("The pattern matched without a group");
  }

  /** A date as it is written. Unknown parts are zero or null. */
  private record Expression(
      int day, int month, int year, DayOfWeek weekday, boolean next, Integer offset) {

    static Expression read(String text) {
      String clean = text.strip().replaceAll("\\s+", " ");
      if (RELATIVE.containsKey(clean)) {
        return new Expression(0, 0, 0, null, false, RELATIVE.get(clean));
      }
      Matcher iso = YEAR_FIRST.matcher(clean);
      if (iso.matches()) {
        return date(iso.group(3), number(iso.group(2)), number(iso.group(1)));
      }
      Matcher slashed = SLASHED.matcher(clean);
      if (slashed.matches()) {
        return date(slashed.group(1), number(slashed.group(2)), number(slashed.group(3)));
      }
      String lastWord = clean.substring(clean.lastIndexOf(' ') + 1);
      for (DayOfWeek day : DayOfWeek.values()) {
        if (day.name().toLowerCase(Locale.ROOT).equals(lastWord)) {
          return new Expression(0, 0, 0, day, clean.startsWith("next"), null);
        }
      }
      return dayAndMonth(clean);
    }

    private static Expression dayAndMonth(String text) {
      Matcher numbers = NUMBER.matcher(text);
      if (!numbers.find()) {
        return null;
      }
      String day = numbers.group();
      int year = numbers.find() ? number(numbers.group()) : 0;
      int month = 0;
      Matcher names = MONTH_NAME.matcher(text);
      while (names.find()) {
        month = Math.max(month, 1 + MONTHS.indexOf(names.group().substring(0, MONTH_KEY_LENGTH)));
      }
      return date(day, month, year);
    }

    private static Expression date(String day, int month, int year) {
      return new Expression(number(day), month, year, null, false, null);
    }

    private static int number(String digits) {
      return digits == null ? 0 : Integer.parseInt(digits);
    }

    /** "14 to 16 jan" names the month once; "30 to 2 feb" starts in the month before. */
    Expression withMonthOf(Expression end) {
      if (day == 0 || month != 0 || end.month == 0) {
        return this;
      }
      int ownMonth = day <= end.day ? end.month : (end.month + 10) % MONTHS_PER_YEAR + 1;
      int ownYear = end.year == 0 || day <= end.day || end.month > 1 ? end.year : end.year - 1;
      return new Expression(day, ownMonth, ownYear, null, false, null);
    }

    /** The first matching date on or after the earliest one; null when there is none. */
    LocalDate onOrAfter(LocalDate earliest, LocalDate today) {
      if (offset != null) {
        return today.plusDays(offset);
      }
      if (weekday != null) {
        LocalDate first =
            earliest.equals(today)
                ? today.with(TemporalAdjusters.next(weekday))
                : earliest.with(TemporalAdjusters.nextOrSame(weekday));
        return next ? today.with(TemporalAdjusters.next(weekday)).plusWeeks(1) : first;
      }
      if (year != 0) {
        return valid(year, month, day);
      }
      return month == 0 ? nextDay(earliest) : nextDayAndMonth(earliest);
    }

    private LocalDate nextDay(LocalDate earliest) {
      if (day > MAX_DAY) {
        return null;
      }
      LocalDate monthStart = earliest.withDayOfMonth(1);
      while (true) {
        LocalDate candidate = valid(monthStart.getYear(), monthStart.getMonthValue(), day);
        if (candidate != null && !candidate.isBefore(earliest)) {
          return candidate;
        }
        monthStart = monthStart.plusMonths(1);
      }
    }

    /** Eight years are enough to find 29 February. */
    private LocalDate nextDayAndMonth(LocalDate earliest) {
      for (int candidateYear = earliest.getYear();
          candidateYear <= earliest.getYear() + 8;
          candidateYear++) {
        LocalDate candidate = valid(candidateYear, month, day);
        if (candidate != null && !candidate.isBefore(earliest)) {
          return candidate;
        }
      }
      return null;
    }

    private static LocalDate valid(int year, int month, int day) {
      try {
        return LocalDate.of(year, month, day);
      } catch (DateTimeException e) {
        return null;
      }
    }
  }
}
