package com.rentaldesk.quote.domain;

import com.rentaldesk.availability.domain.AvailabilityService;
import com.rentaldesk.booking.domain.PricingCalculator;
import com.rentaldesk.catalogue.domain.CatalogueService;
import com.rentaldesk.catalogue.domain.Item;
import com.rentaldesk.catalogue.domain.StockedItem;
import com.rentaldesk.common.domain.Money;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.common.infra.TransactionRetry;
import com.rentaldesk.customer.domain.Customer;
import com.rentaldesk.customer.domain.CustomerService;
import com.rentaldesk.quote.domain.CatalogueMatcher.Match;
import com.rentaldesk.quote.domain.ContactExtractor.Contacts;
import com.rentaldesk.quote.domain.EnquiryResult.CustomerInfo;
import com.rentaldesk.quote.domain.EnquiryResult.ItemInfo;
import com.rentaldesk.quote.domain.EnquiryResult.Line;
import com.rentaldesk.quote.domain.EnquiryResult.Mode;
import com.rentaldesk.quote.domain.ParsedEnquiry.Ambiguity;
import com.rentaldesk.quote.domain.ParsedEnquiry.Field;
import com.rentaldesk.quote.domain.ParsedEnquiry.ParsedItem;
import com.rentaldesk.quote.infra.EnquiryRepository;
import com.rentaldesk.quote.infra.EnquiryRepository.Enquiry;
import com.rentaldesk.tenant.domain.ShopService;
import com.rentaldesk.tenant.domain.Tenant;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns a pasted text into lines, dates and prices for review. It books nothing. No transaction is
 * open while the model works.
 */
@Service
@RequiredArgsConstructor
public class EnquiryService {

  private static final int MAX_LINES = 20;
  private static final int MAX_AMBIGUITIES = 20;
  private static final int MAX_QUANTITY = 100_000;

  private final EnquiryReader reader;
  private final CatalogueMatcher matcher;
  private final EnquiryRepository enquiries;
  private final CatalogueService catalogue;
  private final AvailabilityService availability;
  private final CustomerService customers;
  private final ShopService shops;
  private final TransactionRetry transactions;
  private final TimeSource time;
  private final JsonMapper json;

  /** A wish with its match before prices are known. */
  private record Wish(String phrase, int quantity, Match match) {

    Object key() {
      return match.best().<Object>map(ItemCandidate::itemId).orElse(phrase);
    }

    Wish plus(Wish other) {
      Match better = match.status().compareTo(other.match.status()) <= 0 ? match : other.match;
      return new Wish(phrase, Math.min(MAX_QUANTITY, quantity + other.quantity), better);
    }
  }

  public EnquiryResult parse(String text) {
    Instant now = time.now();
    Tenant shop = shops.current();
    Contacts contacts = ContactExtractor.extract(text);
    EnquiryReader.Reading reading = reader.read(contacts.maskedText(), shop.localDate(now), shop);
    ParsedEnquiry parsed = reading.enquiry();

    List<Ambiguity> ambiguities = new ArrayList<>(parsed.ambiguities());
    EnquiryDates dates = EnquiryDates.check(parsed, shop, now, ambiguities);
    Integer days =
        dates.period() == null ? null : PricingCalculator.rentalDays(dates.period(), shop.zone());
    List<Line> lines = lines(wishes(parsed.items(), ambiguities), dates, days, ambiguities);

    UUID id = UUID.randomUUID();
    Enquiry enquiry =
        new Enquiry(
            id,
            text,
            json.writeValueAsString(parsed),
            reading.fallbackReason() == null,
            reading.fallbackReason() == null ? null : reading.fallbackReason().name());
    transactions.run(() -> enquiries.save(enquiry, now));

    return new EnquiryResult(
        id,
        reading.fallbackReason() == null ? Mode.AI : Mode.FALLBACK,
        reading.fallbackReason(),
        new CustomerInfo(
            parsed.customerName(),
            contacts.phone(),
            contacts.email(),
            customers.findByPhone(contacts.phone()).map(Customer::getId).orElse(null)),
        dates.start(),
        dates.end(),
        dates.period() == null ? null : dates.period().startAt(),
        dates.period() == null ? null : dates.period().endAt(),
        days,
        lines,
        ambiguities.stream().limit(MAX_AMBIGUITIES).toList(),
        sum(lines, Line::lineTotal),
        days == null ? null : sum(lines, EnquiryService::lineDeposit),
        days != null && !lines.isEmpty() && ambiguities.isEmpty());
  }

