# 0009. Language model with a rule based fallback

Status: accepted  
Date: 2026-12-25

## Context

Customers write enquiries in free text. A language model reads them well, but it can be slow, unavailable, over quota or wrong.

## Decision

Use the model only to turn text into structured data that must match a JSON schema. Matching to the catalogue, availability and prices are calculated by the application. A rule based parser gives the same structure when the model fails for any reason. A person always reviews the result and creates the quote. Phone numbers and emails are removed before the call.

## Alternatives considered

- Let the model choose items and prices: invented items or prices could reach a customer.
- No fallback: a core screen would depend on a free quota.

## Consequences

- The endpoint never fails because of the provider.
- The parser understands fewer phrasings, which the interface says openly.
