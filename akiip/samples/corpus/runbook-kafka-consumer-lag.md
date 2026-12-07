# Kafka Consumer Lag Runbook

## When this fires
`alert: KafkaConsumerLagHigh` fires when consumer group `ledger-writer` is more than 50,000 messages behind on topic `payments.events`.

## Why it matters
The ledger is updated from Kafka. High lag means balances shown to merchants are stale, and settlement may start with missing entries.

## Diagnosis
- Check if consumers are running: `kubectl get pods -l app=ledger-writer`.
- Look for rebalance storms in the logs: repeated `Revoking previously assigned partitions` lines mean consumers keep restarting.
- `CommitFailedException` in the logs means processing a batch takes longer than `max.poll.interval.ms` (5 minutes).
- Check the database: slow ledger inserts are the most common cause of lag.

## Fix
1. If pods crash-loop, roll back the last deployment.
2. If processing is slow, reduce `max.poll.records` from 500 to 100 so each batch finishes in time.
3. Scale out: the topic has 12 partitions, so up to 12 consumers help. More than 12 do nothing.

## Do not
Do not reset consumer offsets to latest. Skipped events are lost from the ledger and must be replayed by hand.
