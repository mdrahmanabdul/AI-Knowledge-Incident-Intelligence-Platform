# 0003. Ingestion as a Kafka pipeline fed by a transactional outbox

Status: Accepted (Days 5-9)

## Context
Uploading a document must answer quickly, while parsing, chunking, PII redaction and embedding take seconds to
minutes and can fail (a corrupt PDF, Ollama restarting). A crash between "row saved" and "message sent" must not lose
or duplicate work.

## Decision
- The upload stores the file in S3-compatible storage (RustFS locally), writes `document`, `document_version`,
  `ingestion_job` and an `outbox` row in one transaction, and returns `202` with a job URL.
- An outbox relay publishes outbox rows to Kafka (Redpanda locally); workers for parse, chunk, embed and purge consume
  them. Each step is idempotent (content hash, version number), retries with back-off, then dead-letters to
  `<topic>.dlq` with the error recorded on the job.
- Unchanged content (same SHA-256) is a duplicate and creates no new version.

## Consequences
- Uploads are fast and safe to retry; a failed step can be replayed from the DLQ.
- At-least-once delivery means every consumer must tolerate repeats (they do: upserts keyed by version and chunk).
- More moving parts locally (Kafka, object store); Testcontainers covers them in CI.

## Alternatives considered
- `@Async` in the upload service: loses work on restart and can't be scaled separately.
- Publishing to Kafka directly in the request: the dual-write problem (DB committed, message lost or vice versa).
