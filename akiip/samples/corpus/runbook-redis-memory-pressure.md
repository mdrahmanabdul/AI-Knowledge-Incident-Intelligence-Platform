# Redis Memory Pressure

## Alert
`alertname=RedisMemoryHigh` fires above 85% of `maxmemory` on the session cache cluster.

## What happens if ignored
With the `allkeys-lru` policy Redis evicts keys. Idempotency keys stored in Redis may be evicted early, which can let a duplicate payment request through (see the idempotency design doc).

## Diagnosis
- `redis-cli info memory` shows used memory and fragmentation ratio.
- `redis-cli --bigkeys` finds unusually large keys.
- A fragmentation ratio above 1.5 means memory is wasted; a restart of a replica followed by failover fixes it.

## Mitigation
1. Remove keys without a TTL that should have one (a known bug once stored rate-limit counters forever).
2. Scale the cluster memory one step.
3. Make sure idempotency keys live in PostgreSQL, not only in Redis.
