# PostgreSQL Connection Pool Exhausted

## Symptoms
- Services log `HikariPool-1 - Connection is not available, request timed out after 30000ms`.
- API latency jumps; clients receive HTTP 503 with error code DB-5003.
- Alert `alertname=PostgresConnectionsSaturated` fires above 90% of `max_connections`.

## Common causes
1. A long-running transaction holds connections (often a report query started by a person).
2. A deployment raised the pool size of many pods at once: 40 pods x 20 connections exceeds the server limit of 500.
3. Connection leak: code that opens a transaction and never commits.

## Diagnosis
Run on the primary:

```sql
SELECT pid, usename, state, now() - xact_start AS age, left(query, 80)
FROM pg_stat_activity ORDER BY age DESC NULLS LAST LIMIT 20;
```

Sessions `idle in transaction` older than a few minutes are suspects.

## Mitigation
- Cancel the offending query: `SELECT pg_cancel_backend(<pid>);` (try cancel before terminate).
- Lower the pool size per pod back to 10 and restart the deployment.
- Route read-only reports to the replica.
