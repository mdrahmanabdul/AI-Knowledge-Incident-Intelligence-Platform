# Runbook: documents don't get indexed

Symptoms: the upload job is `FAILED`, or a version stays in `PARSING`, `CHUNKING` or `EMBEDDING`; new documents
can't be found in search.

## The pipeline
`POST /api/v1/documents` → outbox row → Kafka `document.raw.v1` → parse → `document.parsed.v1` → chunk + redact →
`document.chunked.v1` → embed → `document.indexed.v1`. Each worker retries, then sends the message to
`<topic>.dlq`. Deletes go through `document.deleted.v1`.

## Diagnose
1. `GET /api/v1/ingestion-jobs/{jobId}` (the Documents page polls it): `status`, `versionStatus`, `errorCount`,
   `errorSample`.
2. Parse errors (`errorSample` mentions the file type): encrypted or scanned PDF without text, an unsupported format.
   Convert the file (text PDF, DOCX, Markdown) and upload again.
3. Stuck without errors: is the outbox draining? `SELECT count(*) FROM outbox WHERE published_at IS NULL;`
   Growing = Kafka unreachable (`docker compose ps redpanda`, `rpk cluster health`).
4. Messages in a DLQ: `docker exec -it akiip-redpanda rpk topic consume document.chunked.v1.dlq -n 5`; the headers
   carry the exception.
5. Embedding errors: Ollama down or `nomic-embed-text` missing (see [llm-unavailable.md](llm-unavailable.md)).

## Mitigate
- Fix the cause, then upload the same file again: an unchanged file is reported as a duplicate, so for a failed
  version delete the document first or upload with a small change; a fixed worker picks up new messages at once.
- Kafka was down: once it is back, the outbox relay publishes everything that was waiting, in order.

## Verify
The job is `SUCCEEDED` with `chunksIndexed > 0`; a search for a distinctive phrase from the document finds it.
