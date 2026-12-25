# Deployment

The live installation uses free plans: [Render](https://render.com) runs the API and serves the website, [Neon](https://neon.com) holds the database. The API and the database are both in Singapore. `render.yaml` describes both Render services.

```mermaid
flowchart LR
    P[Push to main] --> T[Tests, secret scan, images, browser tests]
    T -->|all green| D[Deploy job]
    D --> A[API on Render]
    D --> W[Website on Render]
    A --> N[(Neon PostgreSQL)]
    D --> H[Health check of the live site]
```

## First installation

1. **Database.** Create a Neon project in the region of the API and a database named `rental_desk`. Copy the direct connection string, not the pooled one: the migrations need session locks. The app creates its tables and the extensions `btree_gist` and `pg_trgm` when it starts.
2. **Services.** In Render choose New, then Blueprint, and select this repository. Enter the values that `render.yaml` leaves open:

   | Service | Variable | Value |
   |---|---|---|
   | API | `DATABASE_URL` | The connection string from step 1 |
   | API | `CORS_ALLOWED_ORIGINS` | Address of the website, without a slash at the end |
   | API | `LLM_API_KEY` | Optional. Without it the built in rules read the enquiries |
   | Website | `VITE_API_BASE_URL` | Address of the API |

   Render may add letters to a name that is taken, so check both addresses. The website reads its variable when it is built. Deploy it again after a change.
3. **Automatic deploys.** Add the secret `RENDER_API_KEY` to the GitHub repository, and the variables `RENDER_API_SERVICE`, `RENDER_WEB_SERVICE` (service ids that start with `srv-`), `API_URL` and `WEB_URL`.

## Every later version

A push to `main` deploys by itself once all checks have passed. The deploy job starts one Render deploy per service for exactly that commit, waits until it is live and then calls the live health check. Render keeps the previous version running until the new one is healthy.

To return to an earlier version, choose Rollback on an earlier deploy in Render. Migrations only move forward, so check that the older version can work with the current tables.

## Behind the proxy

Rate limits need the real address of the visitor. `CLIENT_IP_HEADER=CF-Connecting-IP` names the header that the network in front of Render sets. A request that brings its own value for this header is refused before it reaches the app. On another host, only name a header that the proxy always overwrites, or leave the variable empty.

## Limits of the free plans

- The API sleeps after about 15 minutes without a visitor. The next request takes a minute or more, and the website says so while it waits. Nothing keeps the server awake on purpose.
- Scheduled jobs do not run while the server sleeps. They catch up after it wakes, and no rule depends on them being on time, see [ADR 0011](adr/0011-jobs-tolerate-a-sleeping-host.md).
- One instance is assumed, because the rate limits are counted in memory.

## Checks after a deploy

```bash
curl https://rental-desk-api-hxav.onrender.com/health
cd e2e && npm ci && npx playwright install chromium
WEB_URL=https://rental-desk.onrender.com npx playwright test demo-shop
```

The second part changes bookings of the demo shop, which is reset every six hours.
