# 0011. Jobs tolerate a sleeping host

Status: accepted  
Date: 2026-12-25

## Context

Holds expire and the demo shop resets on a schedule, but the free host stops the application when it is idle.

## Decision

Treat jobs as cleanup, not as the source of truth. Requests check deadlines themselves, and stale holds of the requested items are expired before a new reservation. All jobs also run at startup. The demo shop resets when the last reset is at least 6 hours old. Jobs lock one booking at a time and skip rows that are in use.

## Alternatives considered

- Keep the host awake with pings: uses up the free hours.
- External scheduler: one more dependency for no gain in correctness.

## Consequences

- Lists can show an expired hold for up to a minute.
- Tests can control time through one clock.
