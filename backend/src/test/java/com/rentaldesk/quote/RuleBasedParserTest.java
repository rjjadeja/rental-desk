package com.rentaldesk.quote;

import static org.assertj.core.api.Assertions.assertThat;

import com.rentaldesk.quote.domain.ContactExtractor;
import com.rentaldesk.quote.domain.ParsedEnquiry;
import com.rentaldesk.quote.domain.ParsedEnquiry.Field;
import com.rentaldesk.quote.domain.RuleBasedParser;
import java.time.LocalDate;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class RuleBasedParserTest {

  /** A Tuesday. */
  private static final LocalDate TODAY = LocalDate.of(2027, 1, 5);

  private final RuleBasedParser parser = new RuleBasedParser();

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          2 speakers and a mixer from 14th to 16th for a wedding|2027-01-14|2027-01-16|2 speakers, 1 mixer, 1 wedding
          100 chairs and 10 folding tables this saturday for 2 days|2027-01-09|2027-01-10|100 chairs, 10 folding tables
          two projectors 3 feb to 4 feb | 2027-02-03 | 2027-02-04 | 2 projectors
          a dozen chairs and 3x led lights 14-16 jan | 2027-01-14 | 2027-01-16 | 12 chairs, 3 led lights
          5 mics jan 14 to 16 | 2027-01-14 | 2027-01-16 | 5 mics
          5 mics 14 till 16 | 2027-01-14 | 2027-01-16 | 5 mics
          5 mics from 30 jan to 2 feb | 2027-01-30 | 2027-02-02 | 5 mics
          5 mics 30 to 2 feb | 2027-01-30 | 2027-02-02 | 5 mics
          5 mics from 4 jan to 6 jan | 2028-01-04 | 2028-01-06 | 5 mics
          5 mics from 28 dec to 2 jan | 2027-12-28 | 2028-01-02 | 5 mics
          2 lenses 14/01 to 16/01 | 2027-01-14 | 2027-01-16 | 2 lenses
          2 lenses 14/01/2027 to 16/01/2027 | 2027-01-14 | 2027-01-16 | 2 lenses
          2 lenses 2027-01-14 to 2027-01-16 | 2027-01-14 | 2027-01-16 | 2 lenses
          2 lenses today for 3 days | 2027-01-05 | 2027-01-07 | 2 lenses
          2 lenses tomorrow till friday | 2027-01-06 | 2027-01-08 | 2 lenses
          2 lenses day after tomorrow for one day | 2027-01-07 | 2027-01-07 | 2 lenses
          1 mixer 10 channel; 2 speakers from friday to sunday|2027-01-08|2027-01-10|1 mixer 10 channel, 2 speakers
          """)
  void readsDatesAndQuantities(String text, LocalDate start, LocalDate end, String items) {
    ParsedEnquiry enquiry = parser.parse(text, TODAY);

    assertThat(enquiry.startDate()).isEqualTo(start);
    assertThat(enquiry.endDate()).isEqualTo(end);
    assertThat(items(enquiry)).isEqualTo(items);
    assertThat(enquiry.ambiguities()).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          a camera tomorrow | 2027-01-06 | 2027-01-06 | 1 camera
          looking for a mixer for a party on 20/02|2027-02-20|2027-02-20|1 mixer, 1 party
          2 speakers on 14th | 2027-01-14 | 2027-01-14 | 2 speakers
          2 speakers on 3rd | 2027-02-03 | 2027-02-03 | 2 speakers
          2 speakers saturday | 2027-01-09 | 2027-01-09 | 2 speakers
          2 speakers next saturday for 2 days | 2027-01-16 | 2027-01-17 | 2 speakers
          """)
  void asksWhenDatesAreNotCertain(String text, LocalDate start, LocalDate end, String items) {
    ParsedEnquiry enquiry = parser.parse(text, TODAY);

    assertThat(enquiry.startDate()).isEqualTo(start);
    assertThat(enquiry.endDate()).isEqualTo(end);
    assertThat(items(enquiry)).isEqualTo(items);
    assertThat(enquiry.ambiguities()).extracting("field").containsExactly(Field.DATES);
  }

  @ParameterizedTest
  @ValueSource(strings = {"do you have speakers?", "hello", "2 31/02 !!", "????"})
  void survivesTextWithoutUsableDates(String text) {
    ParsedEnquiry enquiry = parser.parse(text, TODAY);

    assertThat(enquiry.startDate()).isNull();
    assertThat(enquiry.endDate()).isNull();
    assertThat(enquiry.ambiguities()).extracting("field").contains(Field.DATES);
  }

  @Test
  void aNumberWithoutDatesIsNoRange() {
    assertThat(items(parser.parse("10 to 12 chairs tomorrow", TODAY))).contains("12 chairs");
  }

  @ParameterizedTest
  @CsvSource({
    "'2 mics tomorrow, my name is Priya Rao and thanks', Priya Rao",
    "'Hi this is Rakesh, 2 mics tomorrow', Rakesh",
    "'2 mics tomorrow. Regards, J. Doe', J",
    "'I am looking for 2 mics tomorrow', ",
    "'2 mics tomorrow', "
  })
  void findsTheName(String text, String name) {
    assertThat(parser.parse(text, TODAY).customerName()).isEqualTo(name);
  }

  @ParameterizedTest
  @CsvSource({
    "'2 speakers 14th, Rakesh 9800000000', 9800000000, ",
    "'call +91 98000 00000 or a.b@example.com', +91 98000 00000, a.b@example.com",
    "'98000-00000 please', 98000-00000, ",
    "'2 lenses 2027-01-14 to 2027-01-16', , ",
    "'2 lenses 2027-01-14 to 2027-01-16 call 9800000000', 9800000000, ",
    "'100 chairs 14-16', , "
  })
  void findsAndHidesContacts(String text, String phone, String email) {
    ContactExtractor.Contacts contacts = ContactExtractor.extract(text);

    assertThat(contacts.phone()).isEqualTo(phone);
    assertThat(contacts.email()).isEqualTo(email);
    if (phone != null) {
      assertThat(contacts.maskedText()).contains("[PHONE]").doesNotContain(phone);
    }
    if (email != null) {
      assertThat(contacts.maskedText()).contains("[EMAIL]").doesNotContain(email);
    }
    if (phone == null && email == null) {
      assertThat(contacts.maskedText()).isEqualTo(text);
    }
  }

  private static String items(ParsedEnquiry enquiry) {
    return enquiry.items().stream()
        .map(item -> item.quantity() + " " + item.phrase())
        .collect(Collectors.joining(", "));
  }
}
