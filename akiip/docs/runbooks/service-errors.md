# Runbook: 5xx errors or slow search

Alerts: `AkiipServerErrors` (a service answers 5xx to more than 5% of requests for 5 min), `AkiipSlowSearch`
(p95 search above 3 s).

## Diagnose
1. Which service? The alert's `application` label; Grafana "5xx share" and "p95 HTTP latency".
2. The error body is problem+json with a `type`: `database-unavailable`, `search-unavailable`,
   `service-unavailable` (the gateway couldn't reach a service, named in `detail`), `llm-unavailable`.
3. Find the request in the logs: every response carries `X-Request-Id`; log lines carry tenant and user.
4. Dependencies, in this order: PostgreSQL (`docker compose ps`, `pg_isready`), Keycloak (401s everywhere means
   tokens can't be validated or the realm was re-imported), Redpanda (ingestion only), the object store (uploads
   and previews of original files), the reranker (search only, it degrades gracefully).
5. Slow search: `EXPLAIN ANALYZE` the vector query from the query-service debug log; a sequential scan on
   `chunk_embedding` means the HNSW index is missing or the filter is too selective (pgvector below 0.8 has no
   iterative scans).

## Mitigate
- Restart the failing dependency, then the service if its connection pool doesn't recover
  (`docker compose restart <service>` with `--profile apps`).
- Database full or slow: `VACUUM ANALYZE chunk, chunk_embedding;` check disk space of the `postgres-data` volume.
- One bad document causing errors: delete it (Documents → Delete), it disappears from search at once.

## Verify
5xx share back under 1%; `GET /actuator/health` of the service is `UP`.
