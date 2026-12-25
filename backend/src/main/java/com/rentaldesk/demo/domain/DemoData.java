package com.rentaldesk.demo.domain;

import com.rentaldesk.booking.domain.BookingSource;
import com.rentaldesk.booking.domain.BookingStatus;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/** The fictional content of the demo shop. Days count from the day of the reset. */
final class DemoData {

  static final List<Stock> ITEMS =
      List.of(
          unique("camera", "Full Frame Camera Body", "CAM", 3, "2500.00", "15000.00", 4),
          unique("mirrorless", "Mirrorless Camera Body", "MIR", 2, "2200.00", "12000.00", 4),
          unique("lens", "Standard Zoom Lens 24-70mm", "LENS", 2, "1200.00", "8000.00", 4),
          unique("speaker", "Powered Speaker 15 inch", "SPK", 4, "800.00", "3000.00", 2),
          unique("mixer", "Audio Mixer 10 Channel", "MIX", 2, "600.00", "2000.00", 2),
          unique("led", "Studio LED Light 60W", "LED", 3, "500.00", "2500.00", 2),
          bulk("microphone", "Wireless Microphone", 12, "150.00", "500.00", 1),
          bulk("parlight", "LED Par Light", 20, "120.00", "400.00", 2),
          bulk("chair", "Banquet Chair", 200, "15.00", "20.00", 6),
          bulk("table", "Folding Table 6 ft", 40, "60.00", "100.00", 6));

  static final List<Person> CUSTOMERS =
      List.of(
          new Person("Aarav Sharma", "aarav@example.com"),
          new Person("Meera Nair", "meera@example.com"),
          new Person("Kabir Studio", "kabir.studio@example.com"),
          new Person("Ananya Events", "ananya.events@example.com"),
          new Person("Rohan Mehta", "rohan@example.com"),
          new Person("Isha Verma", "isha@example.com"),
          new Person("Sunrise Weddings", "sunrise.weddings@example.com"),
          new Person("Dev Patel", "dev@example.com"));

  private static final int HISTORY_BLOCKS = 6;
  private static final int BLOCK_DAYS = 30;
  private static final int HISTORY_END = -10;
  private static final int FIRST_HISTORY_KEY = 11;
  private static final int PICKS_COLUMN = 8;

  private DemoData() {}

  /** An item. The tag prefix is null for a BULK item. */
  record Stock(
      String key,
      String name,
      String tagPrefix,
      int quantity,
      BigDecimal rate,
      BigDecimal deposit,
      int bufferHours) {

    boolean isUnique() {
      return tagPrefix != null;
    }
  }

  record Person(String name, String email) {}

  /** An item of a booking. Tags are empty for a BULK item and for a quote. */
  record Pick(String item, int quantity, List<String> tags) {}

  record Damage(String note, BigDecimal charge) {}

  /**
   * A booking.
   *
   * @param customer position in {@link #CUSTOMERS}
   * @param depositPaid whether the deposit was paid with the advance
   * @param late whether the items came back one day late
   * @param damage damage of the first item, or null
   */
  record Rental(
      String key,
      BookingStatus status,
      BookingSource source,
      int customer,
      int firstDay,
      int lastDay,
      boolean depositPaid,
      boolean late,
      Damage damage,
      List<Pick> picks) {}

  static List<Rental> rentals() {
    List<Rental> rentals = new ArrayList<>(currentRentals());
    rentals.addAll(history());
    return rentals;
  }

  /** Key, status, source, customer, first and last day, deposit, return, items. */
  private static final String CURRENT =
      """
      b01 QUOTE       ENQUIRY 0  9 11 open -    speaker:2 mixer:1
      b02 QUOTE       PUBLIC  3  5  6 open -    chair:100 table:10
      b03 HOLD        STAFF   2  3  5 open -    camera:CAM-01
      b04 CONFIRMED   STAFF   1  0  2 paid -    mirrorless:MIR-01
      b05 CONFIRMED   STAFF   6  1  3 open -    microphone:6 parlight:8
      b06 HANDED_OVER STAFF   3 -1  1 paid -    chair:60 table:8
      b07 HANDED_OVER STAFF   4 -4 -2 paid -    speaker:SPK-01,SPK-02 mixer:MIX-01
      b08 HANDED_OVER STAFF   5 -3 -1 paid -    lens:LENS-01
      b09 CONFIRMED   STAFF   2  0  1 paid -    lens:LENS-01
      b10 RETURNED    STAFF   7 -6 -4 paid late camera:CAM-02
      b23 CANCELLED   STAFF   1  2  3 open -    led:LED-01,LED-02
      b24 EXPIRED     STAFF   7  4  5 open -    camera:CAM-03
      """;

