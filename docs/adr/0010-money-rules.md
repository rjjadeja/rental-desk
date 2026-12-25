# 0010. Calendar day pricing and one settlement formula

Status: accepted  
Date: 2026-12-25

## Context

Shops quote per day, and customers say "14th to 16th". Charges, partial payments and the deposit must lead to one figure that everyone can check.

## Decision

Charge each local calendar day that the rental touches. Charge a late return per started 24 hours after a grace period, with the rule copied to the booking. Keep an append only ledger. At closing, the deposit covers whatever is still owed and the rest is refunded. A remaining shortfall blocks closing unless an owner writes it off. Use `numeric(12,2)` and round half up once per formula.

## Alternatives considered

- Started 24 hour periods for the rental: "14th to 16th" would cost two or three days depending on the hour, and daylight saving would matter.
- Deposit only for late fee and damage: needs a second rule for unpaid rent and gives the same total.

## Consequences

- A short rental over midnight costs two days.
- An amount paid by mistake cannot be reversed yet.
