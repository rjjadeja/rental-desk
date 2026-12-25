package com.rentaldesk.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.rentaldesk.ledger.domain.PaymentType;
import com.rentaldesk.ledger.domain.Settlement;
import com.rentaldesk.ledger.domain.SettlementCalculator;
import com.rentaldesk.ledger.domain.SettlementInput;
import com.rentaldesk.ledger.domain.SettlementInput.Phase;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SettlementCalculatorTest {

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "A, 1500.00, 0.00, 5900.00, 5900.00, 2100.00, 0.00",
    "B, 5000.00, 0.00, 9400.00, 8000.00, 0.00, 1400.00",
    "B paid, 5000.00, 1400.00, 8000.00, 8000.00, 0.00, 0.00",
    "C, 1500.00, 4400.00, 1500.00, 1500.00, 6500.00, 0.00"
  })
  void settlesTheCasesOfTheDesign(
      String name,
      BigDecimal damage,
      BigDecimal paidAfterReturn,
      String outstanding,
      String fromDeposit,
      String refund,
      String shortfall) {
    Map<PaymentType, BigDecimal> sums = paid();
    sums.merge(PaymentType.BALANCE, paidAfterReturn, BigDecimal::add);
    sums.put(PaymentType.LATE_FEE, new BigDecimal("4400.00"));
    sums.put(PaymentType.DAMAGE_DEDUCTION, damage);

    Settlement settlement = settle(Phase.SETTLING, sums, "0.00", "0.00");

    assertThat(settlement.outstanding()).isEqualTo(outstanding);
    assertThat(settlement.depositToApply()).isEqualTo(fromDeposit);
    assertThat(settlement.depositToRefund()).isEqualTo(refund);
    assertThat(settlement.shortfall()).isEqualTo(shortfall);
  }

  @Test
  void aClosedBookingWithWriteOffOwesNothing() {
    Map<PaymentType, BigDecimal> sums = paid();
    sums.put(PaymentType.LATE_FEE, new BigDecimal("4400.00"));
    sums.put(PaymentType.DAMAGE_DEDUCTION, new BigDecimal("5000.00"));

    Settlement settlement = settle(Phase.OPEN, sums, "8000.00", "1400.00");

    assertThat(settlement.outstanding()).isEqualTo("0.00");
    assertThat(settlement.depositHeld()).isEqualTo("0.00");
    assertThat(settlement.writtenOff()).isEqualTo("1400.00");
  }

  @Test
  void aCancelledBookingOwesOnlyWhatTheShopKeeps() {
    Map<PaymentType, BigDecimal> sums = new EnumMap<>(PaymentType.class);
    sums.put(PaymentType.ADVANCE, new BigDecimal("1650.00"));
    sums.put(PaymentType.RENTAL_REFUND, new BigDecimal("1000.00"));
    sums.put(PaymentType.DEPOSIT_IN, new BigDecimal("8000.00"));
    sums.put(PaymentType.DEPOSIT_REFUND, new BigDecimal("8000.00"));

    Settlement settlement = settle(Phase.VOID, sums, "0.00", "0.00");

    assertThat(settlement.rentalPaid()).isEqualTo("650.00");
    assertThat(settlement.totalDue()).isEqualTo("650.00");
    assertThat(settlement.outstanding()).isEqualTo("0.00");
    assertThat(settlement.depositHeld()).isEqualTo("0.00");
  }

  private static Map<PaymentType, BigDecimal> paid() {
    Map<PaymentType, BigDecimal> sums = new EnumMap<>(PaymentType.class);
    sums.put(PaymentType.ADVANCE, new BigDecimal("1650.00"));
    sums.put(PaymentType.BALANCE, new BigDecimal("4950.00"));
    sums.put(PaymentType.DEPOSIT_IN, new BigDecimal("8000.00"));
    return sums;
  }

  private static Settlement settle(
      Phase phase, Map<PaymentType, BigDecimal> sums, String applied, String writtenOff) {
    return SettlementCalculator.settle(
        new SettlementInput(
            phase,
            new BigDecimal("6600.00"),
            sums,
            new BigDecimal(applied),
            new BigDecimal(writtenOff)));
  }
}
