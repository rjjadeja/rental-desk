package com.rentaldesk.ledger.domain;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Everything the settlement depends on.
 *
 * @param phase where the booking stands
 * @param sums sum of the ledger entries per type; a missing type counts as zero
 */
public record SettlementInput(
    Phase phase,
    BigDecimal rentalTotal,
    Map<PaymentType, BigDecimal> sums,
    BigDecimal depositApplied,
    BigDecimal writtenOff) {

  /** How the booking status changes the figures. */
  public enum Phase {
    /** Nothing to settle yet, or settled already. */
    OPEN,
    /** Items are back and the deposit is waiting to be settled. */
    SETTLING,
    /** Cancelled or expired: nothing more is owed. */
    VOID
  }

  BigDecimal sum(PaymentType type) {
    return sums.getOrDefault(type, BigDecimal.ZERO);
  }
}
