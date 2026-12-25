# 0008. Late items keep their reservation

Status: accepted  
Date: 2026-12-25

## Context

An item that is late is still out although its reservation has ended. Another customer could book it, and the next booking may already exist.

## Decision

While a booking is overdue, a job moves the end of its reservation to one day ahead plus buffer. For a unit, the end stops at the next reservation. Handover checks that the item is physically back and otherwise refuses. Staff can change the reserved units of a waiting booking. The return sets the end to the real return time plus buffer.

## Alternatives considered

- Leave the reservation alone: the system would offer items that are not in the shop.
- Cancel or move the next booking automatically: a decision about a customer belongs to a person.
- Open ended period: would clash with every later reservation.

## Consequences

- The constraint is never broken and existing bookings keep their place.
- For counted stock, the reserved quantity can exceed the total for some hours. Free quantity is then 0.
