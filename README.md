# Rental Desk

[![CI](https://github.com/rjjadeja/rental-desk/actions/workflows/ci.yml/badge.svg)](https://github.com/rjjadeja/rental-desk/actions/workflows/ci.yml)

Rental Desk runs the counter of a rental shop: it turns a customer's message into a quote, shows what is free, and follows each booking from the advance to the returned deposit.

**Live:** [rental-desk.onrender.com](https://rental-desk.onrender.com) · **Customer page:** [/s/demo-rentals](https://rental-desk.onrender.com/s/demo-rentals) · **API docs:** [Swagger UI](https://rental-desk-api-hxav.onrender.com/swagger-ui.html)

**Demo login:** press "Open the demo shop" on the sign in page, or use shop `demo-rentals`, email `owner@demo.example`, password `demo-password`.

> The API runs on a free plan and sleeps when nobody uses it. The first visit can take a minute or more, and the page tells you while the server wakes up. All demo data is made up and is reset every six hours.

![Today at the counter: an overdue return, what goes out, and quotes to answer](docs/screenshots/dashboard.png)

## The problem

Small shops that rent out cameras, speakers or chairs often take bookings by message and keep them in a notebook or a spreadsheet. That fails in three places. The same camera is promised to two people. Nobody remembers how much of a deposit goes back after a late return with a scratch. And every "do you have two speakers from the 14th?" needs a look into three lists before anyone can answer.

## The solution

Rental Desk keeps the calendar, the stock and the money in one place, and lets the database guard the promise that matters most: one unit is never booked twice for the same time, even when two people press the button at the same moment.

Staff paste a customer's message and get a filled in quote to check. Customers can also pick dates and items on the shop's public page. From there each booking moves through hold, confirmation, handover and return, and the deposit settles itself from the late fee and the recorded damage.

## Features

- **Enquiry to quote.** Paste a message, check the items, dates and prices that were read from it, create the quote.
- **Tagged units and counted stock.** Track every camera by its tag, or just count 200 chairs. Each item has a daily rate, a deposit and a cleaning time between rentals.
- **Holds that expire.** Stock is reserved while the shop waits for the advance, and is free again after the deadline.
- **Handover and return.** A checklist at the counter, automatic late fees, damage with notes and photos.
- **Ledger for each booking.** Advance, balance, deposit, charges and what goes back to the customer.
- **Calendar.** Two or four weeks for every item and unit, with cleaning time and overdue items.
- **Public shop page.** Customers see what is free and send a request that arrives as a quote.
- **Reports.** Upcoming handovers and returns, overdue items, money earned by month, and how much each item was rented out.
- **Several shops, two roles.** Each shop only sees its own data. Owners manage prices, settings and users; staff run the counter.

## Screenshots

All taken from the running application with demo data.

| | |
|---|---|
| ![Enquiry to quote](docs/screenshots/enquiry-to-quote.png) **Enquiry to quote.** The message stays next to the form, with the matched words marked | ![Calendar](docs/screenshots/calendar.png) **Calendar.** Free quantity for each day, bookings for each unit, cleaning time hatched |
| ![Return with damage](docs/screenshots/return-with-damage.png) **Return with damage.** Late fee and damage come off the deposit | ![Booking with ledger](docs/screenshots/booking-ledger.png) **Booking and ledger.** Every payment and charge of one rental |
| ![Public shop page](docs/screenshots/public-shop.png) **Public shop page.** What a customer sees | ![Catalogue](docs/screenshots/catalogue.png) **Catalogue.** Rates, deposits and stock |

## Architecture

```mermaid
flowchart LR
    C[Customer browser] --> PUB[Public shop page]
    S[Shop staff browser] --> SPA[React staff app]
    PUB --> API
    SPA --> API[Spring Boot API]
    API --> SEC[Rate limit, sign in, shop of the request]
    SEC --> CAT[Catalogue]
    SEC --> BOOK[Bookings]
    SEC --> PAY[Ledger]
    SEC --> QUOTE[Quotes]
    QUOTE --> LLM[Language model]
    QUOTE --> RULES[Rule based parser]
    BOOK --> AVAIL[Availability and reservations]
    CAT --> DB[(PostgreSQL)]
    BOOK --> DB
    PAY --> DB
    AVAIL --> DB
    SCHED[Scheduler: hold expiry, overdue, demo reset] --> DB
```

More detail: [high level design](docs/architecture/hld.md), [low level design](docs/architecture/lld.md), [database schema](docs/architecture/schema.md), [API contract](docs/api/openapi.yaml) and the [decision records](docs/adr/README.md).

## Technology

| Choice | Reason |
|---|---|
| Java 21, Spring Boot 4 | Transactions, validation and security in one well supported stack |
| PostgreSQL | Range types and exclusion constraints reject overlapping reservations in the database itself |
| Flyway | The schema is versioned and applied when the app starts |
| React, TypeScript, TanStack Query | A typed client generated from the API contract, with server state handled in one place |
| Testcontainers | Concurrency tests need a real PostgreSQL, not a substitute |
| Playwright | Checks a whole rental in a real browser |
| Render and Neon | Free hosting for a small app and its database |

## The AI feature

A customer writes "Hi, need 2 speakers and a mixer from 14th to 16th for a wedding". A language model turns the text into structured data: phrases, quantities, dates and a name. That is all it does. The application matches the phrases to the catalogue, checks what is free and calculates the prices, so the model cannot invent an item or a price. A person checks the result before a quote exists.

- **Configuration.** `LLM_PROVIDER` is `gemini`, `groq` or `ollama`, with `LLM_API_KEY` and an optional `LLM_MODEL`.
- **Limits.** 8 seconds, at most one retry, a schema check of every answer, a cache for repeated messages and a cap on calls per minute.
- **Fallback.** Without a key, or when the provider fails, a rule based parser fills in the same form and the screen says so.
- **Privacy.** Phone numbers and email addresses are masked before the text leaves the app. A name in the message does reach the provider.

## Run it locally

You need Docker. No settings are required.

```bash
git clone https://github.com/rjjadeja/rental-desk.git
cd rental-desk
docker compose up --build
```

Then open <http://localhost:5181>. The API is on port 8081 and PostgreSQL on 5441.

To change a setting, copy [`.env.example`](.env.example) to `.env`. It explains every variable. These matter most:

| Variable | Meaning |
|---|---|
| `DATABASE_URL` | PostgreSQL address, required outside Docker Compose |
| `JWT_SECRET` | At least 32 bytes, required outside Docker Compose |
| `CORS_ALLOWED_ORIGINS` | Addresses of the website that may call the API |
| `LLM_PROVIDER`, `LLM_API_KEY` | Reads enquiries. Without a key the built in rules do it |
| `DEMO_MODE` | Creates the demo shop and resets it every six hours |

## Tests

| Suite | Tests |
|---|---|
| Backend unit | 148 |
| Backend integration, on a real PostgreSQL | 158 |
| Frontend | 72 |
| Browser, whole application | 4 |

All pass in GitHub Actions. Backend coverage is 97.1% of lines and 83.2% of branches.

```bash
cd backend && mvn verify          # needs Docker for PostgreSQL
cd frontend && npm ci && npm test
cd e2e && npm ci && npx playwright install chromium && npm test   # needs docker compose up
```

The [test report](docs/testing/report.md) lists what is covered and what is not.

## Deployment

A push to `main` runs all checks. When they pass, the same commit is deployed to Render and the live site is checked. The [deployment guide](docs/deployment.md) has every step for your own installation, including the database on Neon.

## How double booking is ruled out

Checking the calendar and then saving the booking is not enough. Two requests can both check, both find the camera free, and both save. Rental Desk closes that gap in the database.

**Tagged units.** Each reservation stores its period, including the cleaning time, as a PostgreSQL range. An exclusion constraint makes two active, overlapping periods for one unit impossible:

```sql
EXCLUDE USING gist (unit_id WITH =, period WITH &&) WHERE (active)
```

This holds for every client of the database, even a script that skips the application.

**Counted stock.** "At most 200 chairs at any moment" is a sum, and a constraint cannot check it. So a booking first locks the rows of all its items in one fixed order, then reads what is free, then saves. Requests for the same chairs take turns, and the fixed order avoids deadlocks between bookings with several items.

**Repeated clicks.** Creating a booking or a payment carries an `Idempotency-Key`. Sending the same request twice gives the first answer again instead of a second booking.

The tests send 20 requests for the same unit at the same moment, again and again, and expect exactly one to win: see [`ReservationConcurrencyIT`](backend/src/test/java/com/rentaldesk/reservation/ReservationConcurrencyIT.java), [ADR 0001](docs/adr/0001-postgresql-guarantees-unit-reservations.md) and [ADR 0002](docs/adr/0002-lock-items-in-database-order.md).

## Roadmap

- Confirmations and reminders by email
- Printable handover sheet and receipt
- Prices per week and for weekends
- Shared rate limits, so that more than one API instance can run

## Licence

[MIT](LICENSE)
