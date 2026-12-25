# 0004. Tenant isolation in layers

Status: accepted  
Date: 2026-12-25

## Context

All shops share one database. A single query without a tenant condition would expose another shop's customers. The ORM does not add conditions to native SQL.

## Decision

Take the tenant only from the signed token or the public slug. Map `tenant_id` with Hibernate `@TenantId`, so that queries and loading by id are filtered automatically and nothing is found without a context. Require a `:tenantId` parameter in native SQL and check it with an automated test. Use composite foreign keys that include `tenant_id`. Answer 404 for another shop's resources.

## Alternatives considered

- A manually enabled Hibernate filter: if enabling it is forgotten, everything is visible.
- Row level security: strong, but it needs a session variable per transaction and a separate database role, and makes migrations and jobs harder. It can be added later without changing the API.
- One schema or database per shop: too heavy for free hosting.

## Consequences

- Wider keys and indexes.
- Jobs that work across shops must set the tenant for each unit of work.
