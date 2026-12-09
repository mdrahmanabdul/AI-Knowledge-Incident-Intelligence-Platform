-- Day 21: past incidents of the fictional payments platform, matching the postmortems in samples/corpus.
-- They give similar-incident search and the trends page something to work with.
--   docker exec -i akiip-postgres psql -U akiip -d akiip < samples\seed-past-incidents.sql
-- Re-running is safe (ON CONFLICT DO NOTHING).
INSERT INTO incident (id, tenant_id, source, external_id, title, service, severity, status, alert_name, summary,
                      root_cause, root_cause_category, resolution, error_signatures, started_at, acknowledged_at,
                      resolved_at, created_by)
VALUES
('10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000001', 'MANUAL', 'seed-2026-03-switch',
 'UPI switch outage after adapter config change', 'upi-switch-adapter', 'SEV1', 'RESOLVED', 'UpiSwitchTimeoutHigh',
 '38% of UPI collect requests failed for 47 minutes; timeouts with ERR-1042 and HTTP 504.',
 'A refactoring renamed tls.session.cache.size; the old key was ignored and the TLS session cache defaulted to 0, so every request did a full TLS handshake.',
 'CONFIG_CHANGE', 'Rolled back the configuration change; added canary deployments and fail-on-unknown-config.',
 '{ERR-1042}', '2026-03-14 12:32:00+00', '2026-03-14 12:36:00+00', '2026-03-14 13:19:00+00', 'seed'),
('10000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000001', 'MANUAL', 'seed-2026-05-refunds',
 'Duplicate refunds paid after client retries', 'refund-api', 'SEV2', 'RESOLVED', 'RefundAmountAnomaly',
 '212 refunds paid twice (INR 4.1 lakh); detected by Finance reconciliation.',
 'Idempotency keys were stored only in Redis, which evicted them under memory pressure (RedisMemoryHigh).',
 'DEPENDENCY', 'Idempotency keys moved to PostgreSQL with a unique constraint; REF-4091 returned on reuse.',
 '{REF-4091}', '2026-05-09 05:30:00+00', '2026-05-09 07:00:00+00', '2026-05-09 11:30:00+00', 'seed'),
('10000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000001', 'MANUAL', 'seed-2026-08-dns',
 'Internal DNS failure: services cannot resolve each other', 'coredns', 'SEV2', 'RESOLVED', 'CoreDnsErrorsHigh',
 'UnknownHostException across services; UPI and refunds failed with HTTP 503 for 22 minutes.',
 'Both CoreDNS replicas ran on one node, which ran out of memory because of a batch job without limits.',
 'CAPACITY', 'Pod anti-affinity and PDB for CoreDNS, NodeLocal DNSCache, mandatory memory limits.',
 '{UnknownHostException}', '2026-08-21 08:10:00+00', '2026-08-21 08:13:00+00', '2026-08-21 08:32:00+00', 'seed'),
('10000000-0000-0000-0000-000000000004', '00000000-0000-0000-0000-000000000001', 'MANUAL', 'seed-2026-11-ledger',
 'Ledger write latency and consumer lag (INC-2026-1187)', 'ledger-writer', 'SEV3', 'RESOLVED', 'KafkaConsumerLagHigh',
 'Ledger writes slowed from 15 ms to 900 ms p99; balances up to 25 minutes stale.',
 'Autovacuum could not keep up with ledger_entries after a 40 million row backfill; table bloat slowed index scans.',
 'CAPACITY', 'Paused the backfill, ran VACUUM (ANALYZE); backfills now in batches of 1 million rows.',
 '{}', '2026-11-18 04:42:00+00', '2026-11-18 04:50:00+00', '2026-11-18 05:35:00+00', 'seed'),
('10000000-0000-0000-0000-000000000005', '00000000-0000-0000-0000-000000000001', 'MANUAL', 'seed-2026-10-kafka',
 'ledger-writer rebalance storm after fraud enrichment change', 'ledger-writer', 'SEV3', 'RESOLVED', 'KafkaConsumerLagHigh',
 'Lag climbed to 30k; repeated "Revoking previously assigned partitions" and CommitFailedException.',
 'A new fraud enrichment call added 400 ms per message, so batches exceeded max.poll.interval.ms.',
 'CODE_CHANGE', 'Reduced max.poll.records from 500 to 100; moved fraud enrichment out of the ledger consumer.',
 '{CommitFailedException}', '2026-10-12 08:32:00+00', '2026-10-12 08:33:00+00', '2026-10-12 09:01:00+00', 'seed')
ON CONFLICT (tenant_id, source, external_id) DO NOTHING;
