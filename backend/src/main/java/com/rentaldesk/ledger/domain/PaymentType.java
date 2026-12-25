package com.rentaldesk.ledger.domain;

/** Kind of a ledger entry. Amounts are always positive; the direction says what they mean. */
public enum PaymentType {
  ADVANCE(Direction.IN),
  BALANCE(Direction.IN),
  DEPOSIT_IN(Direction.IN),
  DEPOSIT_REFUND(Direction.OUT),
  RENTAL_REFUND(Direction.OUT),
  LATE_FEE(Direction.CHARGE),
  DAMAGE_DEDUCTION(Direction.CHARGE);

  /** IN and OUT move money. CHARGE raises what the customer owes. */
  public enum Direction {
    IN,
    OUT,
    CHARGE
  }

  private final Direction direction;

  PaymentType(Direction direction) {
    this.direction = direction;
  }

  public Direction direction() {
    return direction;
  }
}
