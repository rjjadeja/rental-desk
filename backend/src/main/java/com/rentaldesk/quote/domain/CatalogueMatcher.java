package com.rentaldesk.quote.domain;

import com.rentaldesk.quote.infra.EnquiryRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Finds the item behind the wording of a customer. */
@Component
@RequiredArgsConstructor
class CatalogueMatcher {

  static final BigDecimal SURE = new BigDecimal("0.60");

  private static final BigDecimal POSSIBLE = new BigDecimal("0.35");
  private static final BigDecimal CLEAR_LEAD = new BigDecimal("0.10");
  private static final int MAX_CANDIDATES = 5;

  private final EnquiryRepository enquiries;

  /** The candidates, best first. They are empty when nothing fits. */
  record Match(MatchStatus status, List<ItemCandidate> candidates) {

    Optional<ItemCandidate> best() {
      return candidates.stream().findFirst();
    }

    boolean isSure() {
      return best().filter(candidate -> candidate.score().compareTo(SURE) >= 0).isPresent();
    }
  }

  /**
   * Matches a phrase.
   *
   * @param hint a name proposed by the model, or null; ignored when the shop has no such item
   */
  Match match(String phrase, String hint) {
    String clean = phrase.replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    List<ItemCandidate> possible =
        enquiries.bestMatches(clean, MAX_CANDIDATES).stream()
            .filter(candidate -> candidate.score().compareTo(POSSIBLE) >= 0)
            .toList();
    return Optional.ofNullable(hint)
        .flatMap(name -> enquiries.named(name.strip(), clean))
        .map(named -> hinted(named, possible))
        .orElseGet(() -> new Match(status(possible), possible));
  }

  private static Match hinted(ItemCandidate named, List<ItemCandidate> possible) {
    MatchStatus status =
        named.score().compareTo(POSSIBLE) >= 0
            ? MatchStatus.MATCHED
            : MatchStatus.NEEDS_CONFIRMATION;
    List<ItemCandidate> candidates =
        Stream.concat(
                Stream.of(named),
                possible.stream().filter(other -> !other.itemId().equals(named.itemId())))
            .limit(MAX_CANDIDATES)
            .toList();
    return new Match(status, candidates);
  }

  private static MatchStatus status(List<ItemCandidate> possible) {
    if (possible.isEmpty()) {
      return MatchStatus.UNMATCHED;
    }
    BigDecimal best = possible.getFirst().score();
    boolean clear =
        possible.size() == 1 || best.subtract(possible.get(1).score()).compareTo(CLEAR_LEAD) >= 0;
    return best.compareTo(SURE) >= 0 && clear
        ? MatchStatus.MATCHED
        : MatchStatus.NEEDS_CONFIRMATION;
  }
}
