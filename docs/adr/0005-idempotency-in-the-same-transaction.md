# 0005. Idempotency record in the same transaction

Status: accepted  
Date: 2026-12-25

## Context

Clients retry after timeouts, especially while a sleeping server wakes up. A repeated request must not create a second booking or payment and must return the same answer.

## Decision

Require `Idempotency-Key` for requests that create a booking or a ledger entry. Insert the key first, in the same transaction as the work, and store the response before the commit. A concurrent duplicate waits on the unique key. Store only successful responses, for 24 hours. The key is also a unique column on booking and payment.

## Alternatives considered

- Separate transaction for the key: a crash in between leaves a key without work, which needs timeouts and repair.
- Only a unique column: prevents the duplicate but cannot return the original response.
- Storing errors too: a conflict would be repeated although the stock is free again.

## Consequences

- A duplicate holds a connection while it waits, at most 5 seconds.
- Transitions without money entries need no key, because the status check already stops a repetition.
