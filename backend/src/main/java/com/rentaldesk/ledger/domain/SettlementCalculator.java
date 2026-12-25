package com.rentaldesk.ledger.domain;

import com.rentaldesk.common.domain.Money;
import com.rentaldesk.ledger.domain.SettlementInput.Phase;
import java.math.BigDecimal;

/** Works out what is owed, what the deposit covers and what goes back. */
public final class SettlementCalculator {

  private SettlementCalculator() {}

  public static Settlement settle(SettlementInput in) {
    BigDecimal rentalPaid =
        in.sum(PaymentType.ADVANCE)
            .add(in.sum(PaymentType.BALANCE))
            .subtract(in.sum(PaymentType.RENTAL_REFUND));
    BigDecimal lateFee = in.sum(PaymentType.LATE_FEE);
    BigDecimal damage = in.sum(PaymentType.DAMAGE_DEDUCTION);
    BigDecimal totalDue =
        in.phase() == Phase.VOID ? rentalPaid : in.rentalTotal().add(lateFee).add(damage);
    BigDecimal outstanding =
        Money.positivePart(
            totalDue.subtract(rentalPaid).subtract(in.depositApplied()).subtract(in.writtenOff()));
    BigDecimal depositHeld =
        in.sum(PaymentType.DEPOSIT_IN)
            .subtract(in.sum(PaymentType.DEPOSIT_REFUND))
            .subtract(in.depositApplied());
    boolean settling = in.phase() == Phase.SETTLING;
    BigDecimal toApply = settling ? depositHeld.min(outstanding) : BigDecimal.ZERO;
    BigDecimal toRefund = settling ? depositHeld.subtract(toApply) : BigDecimal.ZERO;
    BigDecimal shortfall = settling ? outstanding.subtract(toApply) : BigDecimal.ZERO;
    return new Settlement(
        Money.round(in.rentalTotal()),
        Money.round(lateFee),
        Money.round(damage),
        Money.round(totalDue),
        Money.round(rentalPaid),
        outstanding,
        Money.round(in.sum(PaymentType.DEPOSIT_IN)),
        Money.round(in.sum(PaymentType.DEPOSIT_REFUND)),
        Money.round(in.depositApplied()),
        Money.round(depositHeld),
        Money.round(toApply),
        Money.round(toRefund),
        Money.round(shortfall),
        Money.round(in.writtenOff()));
  }
}
