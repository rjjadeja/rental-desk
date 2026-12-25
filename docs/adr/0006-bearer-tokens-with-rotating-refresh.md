# 0006. Bearer tokens with rotating refresh tokens

Status: accepted  
Date: 2026-12-25

## Context

The frontend and the API run on different sites of the hosting provider. Cookies between them would be third party cookies, which browsers increasingly block.

## Decision

Access token: JWT, HS256, 15 minutes, kept in memory. Refresh token: opaque, 7 days, at most 30 days per session, stored as a hash, replaced on each use. Using an old one revokes the session, with 10 seconds of tolerance for lost responses. The browser keeps the refresh token in `localStorage`.

## Alternatives considered

- `HttpOnly` cookie: better against script injection, but unreliable across sites. It becomes the better choice with one custom domain.
- Long lived access token: cannot be revoked.

## Consequences

- Script injection could steal a refresh token. Rotation, reuse detection, a strict content security policy and no raw HTML rendering reduce the risk.
- No cookies, so no cross site request forgery.
- Deactivating a user takes full effect after at most 15 minutes.
