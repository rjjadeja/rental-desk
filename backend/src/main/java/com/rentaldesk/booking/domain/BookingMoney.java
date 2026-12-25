package com.rentaldesk.booking.domain;

import com.rentaldesk.ledger.domain.LedgerService;
import com.rentaldesk.ledger.domain.Settlement;
import com.rentaldesk.ledger.domain.SettlementCalculator;
import com.rentaldesk.ledger.domain.SettlementInput;
import com.rentaldesk.ledger.domain.SettlementInput.Phase;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Settlement figures of a booking, always calculated from the ledger. */
@Component
@RequiredArgsConstructor
public class BookingMoney {

  private final LedgerService ledger;

  public Settlement settlement(Booking booking) {
    return SettlementCalculator.settle(
        new SettlementInput(
            phase(booking.getStatus()),
            booking.getRentalTotal(),
            ledger.sums(booking.getId()),
            booking.getDepositApplied(),
            booking.getWrittenOff()));
  }

  private static Phase phase(BookingStatus status) {
    return switch (status) {
      case RETURNED -> Phase.SETTLING;
      case CANCELLED, EXPIRED -> Phase.VOID;
      default -> Phase.OPEN;
    };
  }
}