  /** Matches the phrases, drops words that are no items and merges lines of the same item. */
  private List<Wish> wishes(List<ParsedItem> items, List<Ambiguity> ambiguities) {
    Map<Object, Wish> wishes = new LinkedHashMap<>();
    for (ParsedItem item : items) {
      Match match = matcher.match(item.phrase(), item.catalogueName());
      if (item.fromArticle() && !match.isSure()) {
        continue;
      }
      Wish wish = new Wish(item.phrase(), item.quantity(), match);
      wishes.merge(wish.key(), wish, Wish::plus);
    }
    if (wishes.isEmpty()) {
      ambiguities.add(new Ambiguity(Field.ITEM, null, "No items with a quantity were found."));
    }
    if (wishes.size() > MAX_LINES) {
      ambiguities.add(
          new Ambiguity(Field.OTHER, null, "Only the first " + MAX_LINES + " items are listed."));
    }
    return wishes.values().stream().limit(MAX_LINES).toList();
  }

  private List<Line> lines(
      List<Wish> wishes, EnquiryDates dates, Integer days, List<Ambiguity> ambiguities) {
    Map<UUID, StockedItem> items =
        catalogue.find(
            wishes.stream()
                .flatMap(wish -> wish.match().best().stream())
                .map(ItemCandidate::itemId)
                .toList());
    List<Line> lines = new ArrayList<>();
    for (int index = 0; index < wishes.size(); index++) {
      Wish wish = wishes.get(index);
      StockedItem item =
          wish.match().best().map(ItemCandidate::itemId).map(items::get).orElse(null);
      Integer free =
          item == null || days == null ? null : availability.freeQuantity(item, dates.period());
      addQuestions(wish, index, free, ambiguities);
      lines.add(line(wish, item, free, days));
    }
    return lines;
  }

  private static void addQuestions(
      Wish wish, int index, Integer free, List<Ambiguity> ambiguities) {
    if (wish.match().status() == MatchStatus.UNMATCHED) {
      ambiguities.add(
          new Ambiguity(
              Field.ITEM, index, "\"" + wish.phrase() + "\" was not found in the catalogue."));
    } else if (wish.match().status() == MatchStatus.NEEDS_CONFIRMATION) {
      ambiguities.add(
          new Ambiguity(Field.ITEM, index, "Check which item \"" + wish.phrase() + "\" means."));
    }
    if (free != null && wish.quantity() > free) {
      ambiguities.add(
          new Ambiguity(
              Field.QUANTITY,
              index,
              "Only " + free + " of " + wish.quantity() + " are free on these dates."));
    }
  }

  private static Line line(Wish wish, StockedItem stocked, Integer free, Integer days) {
    ItemInfo info = null;
    BigDecimal total = null;
    if (stocked != null) {
      Item item = stocked.item();
      info =
          new ItemInfo(
              item.getId(), item.getName(), item.getKind(), item.getDailyRate(), item.getDeposit());
      if (days != null) {
        total =
            Money.round(
                item.getDailyRate().multiply(BigDecimal.valueOf((long) wish.quantity() * days)));
      }
    }
    return new Line(
        wish.phrase(),
        wish.quantity(),
        wish.match().status(),
        info,
        wish.match().candidates(),
        free,
        total);
  }

  private static BigDecimal lineDeposit(Line line) {
    return line.item() == null
        ? null
        : Money.round(line.item().deposit().multiply(BigDecimal.valueOf(line.quantity())));
  }

  private static BigDecimal sum(List<Line> lines, Function<Line, BigDecimal> amount) {
    return lines.stream().map(amount).filter(Objects::nonNull).reduce(BigDecimal::add).orElse(null);
  }
}
