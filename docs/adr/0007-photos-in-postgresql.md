# 0007. Damage photos in PostgreSQL

Status: accepted  
Date: 2026-12-25

## Context

Damage reports include photos. The free host has no persistent disk, and another storage service would mean one more account and secret.

## Decision

Store photos as `bytea` in their own table behind a `PhotoStore` interface. At most 1 MB each after resizing in the browser, 4 per report and 50 MB per shop.

## Alternatives considered

- Local disk: files disappear with each restart.
- Object storage: the right choice for larger volume. The interface keeps that change local.

## Consequences

- Photos are part of the database backup and transaction.
- They use database storage, which the quota limits.