  private static List<Rental> currentRentals() {
    return CURRENT.lines().map(line -> rental(line.split("\\s+"))).toList();
  }

  /** Closed bookings, two in each of the six blocks of 30 days before today minus ten days. */
  private static List<Rental> history() {
    List<List<Pick>> picks =
        List.of(
            List.of(units("camera", "CAM-01"), units("lens", "LENS-01")),
            List.of(pick("chair", 120), pick("table", 20)),
            List.of(units("speaker", "SPK-01", "SPK-02"), units("mixer", "MIX-01")),
            List.of(units("mirrorless", "MIR-01")),
            List.of(units("led", "LED-01", "LED-02"), pick("microphone", 4)),
            List.of(pick("chair", 150)),
            List.of(units("camera", "CAM-02", "CAM-03")),
            List.of(units("speaker", "SPK-03", "SPK-04"), pick("parlight", 10)),
            List.of(units("mirrorless", "MIR-02"), units("lens", "LENS-02")),
            List.of(pick("chair", 180), pick("table", 30)),
            List.of(units("camera", "CAM-01")),
            List.of(units("speaker", "SPK-01"), pick("microphone", 6)));
    return IntStream.range(0, HISTORY_BLOCKS * 2)
        .mapToObj(index -> {
          boolean second = index % 2 == 1;
          int blockEnd = HISTORY_END - index / 2 * BLOCK_DAYS;
          int firstDay = second ? blockEnd - 13 : blockEnd - 27;
          return new Rental(
              "b" + (FIRST_HISTORY_KEY + index),
              BookingStatus.CLOSED,
              BookingSource.STAFF,
              index % CUSTOMERS.size(),
              firstDay,
              second ? firstDay + 1 : firstDay + 2,
              true,
              index % 5 == 2,
              index % 6 == 3
                  ? new Damage("Lens mount cover missing", new BigDecimal("750.00"))
                  : null,
              picks.get(index));
        })
        .toList();
  }

  private static Rental rental(String[] cells) {
    List<Pick> picks = Arrays.stream(cells).skip(PICKS_COLUMN).map(DemoData::pick).toList();
    boolean late = "late".equals(cells[7]);
    return new Rental(
        cells[0],
        BookingStatus.valueOf(cells[1]),
        BookingSource.valueOf(cells[2]),
        Integer.parseInt(cells[3]),
        Integer.parseInt(cells[4]),
        Integer.parseInt(cells[5]),
        "paid".equals(cells[6]),
        late,
        late ? new Damage("Scratch on the display", new BigDecimal("1500.00")) : null,
        picks);
  }

  /** Reads {@code chair:60} as a quantity and {@code lens:LENS-01} as a list of units. */
  private static Pick pick(String text) {
    String[] parts = text.split(":");
    return parts[1].matches("\\d+")
        ? pick(parts[0], Integer.parseInt(parts[1]))
        : units(parts[0], parts[1].split(","));
  }

  private static Pick pick(String item, int quantity) {
    return new Pick(item, quantity, List.of());
  }

  private static Pick units(String item, String... tags) {
    return new Pick(item, tags.length, List.of(tags));
  }

  private static Stock unique(
      String key, String name, String prefix, int units, String rate, String deposit, int buffer) {
    return new Stock(
        key, name, prefix, units, new BigDecimal(rate), new BigDecimal(deposit), buffer);
  }

  private static Stock bulk(
      String key, String name, int quantity, String rate, String deposit, int buffer) {
    return new Stock(
        key, name, null, quantity, new BigDecimal(rate), new BigDecimal(deposit), buffer);
  }
}
