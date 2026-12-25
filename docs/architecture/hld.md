# High level design

Rental Desk is a multi tenant booking system for shops that rent things by date. This document shows the components, how data flows and where it runs. Details are in [lld.md](lld.md) and [schema.md](schema.md). Decisions and their reasons are in [../adr](../adr).

## 1. Context

```mermaid
flowchart LR
    CUST[Customer] -->|checks dates, sends a request| RD[Rental Desk]
    STAFF[Shop staff] -->|quotes, bookings, handover, return| RD
    OWNER[Shop owner] -->|catalogue, settings, reports, users| RD
    RD -->|enquiry text without phone or email| LLM[Language model provider]
```

## 2. Components

```mermaid
flowchart LR
    C[Customer browser] --> PUB[Public shop page]
    S[Shop staff browser] --> SPA[React admin app]
    PUB --> SEC
    SPA --> SEC
    subgraph API[Spring Boot application]
        SEC[Rate limit, security and tenant context]
        SEC --> AUTH[Auth and users]
        SEC --> CAT[Catalogue]
        SEC --> CUS[Customers]
        SEC --> QUOTE[Quotes]
        SEC --> BOOK[Bookings]
        SEC --> LED[Ledger and photos]
        SEC --> REP[Reports]
        QUOTE --> BOOK
        QUOTE --> LLM[LLM provider interface]
        QUOTE --> RULES[Rule based parser]
        BOOK --> AVAIL[Availability and reservations]
        BOOK --> LED
        SCHED[Scheduler: expiry, overdue, cleanup, demo reset]
        SCHED --> AVAIL
        SCHED --> BOOK
    end
    AUTH --> DB[(PostgreSQL)]
    CAT --> DB
    CUS --> DB
    BOOK --> DB
    LED --> DB
    AVAIL --> DB
    REP --> DB
    LLM --> EXT[Gemini, Groq or Ollama]
```

| Component | Responsibility |
|---|---|
| React application | One build that serves the staff application and the public shop page at `/s/{shopSlug}` |
| Security and tenant context | Checks the token, fixes the shop for the request, applies rate limits |
| Availability and reservations | The only code that reads or writes reservation tables |
| Bookings | State machine, pricing and transitions |
| Ledger and photos | Payments, late fees, damage, deposit settlement |
| Quotes | Enquiry text to a reviewed quote, with a fallback that needs no external service |
| Scheduler | Convenience jobs. Correctness never depends on them running on time |
| PostgreSQL | All state, including photos, and the final guarantee against double booking |

The backend is one deployable application with modules by feature. The amount of traffic and the need for transactions across bookings, stock and money give no reason to split it.

## 3. Data flow

### 3.1 Enquiry to closed booking

```mermaid
flowchart LR
    E[Enquiry text] --> P[Parse and match]
    P --> R{Staff review}
    W[Public request] --> Q
    R --> Q[QUOTE, nothing reserved]
    Q --> H[HOLD, stock reserved]
    D[Direct booking] --> H
    H --> C[CONFIRMED, advance recorded]
    C --> O[HANDED_OVER, deposit held]
    O --> T[RETURNED, late fee added]
    T --> Z[CLOSED, deposit settled]
```

### 3.2 Writing a booking

```mermaid
flowchart TD
    A[Request with token and Idempotency-Key] --> B[Tenant from token]
    B --> C[Begin transaction]
    C --> D{Key seen before?}
    D -- yes --> E[Return the stored response]
    D -- no --> F[Lock item rows in id order]
    F --> G{Enough stock in the period?}
    G -- no --> H[Roll back, 409 with taken periods]
    G -- yes --> I[Insert booking, lines and reservations]
    I --> J{Exclusion constraint satisfied?}
    J -- no --> H
    J -- yes --> K[Store response and commit]
```

### 3.3 Personal data

```mermaid
flowchart LR
    T[Enquiry text] --> M[Mask phone and email]
    M --> L[Language model]
    T --> DB[(PostgreSQL)]
    DB --> API[API for the same shop only]
    API --> LOG[Logs: identifiers and codes only]
```

A name in an enquiry does reach the provider, because recognising it is part of the task. The public page never returns customer data.

## 4. Deployment topology

```mermaid
flowchart LR
    U[User] --> ST[Render static site: React build]
    U --> WS[Render web service: Spring Boot in Docker, 512 MB]
    WS --> NEON[(Neon PostgreSQL)]
    WS --> LLMP[LLM provider API]
    GH[GitHub Actions: lint, test, build] --> WS
    GH --> ST
```

The browser loads the application from the static site and then calls the API directly across origins with a bearer token.

Local environment with Docker Compose:

```mermaid
flowchart LR
    B[Browser] --> W[web: port 5181]
    B --> A[api: port 8081]
    A --> P[(db: PostgreSQL, port 5441)]
```

| Property of the free hosting | Consequence in the design |
|---|---|
| The service stops after about 15 minutes without traffic and needs about a minute to start | "Waking the server" state in the frontend, jobs also run at startup, deadlines are checked in requests |
| No persistent disk | Photos are stored in PostgreSQL behind an interface |
| 512 MB of memory | Serial garbage collector, `-XX:MaxRAMPercentage=75`, 5 database connections, no server side image processing |
| One instance | Rate limits in memory. Locks and jobs would also be safe with several instances |

## 5. Quality attributes

| Attribute | How it is reached |
|---|---|
| No double booking | Exclusion constraint for units, row lock for counted stock, one lock order for all code paths |
| Safe retries | Idempotency record in the same transaction as the work |
| Tenant isolation | Tenant from the token, ORM level condition, checked native SQL, composite foreign keys |
| Correct money | `numeric(12,2)`, append only ledger, settlement calculated from the ledger |
| Works without the language model | Rule based parser behind the same endpoint and the same response |
| Traceability | Audit entry for each change, `traceId` in every error and log line |

## 6. Limits

1. A booking is handed over and returned as a whole. Partial returns are not supported.
2. The ledger has no correction entry. A wrong payment or damage charge cannot be reversed in the application.
3. No online payments, no delivery planning, no marketplace across shops, no notifications by email or message.
4. An issued access token stays valid for up to 15 minutes after a user is deactivated.
5. Photos in the database suit a small volume. Object storage can replace `PhotoStore` when the volume grows.
