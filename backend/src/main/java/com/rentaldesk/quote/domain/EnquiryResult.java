package com.rentaldesk.quote.domain;

import com.rentaldesk.ai.domain.FallbackReason;
import com.rentaldesk.catalogue.domain.ItemKind;
import com.rentaldesk.quote.domain.ParsedEnquiry.Ambiguity;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** A read enquiry, matched to the catalogue, for a person to review. */
@Schema(name = "EnquiryParseResult")
public record EnquiryResult(
    UUID enquiryId,
    Mode mode,
    FallbackReason fallbackReason,
    CustomerInfo customer,
    LocalDate startDate,
    LocalDate endDate,
    Instant startAt,
    Instant endAt,
    Integer rentalDays,
    List<Line> lines,
    List<Ambiguity> ambiguities,
    BigDecimal rentalTotal,
    BigDecimal depositTotal,
    boolean quotable) {

  /** Who has read the text. */
  public enum Mode {
    AI,
    FALLBACK
  }

  /** What the text tells about the customer. */
  @Schema(name = "EnquiryCustomer")
  public record CustomerInfo(String name, String phone, String email, UUID existingCustomerId) {}

  /** One wish with its best match. Quantity and total are null when dates or item are unknown. */
  @Schema(name = "EnquiryLine")
  public record Line(
      String phrase,
      int quantity,
      MatchStatus matchStatus,
      ItemInfo item,
      List<ItemCandidate> candidates,
      Integer availableQuantity,
      BigDecimal lineTotal) {}

  /** The matched item. */
  @Schema(name = "EnquiryItem")
  public record ItemInfo(
      UUID itemId, String name, ItemKind kind, BigDecimal dailyRate, BigDecimal deposit) {}
}
