# 0001. PostgreSQL guarantees unit reservations

Status: accepted  
Date: 2026-12-25

## Context

The product promises that one unit is never booked twice for overlapping dates. Checks in application code fail under concurrency or when a new code path forgets them.

## Decision

Use PostgreSQL. Store each reservation of a unit as a `tstzrange` and add an exclusion constraint on `(unit_id WITH =, period WITH &&) WHERE (active)`. Periods are half open and include the buffer after the rental.

## Alternatives considered

- Check and insert in application code: loses to a race.
- Serializable isolation: correct, but every transaction needs retries, and the rule stays invisible in the schema.
- One row per unit and day with a unique key: simple, but it cannot express hours or buffers.

## Consequences

- The rule holds for every client of the database, including scripts.
- The database is not interchangeable.
- Counted stock cannot use this constraint, see ADR 0002.
