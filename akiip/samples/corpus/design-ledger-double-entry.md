# Design: Double-Entry Ledger

## Goal
Every money movement is recorded as balanced entries, so balances can always be explained and reconciled.

## Model
- `ledger_accounts`: one per merchant wallet, settlement account and fee account.
- `ledger_entries`: immutable rows (account, amount, direction DEBIT/CREDIT, transaction id).
- Every transaction writes at least two entries whose debits equal credits. The database enforces this with a deferred constraint trigger.

## Why entries are immutable
Corrections are new reversing entries, never updates. This keeps a full audit trail, which auditors and the settlement team rely on.

## Throughput
Writes arrive through Kafka topic `payments.events` (consumer group `ledger-writer`). The table is partitioned by month. Peak load is 3,000 entries per second.

## Known risks
- Bulk backfills create bloat and slow writes (see incident INC-2026-1187).
- Consumer lag makes balances stale; the merchant dashboard shows a "balance as of" timestamp.
