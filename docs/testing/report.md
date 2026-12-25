# Test report

Figures from GitHub Actions, 25 December 2026. Every push runs all of these again, and the run shows the current numbers.

| Suite | Tests | Result |
|---|---|---|
| Backend, unit | 148 | All pass |
| Backend, integration with PostgreSQL | 158 | All pass |
| Frontend, components and logic | 72 | All pass |
| Browser, whole application | 4 | All pass |

Backend coverage from both suites together: **97.1% of lines, 83.2% of branches**. The build fails below the limits set in `backend/pom.xml`.

## The promise: no double booking

`ReservationConcurrencyIT` starts all requests of a round at the same moment, against a real PostgreSQL.

| Situation | Rounds | Expected and seen |
|---|---|---|
| 20 requests for one unit, overlapping dates | 10 | One booking, 19 conflicts |
| 10 requests for an item with several units | 5 | Every unit taken once, not more |
| 6 and 6 of 10 chairs | 5 | One fits, one is refused |
| 6 and 4 of 10 chairs | 5 | Both fit |
| Many small requests for counted stock | 5 | Never more than the stock |
| Two items requested in opposite order | 5 | No deadlock |
| The same `Idempotency-Key` in parallel | 5 | One booking |
| Two quotes for one unit accepted together | 5 | One hold |
| Confirmation while the hold expires | 5 | One clear final state |
| An overlapping insert that skips the application | 1 | Refused by the database |

## Other areas

| Area | Where |
|---|---|
| Cleaning time between rentals, invalid periods and quantities | `ReservationRulesIT` |
| Prices, late fees, settlement of the deposit, every allowed and forbidden status change | `PricingCalculatorTest`, `LateFeeCalculatorTest`, `SettlementCalculatorTest`, `BookingStateMachineTest` |
| Life of a booking including damage photos and conflicting edits | `BookingLifecycleIT` |
| One shop cannot reach data of another | `TenantIsolationIT`, `NativeQueryTest` |
| Missing, expired and changed tokens, owner only actions | `AuthenticationIT` |
| Slow, failing or wrong answers of the language model, and the rules without it | `AiGatewayTest`, `EnquiryIT`, `RuleBasedParserTest` |
| Public page: rate limits and no customer data | `PublicShopIT` |
| The running API offers exactly the operations of `openapi.yaml` | `ContractIT` |

## In the browser

Playwright drives the containers of `docker compose`:

1. A new shop signs up, adds items, turns a pasted message into a quote, confirms, hands over, takes back with damage, settles, and sees its report.
2. A late return with a damage photo is charged against the deposit.
3. A visitor sends a request on the public page, and the shop sees the quote.
4. A page of the shop asks a stranger to sign in.

## On the live site

Checked on 25 December 2026 after the first deploy:

- Browser tests 2 to 4 pass against the live address.
- An enquiry was read by the language model. Without a key, the built in rules take over (checked locally and in the pipeline).
- 20 wrong logins sent at once, each with a different made up client address: 10 were answered and 10 refused by the rate limit. A made up `CF-Connecting-IP` never reaches the app.

## Known gaps

- Browser tests run in Chromium only.
- There is no load test. The free server has a tenth of a processor, so its speed says little about the application.
- The language model is replaced by a stub in the automatic tests. Its real answers were only checked by hand.
