# Postmortem: Duplicate Refunds, 9 May 2026

Severity: SEV-2. 212 refunds were paid twice, total INR 4.1 lakh, all recovered within 10 days.

## Summary
A merchant's client retried refund requests after timeouts. Our refund API accepted the retries as new refunds because the idempotency key was checked in Redis only, and Redis had evicted the keys under memory pressure (`RedisMemoryHigh` had been firing for two days).

## Detection
Finance noticed the mismatch in the daily reconciliation report; no alert caught it. Error code REF-4091 (duplicate refund) was never raised because the duplicate check passed.

## Root cause
Idempotency keys had a single storage location with an eviction policy.

## Fixes
1. Idempotency keys are now stored in PostgreSQL with a unique constraint; Redis is only a cache in front of it.
2. A new alert `alert: RefundAmountAnomaly` compares hourly refund totals with the 4-week average.
3. The refund API returns HTTP 409 with REF-4091 when a key is reused with a different amount.

## Lesson
Anything that protects money must not live only in a cache.
