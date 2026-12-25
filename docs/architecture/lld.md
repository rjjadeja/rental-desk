# Low level design

This document, `schema.md` and `../api/openapi.yaml` are the contract for backend, frontend and tests. Where prose and the OpenAPI file differ on a field, the OpenAPI file wins; where they differ on behaviour, this document wins.

Contents: [1 Modules](#1-modules) · [2 Time, periods and stock](#2-time-periods-and-stock) · [3 Booking lifecycle](#3-booking-lifecycle) · [4 Transactions and locking](#4-transactions-and-locking) · [5 Money](#5-money) · [6 Late returns](#6-late-returns-and-the-next-reservation) · [7 Tenancy and security](#7-tenancy-and-security) · [8 Enquiry parsing](#8-enquiry-parsing) · [9 Photos](#9-photos) · [10 Jobs and demo](#10-scheduled-jobs-and-demo-shop) · [11 Endpoints and errors](#11-endpoints-and-errors) · [12 Frontend](#12-frontend) · [13 Configuration](#13-configuration)

## 1. Modules

Root package `com.rentaldesk`. One package per feature, each with `api` (controllers, request and response records), `domain` (entities, domain services) and `infra` (repositories, clients). Controllers never return entities. A feature calls another feature only through its domain services.

| Package | Responsibility | Main types |
|---|---|---|
| `common` | Problem details, paging, clock, idempotency, audit, rate limits | `ProblemException`, `ErrorCode`, `PageResponse<T>`, `IdempotencyService`, `AuditService`, `RateLimitFilter`, `TransactionRetry` |
| `tenant` | Shop, settings, public shop header, tenant context | `Tenant`, `TenantContext`, `ShopService` |
| `auth` | Signup, sign in, tokens, users | `AppUser`, `RefreshToken`, `TokenService`, `AuthService`, `UserService` |
| `catalogue` | Items and units | `Item`, `ItemUnit`, `CatalogueService` |
| `customer` | Customers, phone matching | `Customer`, `CustomerService` |
| `availability` | Every read and write of reservation tables | `AvailabilityService`, `ReservationService`, `ReservationRepository`, `ReservationMaintenance` |
| `quote` | Enquiry parsing flow, quote creation and acceptance | `Quote`, `Enquiry`, `EnquiryService`, `QuoteService`, `CatalogueMatcher`, `RuleBasedParser` |
| `booking` | Lifecycle and pricing | `Booking`, `BookingLine`, `BookingService`, `BookingStateMachine`, `PricingCalculator` |
| `ledger` | Payments, damage, photos, settlement | `Payment`, `DamageReport`, `LedgerService`, `LateFeeCalculator`, `SettlementCalculator`, `PhotoStore` |
| `report` | Read only reports | `ReportService` |
| `ai` | Provider interface and call log | `LlmClient`, `GeminiClient`, `GroqClient`, `OllamaClient`, `AiGateway` |
| `demo` | Seed and reset | `DemoSeeder`, `DemoResetJob` |

```mermaid
flowchart TD
    quote --> booking
    quote --> ai
    quote --> availability
    booking --> availability
    booking --> ledger
    booking --> customer
    availability --> catalogue
    report --> booking
    report --> ledger
    report --> availability
    demo --> booking
    auth --> tenant
    catalogue --> tenant
    customer --> tenant
    booking --> common
    ledger --> common
```

Pure classes, with no Spring or database dependency, so that they can be unit tested directly:

```java
record RentalPeriod(Instant startAt, Instant endAt) {}
final class PricingCalculator {
    static int rentalDays(RentalPeriod p, ZoneId zone);
    static Totals price(List<PricedLine> lines, int days, BigDecimal advancePercent); // dailyTotal, rentalTotal, depositTotal, advanceDue
}
final class LateFeeCalculator {
    static int lateDays(Instant endAt, Instant returnedAt, int graceMinutes);
    static BigDecimal fee(LateFeeRule rule, BigDecimal dailyTotal, int lateDays);
}
final class SettlementCalculator { static Settlement settle(SettlementInput in); }
final class BookingStateMachine { static BookingStatus next(BookingStatus from, BookingAction action); } // throws on an illegal transition
final class RuleBasedParser { ParsedEnquiry parse(String text, LocalDate today); }
```

The reservation tables are not JPA entities. `ReservationRepository` uses `JdbcClient` with the statements in `schema.md`, inside the same transaction as JPA (`JpaTransactionManager` shares the connection). Call `EntityManager.flush()` after saving booking lines and before the first reservation insert.

## 2. Time, periods and stock

### 2.1 Time

1. All code reads the time from an injected `java.time.Clock`, truncated to microseconds. SQL receives it as a parameter.
2. The API uses timestamps with an offset for staff and plain dates for customers and enquiries. A date becomes a timestamp with the shop's `pickupTime` (start) or `returnTime` (end) in the shop timezone.
3. A start is "in the past" when `startAt < now - 15 minutes`. The tolerance allows a customer who is standing at the counter.
4. Limits: `endAt > startAt`; `endAt - startAt <= 90 x 24 h`; `startAt <= now + 365 x 24 h`; at most 20 lines; one line per item.

### 2.2 Rental days

`rentalDays = days from localDate(startAt) to localDate(endAt minus 1 microsecond), both included`, in the shop timezone. Counting calendar days matches how customers speak ("14th to 16th") and is not affected by daylight saving changes.

| Start (local) | End (local) | Rental days |
|---|---|---|
| 14 Jan 10:00 | 16 Jan 18:00 | 3 |
| 14 Jan 10:00 | 14 Jan 18:00 | 1 |
| 14 Jan 22:00 | 15 Jan 02:00 | 2 |
| 14 Jan 10:00 | 16 Jan 00:00 | 2 |

### 2.3 Reserved period and buffer

The reserved period is `[startAt, endAt + bufferHours)`. It is half open: the start is included, the end is not. The buffer always follows the rental. Because a new booking is tested with its own buffer included, both directions are covered.

Item with a 4 hour buffer, reserved 14 Jan 10:00 to 16 Jan 18:00, so the stored period is `[14 Jan 10:00, 16 Jan 22:00)`:

| New booking for the same unit | Tested period | Result |
|---|---|---|
| 16 Jan 21:59 to 17 Jan 18:00 | `[16 Jan 21:59, 17 Jan 22:00)` | Conflict, starts inside the buffer |
| 16 Jan 22:00 to 17 Jan 18:00 | `[16 Jan 22:00, 17 Jan 22:00)` | Accepted, starts exactly at the end of the buffer |
| 13 Jan 10:00 to 14 Jan 06:00 | `[13 Jan 10:00, 14 Jan 10:00)` | Accepted, its buffer ends exactly at the next start |
| 13 Jan 10:00 to 14 Jan 08:00 | `[13 Jan 10:00, 14 Jan 12:00)` | Conflict, no time left for its own buffer |

### 2.4 Stock

| Kind | Usable stock | Free in a period |
|---|---|---|
| `UNIQUE` | Units with `active` and condition other than `NEEDS_REPAIR` | Usable units without an overlapping active reservation (Q2) |
| `BULK` | `total_quantity` | `max(0, total_quantity - peak)`, where peak is the highest quantity reserved at one moment of the period (Q3) |

The peak is used rather than the sum of all overlapping reservations. With 10 chairs, 6 reserved on Monday and 6 on Wednesday, a request for 4 from Monday to Wednesday fits; the sum would wrongly reject it.

Which bookings hold stock:

| Status | Reservation rows |
|---|---|
| `QUOTE` | None. A quote never reserves stock and never appears in availability. |
| `HOLD`, `CONFIRMED` | Active, agreed period plus buffer |
| `HANDED_OVER` | Active; lengthened by the overdue job when late |
| `RETURNED`, `CLOSED` | Active, ending at the real return time plus buffer. They protect the buffer and are the history for reports. |
| `CANCELLED`, `EXPIRED` | Kept with `active = false`. None when the booking was only a quote. |

Unit choice: when `unitIds` is absent, take the first free units ordered by tag. When present, the count must equal `quantity` and each unit must be active, usable and belong to the item, otherwise `UNIT_SELECTION_INVALID`; a chosen unit that is taken gives `RESERVATION_CONFLICT`.

`QUANTITY_EXCEEDS_STOCK` (422) means more than the usable stock, whatever the dates. `RESERVATION_CONFLICT` (409) means the stock exists but is taken for these dates. When a quote is accepted and stock has shrunk since, the answer is `RESERVATION_CONFLICT`.

## 3. Booking lifecycle

A quote is a booking in status `QUOTE` plus one row in `quote` with the same id. `POST /quotes/{id}/accept` and `GET /bookings/{id}` therefore take the same id.

```mermaid
stateDiagram-v2
    [*] --> QUOTE: quote created or public request
    [*] --> HOLD: staff books directly
    QUOTE --> HOLD: accept
    QUOTE --> CANCELLED: declined
    QUOTE --> EXPIRED: validity passes
    HOLD --> CONFIRMED: advance recorded
    HOLD --> CANCELLED: cancel
    HOLD --> EXPIRED: hold deadline passes
    CONFIRMED --> HANDED_OVER: items handed over
    CONFIRMED --> CANCELLED: cancel
    HANDED_OVER --> RETURNED: items returned
    RETURNED --> CLOSED: deposit settled
    CLOSED --> [*]
    CANCELLED --> [*]
    EXPIRED --> [*]
```

### 3.1 Transitions

Every transition not listed is illegal and returns `INVALID_TRANSITION` with `currentStatus`. Both roles may do everything here unless noted.

| From, action, to | Who | Preconditions, in checking order | Reservations | Ledger and other effects |
|---|---|---|---|---|
| none, create quote, `QUOTE` | Any, or a customer through the public page | Period, references, active items, quantity within stock. The public page also checks availability. | None | `quote` row. `valid_until = min(now + quoteValidDays, max(startAt, now + 1 h))`. Rates, deposits, buffer and late fee rule are copied. |
| none, create booking, `HOLD` | Any | As above, and stock free | Inserted | `hold_expires_at = min(now + holdHours, max(startAt, now + 1 h))` |
| `QUOTE`, accept, `HOLD` | Any | `now < valid_until` else `QUOTE_EXPIRED`; items active; stock free | Inserted with the current item buffer | `hold_expires_at` as above. Prices are not recalculated. |
| `HOLD`, confirm, `CONFIRMED` | Any | `now < hold_expires_at` else `HOLD_EXPIRED`; `advanceDue <= amount <= rentalTotal` | Unchanged | `ADVANCE` entry when the amount is above zero |
| `CONFIRMED`, handover, `HANDED_OVER` | Any | `now < end_at` else `RENTAL_PERIOD_ENDED`; full deposit received; no reserved unit is `NEEDS_REPAIR`; units and quantities are physically in the shop (Q6, Q7) | If `now < start_at`, the period starts now (Q8), which may conflict | `handed_over_at = now`. An unpaid balance does not block handover. |
| `HANDED_OVER`, return, `RETURNED` | Any; a late fee override needs `OWNER` | `handed_over_at < returnedAt <= now` | End moves to `returnedAt + buffer`, earlier or later than agreed (Q4, Q5) | `LATE_FEE` entry when the fee is above zero |
| `RETURNED`, close, `CLOSED` | Any; a write off needs `OWNER` | `shortfall = 0`, or a write off; refund method when money goes back | Unchanged | `DEPOSIT_REFUND` entry for `depositToRefund` when above zero; sets `deposit_applied` and `written_off` |
| `QUOTE`, `HOLD` or `CONFIRMED`, cancel, `CANCELLED` | Any | `rentalRefund <= rentalPaid`; refund method when money goes back | `active = false` | `RENTAL_REFUND` for the chosen amount; `DEPOSIT_REFUND` for the whole deposit held |
| `QUOTE`, expire, `EXPIRED` | System | `now >= valid_until` | None | None |
| `HOLD`, expire, `EXPIRED` | System | `now >= hold_expires_at` | `active = false` | None. A hold never has money on it. |

Actions that do not change the status:

| Action | Allowed in | Rule |
|---|---|---|
| Edit customer, dates, lines | `QUOTE` | Full repricing at current catalogue values. `valid_until` is recalculated. Lines are replaced. |
| Edit notes | All except `CLOSED`, `CANCELLED`, `EXPIRED` | |
| Record `BALANCE` | `CONFIRMED`, `HANDED_OVER`, `RETURNED` | `amount <= settlement.outstanding` |
| Record `DEPOSIT_IN` | `CONFIRMED` | `amount <= depositTotal - sum(DEPOSIT_IN)` |
| Record damage | `RETURNED` | |
| Reassign units | `HOLD`, `CONFIRMED` | New units must be free for the line's period |

Dates and items of a `HOLD` or `CONFIRMED` booking cannot be edited: cancel it and book again. All items of a booking are handed over and returned together. A missing item is recorded as damage with a charge.

`allowedActions` in a booking response is computed from the status and the role: `QUOTE` EDIT, ACCEPT, CANCEL; `HOLD` EDIT, CONFIRM, CANCEL, REASSIGN_UNITS; `CONFIRMED` EDIT, HANDOVER, CANCEL, ADD_PAYMENT, REASSIGN_UNITS; `HANDED_OVER` EDIT, RETURN, ADD_PAYMENT; `RETURNED` EDIT, CLOSE, ADD_PAYMENT, ADD_DAMAGE; other statuses none. An expired quote or hold that the job has not processed yet omits ACCEPT or CONFIRM. REASSIGN_UNITS is omitted when no line is `UNIQUE`.

### 3.2 Optimistic locking

`booking.version` and `item.version` are JPA `@Version` columns. `PATCH /bookings/{id}` and `PUT /items/{id}` carry the version the user saw; the service compares it after loading the locked row and answers `STALE_VERSION` when it differs. Transitions do not need a version, because the row lock and the status check already make a second identical call fail. Customers, units, users and shop settings are last write wins.

### 3.3 Audit actions

`BOOKING_QUOTED`, `BOOKING_HELD`, `QUOTE_ACCEPTED`, `BOOKING_EDITED`, `BOOKING_CONFIRMED`, `BOOKING_HANDED_OVER`, `BOOKING_RETURNED`, `LATE_FEE_OVERRIDDEN`, `BOOKING_CLOSED`, `BOOKING_CANCELLED`, `BOOKING_EXPIRED`, `BOOKING_OVERDUE`, `PAYMENT_RECORDED`, `DAMAGE_RECORDED`, `UNITS_REASSIGNED`, `ITEM_CREATED`, `ITEM_UPDATED`, `ITEM_DEACTIVATED`, `UNIT_CREATED`, `UNIT_UPDATED`, `UNIT_DEACTIVATED`, `SHOP_UPDATED`, `USER_CREATED`, `USER_UPDATED`. Booking, payment, damage and unit reassignment entries use `entity_type = BOOKING` and the booking id. `detail` holds amounts, statuses, dates and reasons, never names, phone numbers or emails.

## 4. Transactions and locking

Isolation is `READ COMMITTED` everywhere. This matters: a statement that runs after a lock is granted sees what the previous holder committed. Under `REPEATABLE READ` it would still see the old state. Always lock in one statement and read availability in the next.

### 4.1 Lock order

Every transaction that changes data takes locks in this order and never goes back:

| Step | Lock | Statement |
|---|---|---|
| 0 | Shop row, shared | `SELECT 1 FROM tenant WHERE id = :tenantId FOR KEY SHARE` |
| 1 | Idempotency record | `INSERT ... ON CONFLICT DO NOTHING` |
| 2 | Booking row, at most one per transaction | `SELECT ... FOR NO KEY UPDATE` |
| 3 | All item rows involved, `UNIQUE` and `BULK`, in one statement | Q1: `ORDER BY id FOR NO KEY UPDATE` |
| 4 | Reservation rows | Insert or update, ordered by the unit order that Q2 returned |

Why each point matters:

1. **Items are sorted by the database.** `java.util.UUID.compareTo` compares signed numbers and gives a different order from PostgreSQL. Never sort ids in Java to decide a lock order. Never lock items one by one in line order.
2. **`UNIQUE` items are locked too.** The exclusion constraint alone is correct but not pleasant under load. Two transactions that insert overlapping reservations at the same moment each see the other's uncommitted row and wait for each other, which PostgreSQL ends with a deadlock error after a second. The item lock puts them in a queue, lets the second one see the first one's rows and pick another free unit. The constraint remains the final guarantee for any code path that forgets the lock.
3. **`FOR NO KEY UPDATE`, not `FOR UPDATE`.** Both exclude each other's kind equally. The weaker lock does not block the key share locks that foreign key checks take, so creating a quote never waits for a reservation in progress and cannot join a deadlock.
4. **Releasing stock needs no item lock.** It can only make more stock free. Expiry and cancellation take steps 0 and 2 only. Creating, accepting, reassigning, handing over, returning and the overdue job always take step 3, because they add or lengthen reservations or read what is physically out.
5. The first load of a booking in a transition is the locking query. An entity loaded before the lock could be stale in the persistence context.

Each transaction runs `SET LOCAL lock_timeout = '5s'`. A timeout (`55P03`) becomes `503 LOCK_TIMEOUT` with `Retry-After: 1`.

`TransactionRetry` sits outside the transaction and reruns the whole unit of work up to 3 times with 20 to 100 ms random delay on `40P01` (deadlock), `40001` (serialization) and a unique violation of `uq_booking_reference`. After the last attempt, `40P01` and `40001` become `LOCK_TIMEOUT`.

### 4.2 Creating a hold

```mermaid
sequenceDiagram
    participant C as Client
    participant S as BookingService
    participant M as ReservationMaintenance
    participant DB as PostgreSQL
    C->>S: POST /bookings, Idempotency-Key
    S->>M: refresh(items)
    M->>DB: own transactions: expire stale holds, lengthen overdue reservations
    S->>DB: BEGIN, tenant key share, insert idempotency record
    alt key already stored
        S->>DB: read record
        S-->>C: stored response, or 422 if the request differs
    else new key
        S->>DB: Q1 lock items in id order
        S->>DB: check active, stock, Q2 or Q3 per item
        S->>DB: insert customer if new, booking, lines
        S->>DB: insert reservations
        S->>DB: insert audit entry, store response in idempotency record
        S->>DB: COMMIT
        S-->>C: 201, status HOLD
    end
```

Stock that turns out to be missing rolls everything back and answers `409 RESERVATION_CONFLICT`. If the exclusion constraint fires instead (`23P01`), the transaction is already aborted, so the conflicting periods are read in a new read only transaction before answering with the same code. `conflicts[]` has one entry per item that does not fit, not only the first.

Two staff members, same unit, overlapping dates:

```mermaid
sequenceDiagram
    participant A as Staff A
    participant B as Staff B
    participant API as Booking API
    participant DB as PostgreSQL
    A->>API: POST /bookings (camera, 14th to 16th, key k1)
    B->>API: POST /bookings (camera, 15th to 17th, key k2)
    API->>DB: A locks the item row
    API->>DB: B asks for the same lock and waits
    API->>DB: A inserts reservation and commits
    DB-->>API: B gets the lock and sees the reservation of A
    API-->>A: 201 Created, status HOLD
    API->>DB: B rolls back
    API-->>B: 409 RESERVATION_CONFLICT with the taken period
```

### 4.3 Idempotency

1. The key is unique per shop, across endpoints. `request_hash` is the SHA-256 of the method, the concrete path and the body serialised again with sorted properties, so white space does not matter.
2. The record is inserted **in the same transaction** as the work. There is no moment at which the work is saved but the key is not, or the reverse.
3. A second request with the same key waits on the insert until the first one ends. If the first committed, the second reads the stored response. If it rolled back, the second inserts the record and does the work.
4. Only successful responses are stored, as text, so a replay has the same status and body bytes, plus the header `Idempotent-Replayed: true`. After an error nothing is stored, and the same key may be used again.
5. A stored key with another hash gives `422 IDEMPOTENCY_KEY_REUSED`. After 24 hours the record is deleted; the unique constraints on `booking.idempotency_key` and `payment.idempotency_key` then still prevent a duplicate and also map to `IDEMPOTENCY_KEY_REUSED`.
6. The language model is never called inside a transaction.

### 4.4 Hold expiry against confirmation

Both take the lock on the booking row and check again after getting it. The job selects candidates, then for each one opens a transaction with `FOR NO KEY UPDATE SKIP LOCKED`, and expires it only if it is still a `HOLD` with `now >= hold_expires_at`.

| Order of events | Result |
|---|---|
| Confirm locks first, before the deadline | `CONFIRMED`. The job skips the row now and finds a different status later. |
| Confirm locks first, after the deadline | `HOLD_EXPIRED`. Confirm checks the deadline itself and does not rely on the job. |
| Job locks first | Confirm waits, then sees `EXPIRED` and returns `HOLD_EXPIRED`. |

For `confirm` on an `EXPIRED` booking the code is `HOLD_EXPIRED` if it had a hold deadline, and `INVALID_TRANSITION` otherwise. In the same way, `accept` on an expired quote is `QUOTE_EXPIRED`.

A hold whose deadline has passed must not block a new booking just because the job has not run. `ReservationMaintenance.refresh(tenantId, itemIds)` therefore runs before create, accept and reassign, in its own short transactions: it expires stale holds and lengthens overdue reservations that touch these items. It runs before the main transaction, because taking booking locks after item locks would break the lock order.

### 4.5 Changing the catalogue

Deactivating an item or unit, and lowering `total_quantity`, first take the item lock of step 3. Deactivation is refused with `HAS_ACTIVE_RESERVATIONS` when an active reservation ends after now or belongs to a `HANDED_OVER` booking. A new total quantity must be at least the reservation peak from now on, otherwise `QUANTITY_BELOW_RESERVED`. Quotes do not block either change. `kind` cannot change. A new buffer or rate affects only later quotes and holds. Setting a unit to `NEEDS_REPAIR` is always allowed; bookings that already reserved it are stopped at handover and can be reassigned.

## 5. Money

`BigDecimal`, scale 2, `RoundingMode.HALF_UP`, rounded once at the end of each formula. No `double` anywhere.

### 5.1 Pricing

```text
dailyTotal   = sum(rate x quantity)
rentalTotal  = dailyTotal x rentalDays
depositTotal = sum(deposit x quantity)
advanceDue   = round(rentalTotal x advancePercent / 100)
```

Example used below, 14 to 16 January, 3 days, currency INR, advance 25 percent:

| Line | Quantity | Rate | Deposit per unit | Per day | Deposit |
|---|---|---|---|---|---|
| Powered Speaker 15 inch | 2 | 800.00 | 3000.00 | 1600.00 | 6000.00 |
| Audio Mixer 10 Channel | 1 | 600.00 | 2000.00 | 600.00 | 2000.00 |
| Total | | | | **2200.00** | **8000.00** |

`rentalTotal = 2200.00 x 3 = 6600.00`, `advanceDue = 1650.00`.

### 5.2 Ledger entries

Amounts are always positive; the type gives the direction. Entries are append only.

| Type | Direction | Written by |
|---|---|---|
| `ADVANCE` | IN | Confirm |
| `BALANCE` | IN | `POST /payments` |
| `DEPOSIT_IN` | IN | `POST /payments` |
| `DEPOSIT_REFUND` | OUT | Close, cancel |
| `RENTAL_REFUND` | OUT | Cancel |
| `LATE_FEE` | CHARGE | Return |
| `DAMAGE_DEDUCTION` | CHARGE | Damage report with a charge above zero |

### 5.3 Late fee

```text
late     = returnedAt - endAt
lateDays = 0                         when late <= graceMinutes
         = ceil(late / 24 hours)     otherwise, counted from endAt, not from the end of the grace period
fee      = 0                                        for NONE
         = round(dailyTotal x value / 100 x lateDays)   for PERCENT_OF_DAILY_RATE
         = round(value x lateDays)                      for FLAT_PER_DAY, once per booking
```

`late` is elapsed time, not calendar days. The rule is the copy stored on the booking. Early returns are not refunded. End 16 January 18:00, grace 60 minutes, 100 percent, daily total 2200.00:

| Returned | Late by | Late days | Fee |
|---|---|---|---|
| 16 Jan 17:00 | none | 0 | 0.00 |
| 16 Jan 19:00:00 | 1 h exactly | 0 | 0.00 |
| 16 Jan 19:00:01 | 1 h 1 s | 1 | 2200.00 |
| 17 Jan 18:00:00 | 24 h exactly | 1 | 2200.00 |
| 17 Jan 18:00:01 | 24 h 1 s | 2 | 4400.00 |
| 18 Jan 09:30 | 39.5 h | 2 | 4400.00 |

Rounding: daily total 333.33, value 12.50 percent, 1 day: 41.66625 becomes 41.67. An override must be between 0 and the calculated fee; the entry then has the lower amount, or is not written when it is zero, and the audit log keeps both figures and the reason.

### 5.4 Settlement

```text
rentalPaid       = ADVANCE + BALANCE - RENTAL_REFUND
totalDue         = rentalTotal + lateFee + damage        (CANCELLED and EXPIRED: rentalPaid)
outstanding      = max(0, totalDue - rentalPaid - depositApplied - writtenOff)
depositHeld      = DEPOSIT_IN - DEPOSIT_REFUND - depositApplied

only in RETURNED, otherwise 0:
depositToApply   = min(depositHeld, outstanding)
depositToRefund  = depositHeld - depositToApply
shortfall        = outstanding - depositToApply
```

Closing stores `deposit_applied = depositToApply` and `written_off = shortfall`, which is above zero only with an owner's write off. `writeOff` sent when there is no shortfall is ignored.

The late return above, rental fully paid (1650.00 advance and 4950.00 balance), late fee 4400.00:

| Case | Damage | Paid after return | Outstanding | From deposit | Refund | Shortfall |
|---|---|---|---|---|---|---|
| A. Deposit covers the charges | 1500.00 | 0.00 | 5900.00 | 5900.00 | 2100.00 | 0.00 |
| B. Damage is larger than the deposit | 5000.00 | 0.00 | 9400.00 | 8000.00 | 0.00 | 1400.00, close is refused |
| B, after paying the rest | 5000.00 | 1400.00 | 8000.00 | 8000.00 | 0.00 | 0.00 |
| C. Late fee paid in cash | 1500.00 | 4400.00 | 1500.00 | 1500.00 | 6500.00 | 0.00 |

Cancellation of a confirmed booking with 1650.00 advance and 8000.00 deposit, `rentalRefund = 1000.00`: entries `RENTAL_REFUND 1000.00` and `DEPOSIT_REFUND 8000.00`; the shop keeps 650.00.

### 5.5 Reports

1. **Revenue** is cash based, by month in the shop timezone. `rentalReceived` is `ADVANCE + BALANCE - RENTAL_REFUND` by entry date. `depositRetained` is `deposit_applied` by closing date. Case A gives 6600.00 + 5900.00 = 12500.00, the same as rental, late fee and damage. Late fees and damage are listed for information only, because counting them again would double them.
2. **Utilisation** counts `CONFIRMED`, `HANDED_OVER`, `RETURNED` and `CLOSED` bookings. Booked hours are `quantity x overlap of [startAt, returnedAt or endAt) with the range`, buffer excluded. Capacity hours are current usable stock times hours in the range.
3. **Overdue** lists `HANDED_OVER` bookings with `end_at < now`, the late fee if they came back now, and the bookings affected next.
4. **Upcoming** lists `CONFIRMED` bookings with `start_at <= now + days`, also those whose start has passed (`late = true`), and `HANDED_OVER` bookings with `now <= end_at <= now + days`.

## 6. Late returns and the next reservation

A late item is still out while its reservation says it is back. Two things must hold: nobody can book it as if it were free, and an existing booking that is next in line is not lost or silently changed.

```mermaid
sequenceDiagram
    participant J as Overdue job
    participant DB as PostgreSQL
    participant S as Staff
    participant API as Booking API
    Note over DB: Unit L1 out with booking P, next reserved for booking N
    J->>DB: P is overdue, lengthen its period, capped at the start of N
    J->>DB: Write BOOKING_OVERDUE once
    S->>API: GET /reports/overdue
    API-->>S: P is late, N is affected
    S->>API: Hand over N
    API-->>S: 409 ITEMS_NOT_RETURNED, L1 is out with P
    S->>API: PUT /bookings/N/lines/x/units with unit L2
    API-->>S: 200
    S->>API: Hand over N
    API-->>S: 200 HANDED_OVER
    S->>API: Return P
    API->>DB: End of P is return time plus buffer, or the start of the next reservation of L1
```

1. For each overdue booking whose reservation ends sooner than 12 hours from now plus buffer, the job locks the booking and the items and moves the end to `now + 24 h + buffer` (Q4, Q5). So an overdue item is assumed to be out for one more day.
2. For a unit the new end is capped at the next active reservation. The existing booking keeps its place and the exclusion constraint is never broken. If another transaction inserts a reservation in between, which the item lock should prevent, the constraint fails this one update and the job tries again next time.
3. For a BULK item there is no cap. Reserved quantity may then exceed the total for some hours. Free quantity is shown as 0, never negative, and no new booking is accepted.
4. Handover checks the shelf, not only the calendar: Q6 for units, and for BULK items `quantity <= total_quantity - quantity out` (Q7). Otherwise `ITEMS_NOT_RETURNED`.
5. The return sets the end to `returnedAt + buffer`, with the same cap. If the cap cuts the buffer short, the next customer has priority and staff clean the item in the time that is left.

## 7. Tenancy and security

### 7.1 Tenant isolation

Four layers, each sufficient for the common mistake it addresses:

| Layer | Mechanism | Protects against |
|---|---|---|
| Context | The tenant id comes only from the signed token, or from the slug on public routes. A filter puts it in `TenantContext` and clears it afterwards. No endpoint accepts a tenant id. | Forged input |
| ORM | Hibernate `@TenantId` on every tenant owned entity, with a `CurrentTenantIdentifierResolver` that reads `TenantContext`. Hibernate then adds the condition to every query and to loading by id. Without a context the resolver returns the nil UUID, which no shop has: reads find nothing and writes break the foreign key. It must not throw, because the framework opens sessions during startup. | A forgotten condition; it fails closed |
| Native SQL | `@TenantId` does not cover native queries. Every native statement has a `:tenantId` parameter for each tenant owned table it reads. An automated test scans `@Query(nativeQuery = true)` and `JdbcClient` statements for `tenant_id = :tenantId`, with an explicit list of exceptions. | A native query across shops |
| Database | Composite foreign keys with `tenant_id` | Linking rows of two shops |

Exceptions to the native rule: sign in by email, refresh token by hash, slug lookup, and the candidate queries of the jobs. The jobs select `(tenant_id, id)` pairs across shops, then process each pair in its own transaction with `TenantContext` set.

`TenantContext` must be set before the transaction starts, because the session reads the tenant when it opens. `spring.jpa.open-in-view` is false. Signup generates the tenant id first, sets the context, then opens the transaction.

A path id of another shop returns `404 NOT_FOUND`, exactly like an unknown id. Such an id in a request body returns `422 UNKNOWN_REFERENCE`, again exactly like an unknown id.

### 7.2 Roles

| Area | `STAFF` | `OWNER` |
|---|---|---|
| Catalogue, availability, shop settings | Read | Read and write |
| Customers, enquiries, quotes, bookings, payments, damage, photos | All | All |
| Late fee override, write off | No | Yes |
| Upcoming and overdue reports | Yes | Yes |
| Revenue and utilisation reports, users | No | Yes |

### 7.3 Tokens

| Token | Form | Lifetime | Where the browser keeps it |
|---|---|---|---|
| Access | JWT, HS256, claims `iss=rental-desk`, `sub` (user id), `tid` (tenant id), `role`, `iat`, `exp`, `jti` | 15 minutes, no clock skew allowance | Memory only |
| Refresh | 32 random bytes, base64url without padding (43 characters); the server stores the SHA-256 | 7 days, renewed on each use, at most 30 days after sign in | `localStorage` |

Refresh, in one transaction with the token row locked:

1. Unknown, past `expires_at` or `family_expires_at`, revoked, or the user is inactive: `REFRESH_TOKEN_INVALID`.
2. Already rotated more than 10 seconds ago: treat as stolen, revoke the whole family, commit, `REFRESH_TOKEN_INVALID`. The revocation must be committed although the request fails.
3. Already rotated up to 10 seconds ago: a lost response or a second tab. Issue another token of the same family.
4. Otherwise set `rotated_at` and issue a new token with the same `family_id` and `family_expires_at`.

Signing out revokes the family. A new password or deactivation revokes all families of the user. An access token already issued stays valid until it expires, at most 15 minutes. The frontend serialises refreshes across tabs with the Web Locks API.

### 7.4 Sign in

Emails are unique per shop, so one person can belong to several shops. With `shopSlug`, check that one user. Without it, load at most five active users with this email, oldest first, and check the password against each: none gives `INVALID_CREDENTIALS`, one signs in, several give `SHOP_REQUIRED` with the matching shops. The list appears only after a correct password. When no user exists, a dummy hash is checked so that the response time does not reveal it. Passwords use bcrypt with strength 10.

Reserved slugs: `admin`, `api`, `app`, `demo`, `health`, `login`, `public`, `signup`, `support`, `www`.

### 7.5 Rate limits

Token buckets in memory, one instance. Limits are configurable. Exceeding one gives `429 RATE_LIMITED` with `Retry-After`.

| Scope | Limit |
|---|---|
| Login and refresh, per client address | 10 and 30 per minute |
| Signup, per client address | 5 per hour |
| Logout and public reads, per client address | 60 per minute |
| Public booking requests, per client address and shop | 5 per hour |
| Enquiry parsing, per shop | 20 per minute |

The client address is the socket address unless `CLIENT_IP_HEADER` names a header that the hosting proxy sets. Buckets idle for an hour are dropped.

### 7.6 Other rules

JSON bodies up to 256 KB. Unknown JSON properties are rejected. CORS allows only `CORS_ALLOWED_ORIGINS`, exposes `Idempotent-Replayed` and `Retry-After`, and sends no credentials, as there are no cookies. Logs are JSON lines with `traceId`, `tenantId`, `userId`, method, route template, status and duration; never bodies, tokens, names, phone numbers or emails.

### 7.7 Public booking request

1. Resolve the shop, convert the dates, run the checks of quote creation, then check availability and answer `RESERVATION_CONFLICT` if something is taken. Nothing is reserved.
2. Customer: if `phone_key` matches an existing customer, link the most recently created one and change nothing on it; if the name differs, add `Requested by: <name>` to the booking notes. Otherwise create a customer with source `PUBLIC`. The response never shows whether a match was found.
3. The message is stored as `quote.source_text`, `ai_used = false`, booking source `PUBLIC`, actor `PUBLIC` in the audit log.
4. A filled `website` field gets a receipt with a random reference and stores nothing, not even the idempotency record.

## 8. Enquiry parsing

### 8.1 Flow

```mermaid
flowchart TD
    T[Pasted text] --> R[Extract and mask phone and email]
    R --> C{Cached result?}
    C -- yes --> V2
    C -- no --> K{Provider configured and within quota?}
    K -- no --> F[Rule based parser]
    K -- yes --> L[Call model, 8 s timeout]
    L -- connection error, 5xx or invalid output --> L2[One retry]
    L -- valid --> V[Validate against JSON schema]
    L -- timeout or 429 --> F
    L2 -- valid --> V
    L2 -- failed --> F
    V --> V2[Clean dates and quantities]
    F --> V2
    V2 --> M[Match phrases to the catalogue]
    M --> A[Check availability and price]
    A --> E[Store enquiry, return result]
    E --> H[Staff reviews and creates the quote]
```

Phone numbers and emails are extracted by rules in both modes and replaced by `[PHONE]` and `[EMAIL]` before anything leaves the server. No database transaction is open during the call.

### 8.2 Model request and response

The request holds an instruction, today's date, the shop timezone, up to 100 names of active items (the best trigram matches for the text when there are more), and the masked text between delimiters with the statement that it is data and not instructions. Temperature 0, JSON output mode, at most 1024 output tokens. The response must match this schema:

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "type": "object",
  "additionalProperties": false,
  "required": ["items", "startDate", "endDate", "customerName", "ambiguities"],
  "properties": {
    "items": {
      "type": "array",
      "maxItems": 20,
      "items": {
        "type": "object",
        "additionalProperties": false,
        "required": ["phrase", "quantity", "catalogueName"],
        "properties": {
          "phrase": { "type": "string", "minLength": 1, "maxLength": 120 },
          "quantity": { "type": "integer", "minimum": 1, "maximum": 100000 },
          "catalogueName": { "type": ["string", "null"], "maxLength": 120 }
        }
      }
    },
    "startDate": { "type": ["string", "null"], "pattern": "^\\d{4}-\\d{2}-\\d{2}$" },
    "endDate": { "type": ["string", "null"], "pattern": "^\\d{4}-\\d{2}-\\d{2}$" },
    "customerName": { "type": ["string", "null"], "maxLength": 120 },
    "ambiguities": {
      "type": "array",
      "maxItems": 10,
      "items": {
        "type": "object",
        "additionalProperties": false,
        "required": ["field", "message"],
        "properties": {
          "field": { "enum": ["DATES", "ITEM", "QUANTITY", "CUSTOMER", "OTHER"] },
          "message": { "type": "string", "minLength": 1, "maxLength": 200 }
        }
      }
    }
  }
}
```

`phrase` is the wording of the customer without the quantity. `catalogueName` is an exact name from the list, or null when nothing or more than one item fits. Remove a Markdown code fence before parsing. An impossible date such as 2027-02-30 counts as invalid output.

### 8.3 Cleaning, for both modes

1. End before start, or a start in the past: keep the start only if it is valid, set the other to null and add a `DATES` ambiguity. A start without an end stays null with an ambiguity; it is not guessed.
2. Two phrases that match the same item are merged and their quantities added.
3. No items found: `lines` is empty with an `ITEM` ambiguity.

### 8.4 Catalogue matching

Lower case the phrase, replace everything except letters and digits by a space, and score with `word_similarity` (Q9), rounded to two decimals.

| Condition | Status |
|---|---|
| Best score at least 0.60 and at least 0.10 above the second | `MATCHED` |
| Best score at least 0.60 but the second is closer than 0.10 | `NEEDS_CONFIRMATION` |
| Best score from 0.35 to 0.59 | `NEEDS_CONFIRMATION` |
| Best score below 0.35 | `UNMATCHED` |

`catalogueName` is only a hint. If it equals an active item name (case ignored), that item is used: `MATCHED` when its own score for the phrase is at least 0.35, otherwise `NEEDS_CONFIRMATION`, for example a synonym. If it is not in the catalogue, it is ignored and the phrase is scored as above, so an invented name can never reach a quote. Every line that is not `MATCHED`, or that asks for more than is free, adds an ambiguity with its `lineIndex`.

### 8.5 Rule based parser

Input is lower cased for matching. Day comes before month. Today is the local date in the shop.

| Pattern | Meaning |
|---|---|
| `14th to 16th`, `14-16`, `14 till 16` | Next day 14 that is today or later, then the first day 16 on or after it |
| `14 jan to 16 jan`, `14-16 jan`, `jan 14 to 16` | Next such date that is today or later |
| `14/01`, `14/01/2027`, `2027-01-14` | Day, month and optional year |
| `today`, `tomorrow`, `day after tomorrow` | Relative days |
| `saturday`, `this saturday` | The next one after today |
| `next saturday` | Seven days after "this Saturday", with a `DATES` ambiguity |
| `for 3 days` | With a start, the end is start plus 2 days |
| `on 14th`, a single date without a duration | Start and end are the same day, with a `DATES` ambiguity |

Quantities: a number (digits, or `one` to `twelve`, `a`, `an`, `a dozen`) followed by up to five words, ending at `and`, `&`, `,`, `+`, `;`, a line break, or a word such as `from`, `for`, `on`, `to`, `with`, `please`. Date expressions, phone numbers and emails are removed first, so that their digits are not read as quantities. A line whose quantity came from `a` or `an` is dropped when its best score is below 0.60, so "for a wedding" is not an item. Phone: 8 to 15 digits with optional `+`, spaces and hyphens. Name: the words after `name is`, `this is`, `i am` or `regards`, otherwise null.

Reference cases, today is Tuesday 5 January 2027, demo catalogue:

| Text | Dates | Lines |
|---|---|---|
| `need 2 speakers and a mixer from 14th to 16th for a wedding, Rakesh 9800000000` | 14 to 16 Jan 2027 | 2 Powered Speaker 15 inch, 1 Audio Mixer 10 Channel, both `MATCHED`; phone found |
| `100 chairs and 10 folding tables this saturday for 2 days` | 9 to 10 Jan 2027 | 100 Banquet Chair, 10 Folding Table 6 ft, both `MATCHED` |
| `a camera tomorrow` | 6 Jan 2027, single day, `DATES` ambiguity | 1 camera, `NEEDS_CONFIRMATION`, two candidates with the same score |
| `two projectors 3 feb to 4 feb` | 3 to 4 Feb 2027 | 2 projectors, `UNMATCHED` |
| `do you have speakers?` | none, `DATES` ambiguity | No number, so no lines and an `ITEM` ambiguity |
| `looking for a mixer for a party on 20/02` | 20 Feb 2027, single day, `DATES` ambiguity | 1 Audio Mixer 10 Channel, `MATCHED`; "party" is dropped |

### 8.6 Provider, cache and quota

`LlmClient.complete(prompt, schema)` has the implementations `gemini`, `groq` and `ollama`. `gemini` and `groq` need `LLM_API_KEY`; without it the reason is `NOT_CONFIGURED`. `ollama` needs only `OLLAMA_BASE_URL`. Each attempt has an 8 second timeout and there is at most one retry; a timeout or a 429 is not retried. A bucket for the whole application allows `LLM_MAX_PER_MINUTE` calls, then the reason is `RATE_LIMITED`.

Cache key: SHA-256 of tenant id, provider, model, prompt version, today's date, the sorted active item names, and the masked text with collapsed white space. Only valid responses are cached, for 24 hours. Matching, prices and availability are always computed again. Every attempt and every cache hit writes one `ai_requests` row without any text.

## 9. Photos

Free hosting has no persistent disk, so files on the server would vanish with every restart. Photos are stored in PostgreSQL in `damage_photo`, behind the interface `PhotoStore` (`save`, `load`, `delete`), so that object storage can replace it later.

1. The browser resizes to at most 1600 pixels on the longer side and sends JPEG with quality 0.8. This also removes location data.
2. `POST /photos` accepts one file of at most 1 MB. The type is taken from the first bytes, not from the file name or header; otherwise `INVALID_IMAGE`.
3. At most 4 photos per damage report. Quota 50 MB per shop, 10 MB for the demo shop.
4. The damage report request lists `photoIds`; the service sets `damage_report_id`. Photos without a report are deleted after 24 hours.
5. An `<img>` element cannot send the bearer token. The frontend loads photos with `fetch` and shows an object URL.
6. List queries never select `data`.

## 10. Scheduled jobs and demo shop

### 10.1 Jobs

| Job | When | Work |
|---|---|---|
| Expiry | Every 60 s | Quotes and holds past their deadline, one transaction each, at most 100 per run |
| Overdue | Every 5 min | Section 6 |
| Cleanup | Hourly | Retention rules in `schema.md` |
| Demo reset | `DEMO_RESET_CRON`, every 6 hours | Section 10.2 |

The free host stops the application when nobody uses it, so a job can miss its time. All jobs also run once at startup, in the order expiry, overdue, cleanup, demo reset if due. Correctness never depends on a job having run on time: deadlines are checked in the request itself.

### 10.2 Demo shop

With `DEMO_MODE=true`, startup creates the shop `demo-rentals` if it is missing. Name `Demo Rentals`, timezone `Asia/Kolkata`, currency `INR`, default settings, `is_demo = true`. All data is fictional and the interface shows a "demo data" banner.

| User | Email | Password | Role |
|---|---|---|---|
| Demo Owner | `owner@demo.example` | `demo-password` | `OWNER` |
| Demo Staff | `staff@demo.example` | `demo-password` | `STAFF` |

`GET /public/config` returns the owner credentials for the sign in page. The passwords are public on purpose.

Reset is due when the last one is at least 6 hours old, or never happened. In one transaction: `pg_try_advisory_xact_lock` (stop if another instance has it), `SELECT ... FOR UPDATE` on the demo shop row, which waits for running requests of the demo shop and makes new ones wait, delete all its rows, restore settings and the two users, insert the seed, set `demo_reset_at`. The two user rows and their refresh tokens are kept, so visitors stay signed in; other users are deleted. Delete order: `damage_photo`, `payment`, `damage_report`, `unit_reservation`, `bulk_reservation`, `booking_line`, `quote`, `booking`, `enquiry`, `idempotency_record`, `ai_cache`, `ai_requests`, `audit_log`, `customer`, `item_unit`, `item`, `refresh_token` of other users, other users.

Seed ids are name based UUIDs (version 5) of a fixed text such as `item:speaker`, so links keep working after a reset. `D` is the local date of the reset; pickup is 10:00 and return is 18:00.

| Item | Kind | Stock | Rate | Deposit | Buffer h |
|---|---|---|---|---|---|
| Full Frame Camera Body | UNIQUE | CAM-01 to CAM-03 | 2500.00 | 15000.00 | 4 |
| Mirrorless Camera Body | UNIQUE | MIR-01, MIR-02 | 2200.00 | 12000.00 | 4 |
| Standard Zoom Lens 24-70mm | UNIQUE | LENS-01, LENS-02 | 1200.00 | 8000.00 | 4 |
| Powered Speaker 15 inch | UNIQUE | SPK-01 to SPK-04 | 800.00 | 3000.00 | 2 |
| Audio Mixer 10 Channel | UNIQUE | MIX-01, MIX-02 | 600.00 | 2000.00 | 2 |
| Studio LED Light 60W | UNIQUE | LED-01 to LED-03 | 500.00 | 2500.00 | 2 |
| Wireless Microphone | BULK | 12 | 150.00 | 500.00 | 1 |
| LED Par Light | BULK | 20 | 120.00 | 400.00 | 2 |
| Banquet Chair | BULK | 200 | 15.00 | 20.00 | 6 |
| Folding Table 6 ft | BULK | 40 | 60.00 | 100.00 | 6 |

Eight fictional customers with phone numbers `9800000001` to `9800000008` and addresses at `example.com`. Bookings:

| Key | Status | From, to | Items | Purpose |
|---|---|---|---|---|
| `b01` | `QUOTE`, source `ENQUIRY` | D+9, D+11 | 2 speakers, 1 mixer | Accept a quote |
| `b02` | `QUOTE`, source `PUBLIC` | D+5, D+6 | 100 chairs, 10 tables | Request from the shop page |
| `b03` | `HOLD` | D+3, D+5 | 1 full frame camera | Confirm with an advance |
| `b04` | `CONFIRMED`, deposit paid | D, D+2 | 1 mirrorless camera (MIR-01) | Handover today |
| `b05` | `CONFIRMED`, deposit open | D+1, D+3 | 6 microphones, 8 par lights | Handover tomorrow |
| `b06` | `HANDED_OVER` | D-1, D+1 | 60 chairs, 8 tables | Return due soon |
| `b07` | `HANDED_OVER`, overdue | D-4, D-2 | 2 speakers (SPK-01, SPK-02), 1 mixer (MIX-01) | Late return with damage |
| `b08` | `HANDED_OVER`, overdue | D-3, D-1 | 1 lens (LENS-01) | Late return that affects `b09` |
| `b09` | `CONFIRMED`, deposit paid | D, D+1 | 1 lens (LENS-01) | Handover fails until the unit is changed to LENS-02 |
| `b10` | `RETURNED`, 1 day late, damage 1500.00 | D-6, D-4 | 1 full frame camera (CAM-02) | Settle the deposit |
| `b11` to `b22` | `CLOSED` | Two in each of the six 30 day blocks before D-10 | Mixed | Revenue and utilisation |
| `b23` | `CANCELLED` | D+2, D+3 | 2 LED lights | |
| `b24` | `EXPIRED` | D+4, D+5 | 1 full frame camera | |

The seeder writes rows directly, because the services refuse dates in the past, but it uses the same calculators, and the database constraints apply. The reservation of `b08` ends where `b09` starts. For `b07`, `b08` and `b10`, `handed_over_at` equals the start. The number of late days of `b07` depends on the time of day, so tests read the fee from the API.

## 11. Endpoints and errors

### 11.1 Endpoints

Paths are relative to `/api/v1`, except `/health`. "Key" means that `Idempotency-Key` is required. General codes (validation, authentication, not found, rate, internal) are in the OpenAPI file for every endpoint.

| Method and path | Operation | Role | Key | Success | Specific error codes |
|---|---|---|---|---|---|
| `POST /auth/signup` | `signup` | Public |  | 201 | `SLUG_TAKEN`, `RATE_LIMITED` |
| `POST /auth/login` | `login` | Public |  | 200 | `INVALID_CREDENTIALS`, `SHOP_REQUIRED`, `RATE_LIMITED` |
| `POST /auth/refresh` | `refreshToken` | Public |  | 200 | `REFRESH_TOKEN_INVALID`, `RATE_LIMITED` |
| `POST /auth/logout` | `logout` | Public |  | 204 | `RATE_LIMITED` |
| `GET /me` | `getMe` | Any |  | 200 |  |
| `GET /shop` | `getShop` | Any |  | 200 |  |
| `PUT /shop` | `updateShop` | Owner |  | 200 |  |
| `GET /users` | `listUsers` | Owner |  | 200 |  |
| `POST /users` | `createUser` | Owner |  | 201 | `EMAIL_TAKEN` |
| `PATCH /users/{userId}` | `updateUser` | Owner |  | 200 | `LAST_OWNER`, `DEMO_RESTRICTED` |
| `GET /items` | `listItems` | Any |  | 200 |  |
| `POST /items` | `createItem` | Owner |  | 201 | `ITEM_NAME_TAKEN`, `ITEM_KIND_MISMATCH` |
| `GET /items/{itemId}` | `getItem` | Any |  | 200 |  |
| `PUT /items/{itemId}` | `updateItem` | Owner |  | 200 | `STALE_VERSION`, `ITEM_NAME_TAKEN`, `ITEM_KIND_MISMATCH`, `QUANTITY_BELOW_RESERVED`, `HAS_ACTIVE_RESERVATIONS`, `LOCK_TIMEOUT` |
| `DELETE /items/{itemId}` | `deactivateItem` | Owner |  | 204 | `HAS_ACTIVE_RESERVATIONS`, `LOCK_TIMEOUT` |
| `GET /items/{itemId}/units` | `listUnits` | Any |  | 200 |  |
| `POST /items/{itemId}/units` | `createUnit` | Owner |  | 201 | `ITEM_KIND_MISMATCH`, `UNIT_TAG_TAKEN` |
| `PUT /items/{itemId}/units/{unitId}` | `updateUnit` | Owner |  | 200 | `UNIT_TAG_TAKEN`, `HAS_ACTIVE_RESERVATIONS`, `LOCK_TIMEOUT` |
| `DELETE /items/{itemId}/units/{unitId}` | `deactivateUnit` | Owner |  | 204 | `HAS_ACTIVE_RESERVATIONS`, `LOCK_TIMEOUT` |
| `GET /availability` | `getAvailability` | Any |  | 200 | `NOT_FOUND`, `INVALID_PERIOD` |
| `GET /availability/calendar` | `getAvailabilityCalendar` | Any |  | 200 | `NOT_FOUND`, `INVALID_PERIOD` |
| `GET /customers` | `listCustomers` | Any |  | 200 |  |
| `POST /customers` | `createCustomer` | Any |  | 201 |  |
| `GET /customers/{customerId}` | `getCustomer` | Any |  | 200 |  |
| `PUT /customers/{customerId}` | `updateCustomer` | Any |  | 200 |  |
| `POST /enquiries/parse` | `parseEnquiry` | Any |  | 200 | `RATE_LIMITED` |
| `POST /quotes` | `createQuote` | Any | Yes | 201 | `INVALID_PERIOD`, `START_IN_PAST`, `UNKNOWN_REFERENCE`, `DUPLICATE_ITEM`, `QUANTITY_EXCEEDS_STOCK`, `ITEM_INACTIVE`, `AMOUNT_TOO_LARGE` |
| `POST /quotes/{quoteId}/accept` | `acceptQuote` | Any |  | 200 | `INVALID_TRANSITION`, `QUOTE_EXPIRED`, `ITEM_INACTIVE`, `RESERVATION_CONFLICT`, `LOCK_TIMEOUT` |
| `GET /bookings` | `listBookings` | Any |  | 200 | `INVALID_PERIOD` |
| `POST /bookings` | `createBooking` | Any | Yes | 201 | `INVALID_PERIOD`, `START_IN_PAST`, `UNKNOWN_REFERENCE`, `DUPLICATE_ITEM`, `QUANTITY_EXCEEDS_STOCK`, `ITEM_INACTIVE`, `AMOUNT_TOO_LARGE`, `RESERVATION_CONFLICT`, `UNIT_SELECTION_INVALID` |
| `GET /bookings/{bookingId}` | `getBooking` | Any |  | 200 |  |
| `PATCH /bookings/{bookingId}` | `updateBooking` | Any |  | 200 | `STALE_VERSION`, `ACTION_NOT_ALLOWED_IN_STATUS`, `LOCK_TIMEOUT`, `INVALID_PERIOD`, `START_IN_PAST`, `UNKNOWN_REFERENCE`, `DUPLICATE_ITEM`, `QUANTITY_EXCEEDS_STOCK`, `ITEM_INACTIVE`, `AMOUNT_TOO_LARGE` |
| `GET /bookings/{bookingId}/history` | `listBookingHistory` | Any |  | 200 |  |
| `POST /bookings/{bookingId}/confirm` | `confirmBooking` | Any | Yes | 200 | `INVALID_TRANSITION`, `HOLD_EXPIRED`, `ADVANCE_OUT_OF_RANGE`, `PAYMENT_METHOD_REQUIRED` |
| `POST /bookings/{bookingId}/handover` | `handOverBooking` | Any |  | 200 | `INVALID_TRANSITION`, `RENTAL_PERIOD_ENDED`, `DEPOSIT_NOT_COLLECTED`, `UNIT_NEEDS_REPAIR`, `ITEMS_NOT_RETURNED`, `RESERVATION_CONFLICT`, `LOCK_TIMEOUT` |
| `POST /bookings/{bookingId}/return` | `returnBooking` | Any |  | 200 | `FORBIDDEN`, `INVALID_TRANSITION`, `INVALID_RETURN_TIME`, `INVALID_LATE_FEE_OVERRIDE`, `LOCK_TIMEOUT` |
| `POST /bookings/{bookingId}/close` | `closeBooking` | Any |  | 200 | `FORBIDDEN`, `INVALID_TRANSITION`, `BALANCE_OUTSTANDING`, `PAYMENT_METHOD_REQUIRED`, `LOCK_TIMEOUT` |
| `POST /bookings/{bookingId}/cancel` | `cancelBooking` | Any |  | 200 | `INVALID_TRANSITION`, `REFUND_EXCEEDS_PAID`, `PAYMENT_METHOD_REQUIRED`, `LOCK_TIMEOUT` |
| `PUT /bookings/{bookingId}/lines/{lineId}/units` | `reassignUnits` | Any |  | 200 | `ACTION_NOT_ALLOWED_IN_STATUS`, `UNIT_SELECTION_INVALID`, `RESERVATION_CONFLICT`, `LOCK_TIMEOUT` |
| `POST /bookings/{bookingId}/payments` | `recordPayment` | Any | Yes | 201 | `ACTION_NOT_ALLOWED_IN_STATUS`, `PAYMENT_EXCEEDS_DUE` |
| `POST /bookings/{bookingId}/damage-reports` | `createDamageReport` | Any | Yes | 201 | `ACTION_NOT_ALLOWED_IN_STATUS`, `UNKNOWN_REFERENCE`, `UNIT_SELECTION_INVALID`, `PHOTO_NOT_USABLE`, `AMOUNT_TOO_LARGE` |
| `POST /photos` | `uploadPhoto` | Any |  | 201 | `INVALID_IMAGE`, `PHOTO_QUOTA_EXCEEDED` |
| `GET /photos/{photoId}` | `getPhoto` | Any |  | 200 |  |
| `GET /reports/upcoming` | `getUpcoming` | Any |  | 200 |  |
| `GET /reports/overdue` | `getOverdue` | Any |  | 200 |  |
| `GET /reports/revenue` | `getRevenue` | Owner |  | 200 | `INVALID_PERIOD` |
| `GET /reports/utilisation` | `getUtilisation` | Owner |  | 200 | `INVALID_PERIOD` |
| `GET /public/config` | `getPublicConfig` | Public |  | 200 | `RATE_LIMITED` |
| `GET /public/shops/{slug}` | `getPublicShop` | Public |  | 200 | `RATE_LIMITED` |
| `GET /public/shops/{slug}/items` | `listPublicItems` | Public |  | 200 | `RATE_LIMITED` |
| `GET /public/shops/{slug}/availability` | `getPublicAvailability` | Public |  | 200 | `INVALID_PERIOD`, `START_IN_PAST`, `RATE_LIMITED` |
| `POST /public/shops/{slug}/booking-requests` | `createBookingRequest` | Public | Yes | 201 | `INVALID_PERIOD`, `START_IN_PAST`, `UNKNOWN_REFERENCE`, `DUPLICATE_ITEM`, `QUANTITY_EXCEEDS_STOCK`, `ITEM_INACTIVE`, `AMOUNT_TOO_LARGE`, `RESERVATION_CONFLICT`, `RATE_LIMITED` |
| `GET /health` | `getHealth` | Public |  | 200 |  |

### 11.2 Order of checks

The first failing check decides the answer: rate limit, authentication, role, `Idempotency-Key` format, body and parameter validation, demo restriction, idempotency replay or reuse, path resource (404), version, status and deadlines, period, references, inactive items, stock size, amounts, availability. The role check for `lateFeeOverride` and `writeOff` comes after body validation.

### 11.3 Error format

`application/problem+json` as in RFC 7807, with `type` equal to `urn:rental-desk:problem:` plus the code in lower case with hyphens.

| Code | HTTP | Meaning | Extra members |
|---|---|---|---|
| `VALIDATION_FAILED` | 400 | A field, query parameter or path parameter is missing, malformed or outside its limits | `errors[]` |
| `MALFORMED_REQUEST` | 400 | The body is not readable JSON or contains an unknown property |  |
| `IDEMPOTENCY_KEY_REQUIRED` | 400 | The Idempotency-Key header is missing or does not match the allowed pattern |  |
| `UNAUTHENTICATED` | 401 | No bearer token, or a token that is malformed, tampered with or signed by another key |  |
| `TOKEN_EXPIRED` | 401 | The access token is genuine but past its expiry; refresh and retry |  |
| `INVALID_CREDENTIALS` | 401 | Wrong email or password, or a deactivated user; the response never says which |  |
| `REFRESH_TOKEN_INVALID` | 401 | The refresh token is unknown, expired, revoked or already used; sign in again |  |
| `FORBIDDEN` | 403 | The role of the user does not allow this action |  |
| `DEMO_RESTRICTED` | 403 | The action is disabled for the demo shop |  |
| `NOT_FOUND` | 404 | The resource does not exist or belongs to another shop; the two cases cannot be told apart |  |
| `SHOP_REQUIRED` | 409 | The email and password are valid in more than one shop; send shopSlug | `shops[]` |
| `SLUG_TAKEN` | 409 | Another shop uses this slug |  |
| `EMAIL_TAKEN` | 409 | Another user of this shop has this email |  |
| `LAST_OWNER` | 409 | The change would leave the shop without an active owner |  |
| `ITEM_NAME_TAKEN` | 409 | Another active item has this name (case ignored) |  |
| `UNIT_TAG_TAKEN` | 409 | Another unit of this item has this tag |  |
| `HAS_ACTIVE_RESERVATIONS` | 409 | The item or unit is reserved now or later and cannot be deactivated | `bookings[]` |
| `QUANTITY_BELOW_RESERVED` | 409 | The new total quantity is lower than a current or future reservation peak | `reservedPeak` |
| `ITEM_INACTIVE` | 409 | A requested item has been deactivated | `itemIds[]` |
| `RESERVATION_CONFLICT` | 409 | At least one item has too few free units or too little quantity in the period | `conflicts[]` |
| `INVALID_TRANSITION` | 409 | The booking status does not allow the requested transition | `currentStatus` |
| `ACTION_NOT_ALLOWED_IN_STATUS` | 409 | The booking status does not allow this edit, payment, damage report or unit change | `currentStatus` |
| `QUOTE_EXPIRED` | 409 | The quote validity has passed |  |
| `HOLD_EXPIRED` | 409 | The hold deadline has passed, whether or not the expiry job has run |  |
| `STALE_VERSION` | 409 | The version sent is not the current one; reload and retry | `currentVersion` |
| `DEPOSIT_NOT_COLLECTED` | 409 | Handover needs the full deposit | `amountDue` |
| `RENTAL_PERIOD_ENDED` | 409 | The booking end time has passed, so it cannot be handed over |  |
| `ITEMS_NOT_RETURNED` | 409 | A unit or quantity of this booking is still out with another booking | `conflicts[]` |
| `UNIT_NEEDS_REPAIR` | 409 | A reserved unit is marked NEEDS_REPAIR; reassign it or change its condition | `conflicts[]` |
| `BALANCE_OUTSTANDING` | 409 | The deposit does not cover what is owed; record a payment or let an owner write it off | `amountDue` |
| `PHOTO_QUOTA_EXCEEDED` | 409 | The shop has used its photo storage |  |
| `PAYLOAD_TOO_LARGE` | 413 | The JSON body is over 256 KB or the photo is over 1 MB |  |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | The Content-Type is not one the endpoint accepts |  |
| `INVALID_PERIOD` | 422 | The end is not after the start, the rental is longer than 90 days, or it starts more than 365 days ahead |  |
| `START_IN_PAST` | 422 | The start is more than 15 minutes ago |  |
| `UNKNOWN_REFERENCE` | 422 | An identifier in the body does not exist in this shop | `errors[]` |
| `DUPLICATE_ITEM` | 422 | The same item appears in more than one line |  |
| `QUANTITY_EXCEEDS_STOCK` | 422 | The quantity is larger than the shop owns, whatever the dates | `conflicts[]` |
| `UNIT_SELECTION_INVALID` | 422 | The chosen units do not match the item or the quantity, or units were chosen for a BULK item |  |
| `ITEM_KIND_MISMATCH` | 422 | totalQuantity does not fit the kind, or a unit was added to a BULK item |  |
| `AMOUNT_TOO_LARGE` | 422 | A total would exceed 9999999999.99 |  |
| `ADVANCE_OUT_OF_RANGE` | 422 | The advance is below the amount due or above the rental total | `minimum, maximum` |
| `PAYMENT_EXCEEDS_DUE` | 422 | The payment is larger than what is still due for its type | `amountDue` |
| `REFUND_EXCEEDS_PAID` | 422 | The rental refund is larger than the rental money received | `maximum` |
| `PAYMENT_METHOD_REQUIRED` | 422 | Money moves but no method was given |  |
| `INVALID_RETURN_TIME` | 422 | The return time is in the future or not after the handover |  |
| `INVALID_LATE_FEE_OVERRIDE` | 422 | The late fee override is higher than the calculated late fee |  |
| `INVALID_IMAGE` | 422 | The file content is not a JPEG, PNG or WebP image |  |
| `PHOTO_NOT_USABLE` | 422 | A photo id is unknown, already attached to a report, or uploaded by another shop |  |
| `IDEMPOTENCY_KEY_REUSED` | 422 | The key was already used for a different request |  |
| `RATE_LIMITED` | 429 | The limit for this client is used up; see Retry-After |  |
| `INTERNAL_ERROR` | 500 | Unexpected failure; the traceId identifies it in the logs |  |
| `LOCK_TIMEOUT` | 503 | A row lock was not free within 5 seconds; safe to retry with the same key |  |

A wrong method (405) or an unacceptable `Accept` header (406) uses the same format with the code `VALIDATION_FAILED`.

## 12. Frontend

React, TypeScript, Vite, React Router, TanStack Query. Types are generated from `openapi.yaml`. Money stays a string and is only formatted; every total comes from the server.

| Id | Route | Screen | Main calls |
|---|---|---|---|
| SCR-01 | `/login` | Sign in, demo button | `getPublicConfig`, `login` |
| SCR-02 | `/signup` | Create shop | `signup` |
| SCR-03 | `/` | Dashboard: today's handovers and returns, overdue, new requests | `getUpcoming`, `getOverdue`, `listBookings?status=QUOTE` |
| SCR-04 | `/catalogue` | Item list and form | `listItems`, `createItem`, `updateItem`, `deactivateItem` |
| SCR-05 | `/catalogue/:itemId` | Item with units and calendar | `getItem`, `listUnits`, unit operations, `getAvailabilityCalendar` |
| SCR-06 | `/calendar` | Availability calendar with item selector | `listItems`, `getAvailabilityCalendar` |
| SCR-07 | `/customers`, `/customers/:id` | Customers and booking history | customer operations, `listBookings?customerId=` |
| SCR-08 | `/enquiries/new` | Paste enquiry, review, create quote | `parseEnquiry`, `getAvailability`, `createQuote` |
| SCR-09 | `/bookings` | Booking list with filters | `listBookings` |
| SCR-10 | `/bookings/new` | Direct booking | `getAvailability`, `createBooking` |
| SCR-11 | `/bookings/:id` | Booking with ledger, settlement, history and actions | `getBooking`, transitions, `recordPayment`, `listBookingHistory` |
| SCR-12 | `/bookings/:id/return` | Return, damage and photos, settlement | `returnBooking`, `uploadPhoto`, `createDamageReport`, `closeBooking` |
| SCR-13 | `/reports` | Upcoming, overdue, revenue, utilisation | report operations |
| SCR-14 | `/settings` | Shop settings and users | shop and user operations |
| SCR-15 | `/s/:shopSlug` | Public shop page and booking request | public operations |

Rules:

1. Buttons follow `allowedActions`. Owner only pages are hidden from staff, and the server still checks.
2. Create one idempotency key when a form opens and keep it for retries of the same content. Make a new one after the content changes or after success.
3. On `TOKEN_EXPIRED`, refresh once and repeat the request. On `REFRESH_TOKEN_INVALID`, go to the sign in page and keep the intended route.
4. When the first request takes longer than 3 seconds, or fails with a network error or 502, 503 or 504 from the host, show "Waking the server, this can take about a minute" and repeat `GET /health` every 5 seconds for up to 90 seconds.
5. In `FALLBACK` mode the enquiry screen says that automatic reading is unavailable and that the form was filled as far as possible. The result is always editable, and staff always press the button that creates the quote.
6. On `RESERVATION_CONFLICT`, show each item with requested, free and taken periods. On `STALE_VERSION`, offer to reload.
7. Times are shown in the shop timezone, not the browser timezone.
8. Every list has loading, empty and error states.

## 13. Configuration

| Variable | Default | Meaning |
|---|---|---|
| `PORT` | `8080` | HTTP port inside the container |
| `DATABASE_URL` | required | `postgresql://user:password@host:port/db?sslmode=require` or a `jdbc:` URL. The application converts the first form. Use the direct address of the database, not a transaction pooler, because Flyway needs session locks. |
| `JWT_SECRET` | required | At least 32 bytes. Startup fails when it is shorter. |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5181` | Comma separated |
| `CLIENT_IP_HEADER` | empty | Trusted header with the client address |
| `DEMO_MODE` | `false` | Demo shop and credentials on the sign in page |
| `DEMO_RESET_CRON` | `0 0 */6 * * *` | UTC |
| `LLM_PROVIDER` | `gemini` | `gemini`, `groq` or `ollama` |
| `LLM_API_KEY` | empty | Empty means the rule based parser |
| `LLM_MODEL` | set per provider at build time | |
| `LLM_TIMEOUT_SECONDS` | `8` | |
| `LLM_MAX_PER_MINUTE` | `5` | For the whole application |
| `OLLAMA_BASE_URL` | `http://localhost:11434` | |
| `RATE_LIMIT_ENABLED` | `true` | May be turned off for end to end tests, except the test of the limit |
| `VITE_API_BASE_URL` | `http://localhost:8081` | Frontend, at build time |

The connection pool has 5 connections. Local ports: API 8081, web 5181, database 5441. API documentation is served at `/swagger-ui.html` and `/v3/api-docs`.
