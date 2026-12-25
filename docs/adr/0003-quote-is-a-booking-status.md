# 0003. A quote is a booking that reserves nothing

Status: accepted  
Date: 2026-12-25

## Context

Quotes and bookings share customer, dates, lines and prices. A quote also has a source text and a validity date. Many quotes are never accepted.

## Decision

Store a quote as a booking in status `QUOTE` plus a `quote` row that shares its primary key. It creates no reservation. Accepting it checks stock and moves it to `HOLD`. A quote can also be cancelled, so that a shop can decline a public request.

## Alternatives considered

- Separate quote and quote line tables: duplicates pricing and copies rows on acceptance.
- Reserve stock for quotes: one visitor could block the whole stock through the public page.

## Consequences

- One id and one screen from request to settlement.
- Accepting can fail because someone else was faster. The quote shows current availability to make that visible early.
