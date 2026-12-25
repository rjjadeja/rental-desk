# 0002. Lock item rows in database order for every reservation

Status: accepted  
Date: 2026-12-25

## Context

Counted stock is a sum, which no constraint can check. A booking can contain several items, so locks taken in different orders can deadlock. Concurrent inserts into an exclusion constraint can also deadlock on a single unit, because each transaction waits for the other's uncommitted row.

## Decision

Before adding or lengthening reservations, lock all item rows of the booking, both kinds, with one statement: `ORDER BY id FOR NO KEY UPDATE`. Read availability in the next statement under `READ COMMITTED`. The full order is shop, idempotency record, booking, items, reservations. Free quantity is the total minus the highest quantity reserved at any one moment.

## Alternatives considered

- Lock only counted items: leaves the deadlock on units and rejects a request although another unit is free.
- `FOR UPDATE`: also blocks foreign key checks of transactions that only create quotes.
- Sorting ids in Java: `UUID.compareTo` orders differently from PostgreSQL.
- Sum of all overlapping reservations: simpler, but rejects bookings that fit.

## Consequences

- Bookings of the same item are processed one after another. Each takes milliseconds, which is fine for one shop.
- Every new code path must follow the order. Only the availability module may write reservations.
