# Design: Idempotency Keys for Payment Writes

Status: accepted (after the May 2026 duplicate refunds postmortem).

## Problem
Clients retry when a request times out. Without idempotency, a retried payment or refund can execute twice.

## Decision
Every write endpoint (create payment, cancel payment, create refund) requires an `Idempotency-Key` header.

- The key, a hash of the request body and the response are stored in PostgreSQL table `idempotency_keys` with a unique constraint on (merchant_id, key).
- Same key + same body: return the stored response (no second execution).
- Same key + different body: HTTP 409 with PAY-4091 or REF-4091.
- Keys expire after 24 hours.
- Redis may cache recent keys for speed, but PostgreSQL is the source of truth.

## Alternatives considered
1. Redis only: rejected, eviction can drop keys (this caused the May incident).
2. Client-generated payment ids as primary keys: rejected, not every client can be changed.

## Consequences
Write latency increases by about 2 ms for the extra insert. Storage grows by about 3 GB per month before expiry cleanup.
