# AKIIP

AI Knowledge and Incident Intelligence Platform: a Maven multi-module Spring Boot workspace.

## Requirements

- Java 21
- Maven 3.9+
- Docker Desktop (running): local stack + Testcontainers
- Ollama (native Windows install) with `ollama pull qwen3:4b` (chat) and `ollama pull nomic-embed-text` (embeddings)

## Build

```bash
mvn clean verify
```

The root POM manages Spring Boot, Spring AI, and Testcontainers versions. Java services and shared libraries are Maven modules. Contracts, evaluation, MCP servers, web app, deploy assets, and docs hold assets for their respective stacks.

## Local development

### 1. Start the local stack (Day 2)

```powershell
docker compose -f deploy/docker-compose/docker-compose.yml up -d
docker compose -f deploy/docker-compose/docker-compose.yml ps
```

| Service | From your laptop | Login |
|---|---|---|
| PostgreSQL 17 + pgvector | `localhost:5433`, db `akiip` | akiip / akiip |
| Redis | `localhost:6380` | none |
| Redpanda (Kafka API) | `localhost:19092` | none |
| Object storage, S3 API (RustFS) | `http://localhost:9010` | akiip-dev / akiip-dev-secret-change-me |
| Object storage console | `http://localhost:9011` | same |
| Keycloak admin | `http://localhost:8180` | admin / admin |
| Ollama (native, not in compose) | `http://localhost:11434` | none |

Host ports are non-default on purpose so they don't clash with other local projects.
MinIO no longer publishes free Docker images, so the S3-compatible store is RustFS (same S3 API).

### 2. Database schema + tests (Day 3)

```powershell
mvn -pl ingestion-service -am test
```

Testcontainers starts its own throwaway PostgreSQL + pgvector container, runs Flyway, and verifies:
all 9 tables exist, entities save and read back, and pgvector returns the nearest chunk.

```powershell
mvn -pl ingestion-service spring-boot:run
# log should show: Successfully applied N migrations to schema "public" (V1, then V2 + dev seed on Day 5)
docker exec -it akiip-postgres psql -U akiip -d akiip -c "\dt"
```

Rule: never edit `V1__init.sql` after it ran; add `V2__...sql` instead.

### 3. Security: Keycloak login + JWT (Day 4)

Every API call (except `/actuator/health` and `/actuator/info`) needs a Keycloak access token.
The `akiip` realm is imported automatically from `deploy/docker-compose/keycloak/akiip-realm.json`
when the Keycloak container is created. After pulling a changed realm file:

```powershell
docker compose -f deploy/docker-compose/docker-compose.yml up -d --force-recreate keycloak
```

**Test users** (realm `akiip`, all in tenant `00000000-0000-0000-0000-000000000001`):

| User / password | Groups | Can call `/api/v1/admin/ping` |
|---|---|---|
| alice / alice | payments-team, sre | no (403) |
| bob / bob | payments-team | no (403) |
| carol / carol | platform-admins | yes |

**Clients:** `akiip-web` (React app, Authorization Code + PKCE), `akiip-cli` (local dev only,
password grant for curl/Postman), `akiip-api` (the audience our services require).

**Get a token and call the API (PowerShell):**

```powershell
$token = (Invoke-RestMethod -Method Post `
  -Uri http://localhost:8180/realms/akiip/protocol/openid-connect/token `
  -Body @{ client_id='akiip-cli'; grant_type='password'; username='alice'; password='alice' }).access_token

Invoke-RestMethod http://localhost:8081/api/v1/me -Headers @{ Authorization = "Bearer $token" }
```

Expected: your username, `tenantId` and `groups`. Without the header you get
`401` with an `application/problem+json` body. Paste the token into https://jwt.io to see its claims.

What the services check on every request: signature (Keycloak's public keys), issuer
`http://localhost:8180/realms/akiip`, expiry, and audience `akiip-api`. Keycloak groups become
authorities `GROUP_<name>` for `@PreAuthorize`. All errors use RFC 9457 problem details.

Security tests (no Keycloak needed, they use fake tokens):

```powershell
mvn -pl query-service -am test
```

### 4. Upload a document (Day 5)

`POST /api/v1/documents` (ingestion-service, port 8082) accepts a file, stores the raw bytes in
object storage (RustFS, bucket `akiip-raw`, created on first upload) and records it in Postgres.
It answers immediately; parsing, chunking and embedding happen later in the background.

```powershell
mvn -pl ingestion-service spring-boot:run      # second terminal; needs the compose stack + $token from step 3

Set-Content runbook.md "# UPI timeout runbook`nIf the switch times out, restart the adapter."
curl.exe -i -H "Authorization: Bearer $token" -F "file=@runbook.md" -F "docType=RUNBOOK" http://localhost:8082/api/v1/documents
```

| Upload | Response |
|---|---|
| New file | `202 Accepted`, `Location: /api/v1/ingestion-jobs/{id}`, `versionNo: 1` |
| Exactly the same bytes again (any file name) | `200 OK`, `duplicate: true`, the existing ids; nothing new stored or queued |
| Same file name, changed content | `202 Accepted`, `versionNo: 2` |
| Empty file / unsupported type (e.g. `.exe`) / over 50 MB | `400` / `415` / `413` problem+json |

Supported types: `.pdf .docx .md .markdown .txt .log .html .htm .json .yaml .yml`.
Optional form fields: `docType` (`RUNBOOK`, `POSTMORTEM`, `API_SPEC`, ... default `OTHER`) and `title`.

Poll the job (same tenant only; other tenants get `404`):

```powershell
Invoke-RestMethod http://localhost:8082/api/v1/ingestion-jobs/<ingestionJobId> -Headers @{ Authorization = "Bearer $token" }
```

It moves `QUEUED` -> `RUNNING` within seconds once the parse worker picks it up (step 5). In one database transaction the
upload writes `document`, `document_version` (with the SHA-256 `content_hash`), `ingestion_job` and an
`outbox` row (`document.raw.v1`). See them with:

```powershell
docker exec -it akiip-postgres psql -U akiip -d akiip -c "select id, event_type, published_at from outbox order by id desc limit 5;"
```

The raw file is visible in the RustFS console at http://localhost:9011 (akiip-dev / akiip-dev-secret-change-me)
under `akiip-raw/tenants/<tenantId>/raw/<sha256>`.

Upload tests (start a real Postgres and RustFS in Docker):

```powershell
mvn -pl ingestion-service -am test
```

### 5. Event pipeline + parsing (Day 6)

After an upload, everything else happens in the background inside ingestion-service:

```
upload -> outbox row --(outbox relay, every 1 s)--> Kafka topic document.raw.v1
       -> parse worker: download raw file -> PDFBox / POI / flexmark / jsoup -> heading sections
       -> parsed JSON to RustFS: akiip-raw/tenants/<tenant>/parsed/<versionId>.json
       -> version PARSED + outbox row document.parsed.v1 (picked up by the chunk worker, step 6)
```

| Topic | Meaning |
|---|---|
| `document.raw.v1` | An upload was accepted; the raw file is in storage |
| `document.parsed.v1` | Text extracted into sections; parsed JSON is in storage |
| `document.chunked.v1` | Chunks saved for a version (picked up by the embedding worker, step 7) |
| `document.indexed.v1` | Every searchable chunk has a vector: the document is searchable |
| `document.deleted.v1` | A document was deleted and hidden; picked up by the purge worker (step 8) |
| `document.raw.v1.dlq`, `document.parsed.v1.dlq`, `document.chunked.v1.dlq` | Dead-letter queues: still failing after 3 retries (2 s apart); job is `FAILED` |

Watch it work (needs the compose stack, ingestion-service and `$token` from step 3):

```powershell
curl.exe -H "Authorization: Bearer $token" -F "file=@C:\path\to\some.pdf" -F "docType=RUNBOOK" http://localhost:8082/api/v1/documents
# a few seconds later the job shows "status": "SUCCEEDED" and "versionStatus": "INDEXED"
Invoke-RestMethod http://localhost:8082/api/v1/ingestion-jobs/<ingestionJobId> -Headers @{ Authorization = "Bearer $token" }

docker exec -it akiip-redpanda rpk topic list
docker exec -it akiip-redpanda rpk topic consume document.parsed.v1 -n 1
```

The parsed JSON is in the RustFS console (http://localhost:9011) under `akiip-raw/tenants/.../parsed/`.
It lists `sections`, each with `headingPath`, `level`, `pageNo` (PDF) and `text`.
Headings come from Markdown `#`, HTML `h1`-`h6`, Word "Heading 1..9" styles and PDF bookmarks.

A broken file goes to the DLQ:

```powershell
Set-Content broken.pdf "this is not a pdf"
curl.exe -H "Authorization: Bearer $token" -F "file=@broken.pdf" http://localhost:8082/api/v1/documents
# ~10 s later: job "status": "FAILED" with an errorSample, and the message is in the DLQ:
docker exec -it akiip-redpanda rpk topic consume document.raw.v1.dlq -n 1
```

While parsing and chunking run, the job is `RUNNING`; it becomes `SUCCEEDED` once embedding is done (step 7).

Tests: `DocumentParsersTest` (no Docker) checks every format; `IngestionPipelineTest` runs the
whole flow with Postgres, RustFS and Redpanda in Docker:

```powershell
mvn -pl ingestion-service -am test
```

### 6. Chunking (Day 7)

The chunk worker (consumer group `akiip-chunker`) reads `document.parsed.v1`, loads the parsed JSON
and writes rows to the `chunk` table, all in one transaction:

```
section "Runbook > Diagnosis"      chunks never span two headings
  PARENT  (up to 1200 tokens)      what the LLM will read as context
    CHILD (200-400 tokens)         what search will match against   (parent_chunk_id -> PARENT)
    CHILD ...
```

- **Splitting** cuts at the most natural boundary that fits: blank line, line break, sentence end,
  `;`/`,`, space, and only then a hard cut. A tiny last piece is rebalanced with the one before it.
- **Tokens** are estimated (words cost length/4, punctuation 1), slightly over-counting on purpose.
- **OpenAPI** specs (`.yaml`/`.json` with `openapi:` or `swagger:` + `paths:`) get one CHILD chunk per
  operation (`POST /payments/{id}/refund` with parameters, body, responses) and one SUMMARY chunk
  listing all operations.
- **Metadata** (`chunk.metadata`, JSON): `errorCodes` (ERR-1042, ORA-00942, "response code U30"),
  `httpStatuses`, `exceptions`, `alertNames` ("alertname=UpiSwitchTimeoutHigh", "[FIRING] KafkaLagHigh");
  API chunks also get `httpMethod`, `path`, `operationId`, `tags`.
- **Deterministic ids**: `UUID(documentId | versionNo | level | ordinal)`, so a duplicate event can't
  create duplicate rows. When version 2 is chunked, version 1's chunks get `is_latest = false`.

See the chunks of your last upload:

```powershell
docker exec -it akiip-postgres psql -U akiip -d akiip -c "select chunk_level, ordinal, section_path, token_count, metadata from chunk order by created_at desc, chunk_level desc, ordinal limit 10;"
```

Sizes are configurable in `application.properties` (`akiip.chunking.*`). Unit tests (no Docker):
`RecursiveTextSplitterTest`, `ChunkMetadataExtractorTest`, `DocumentChunkerTest`.

### 7. Embeddings (Day 8)

The embedding worker (consumer group `akiip-embedder`) reads `document.chunked.v1` and gives every
searchable chunk (CHILD and SUMMARY; PARENTs are only read, never searched) a 768-number vector from
local Ollama `nomic-embed-text`, stored in `chunk_embedding` with an HNSW index for fast similarity search.

- **What is embedded**: `section path + chunk text`, prefixed with `search_document: ` (nomic-embed-text
  was trained with these prefixes; questions will get `search_query: ` on the query side).
- **Embedding cache**: key = SHA-256 of that text + model name (`embedding_cache` table). Upload a new
  version of a document and only the chunks whose text changed go to the model.
- **Batching**: 32 chunks per Ollama call (`akiip.embedding.batch-size`).
- **Done**: version `INDEXED`, job `SUCCEEDED` (`chunksIndexed` = vectors written), event `document.indexed.v1`.
- **Other models**: set `spring.ai.ollama.embedding.model`, `akiip.embedding.model-name` and
  `akiip.embedding.document-prefix` (empty for bge-m3). A model with a different vector size also needs a
  migration that changes `vector(768)`.

**Sample corpus**: 20 documents for a fictional payments platform (runbooks, postmortems, OpenAPI specs,
design docs, alert rules, a chat thread) in `samples/corpus`. Upload them all and wait for indexing:

```powershell
ollama list                                      # nomic-embed-text must be there
powershell -ExecutionPolicy Bypass -File samples\upload-corpus.ps1
```

Check the result:

```powershell
docker exec -it akiip-postgres psql -U akiip -d akiip -c "select v.status, count(*) from document_version v group by v.status;"
docker exec -it akiip-postgres psql -U akiip -d akiip -c "select count(*) as vectors, count(distinct ce.model) as models from chunk_embedding ce;"
```

Run the script a second time: every file comes back `duplicate` and nothing is re-embedded.

### 8. PII redaction + document delete (Day 9)

**Redaction.** Right after parsing, before anything is chunked, embedded or stored as parsed JSON,
personal data and secrets are replaced (`platform-commons`, `PiiRedactor`):

| Found | Becomes | How it's recognised |
|---|---|---|
| Card number | `<CARD:5d1e9a07:1111>` (last 4 kept) | 13-19 digits, issuer prefix, Luhn check |
| Aadhaar | `<AADHAAR:c5507a49>` | 12 digits, Verhoeff check digit |
| PAN | `<PAN:6b3c1745>` | `ABCPE1234F` format |
| UPI VPA / e-mail / phone | `<VPA:...>` / `<EMAIL:...>` / `<PHONE:...>` | patterns (+91 / Indian mobile numbers) |
| JWT, AWS key, GitHub token, `api_key=...`, `password: ...`, Bearer token, private key | `<SECRET:JWT>` etc. | patterns |

The 8 hex characters are a keyed hash (HMAC-SHA256, key `akiip.redaction.hmac-key`): the same customer
gets the same placeholder in every document, so incidents can still be linked, but nobody can turn it
back into the value. Error codes, timestamps, incident ids, URLs stay untouched (the 20-document corpus
has zero replacements). Only the raw upload in RustFS keeps the original. Counts (never values) are in
the parsed JSON (`redactions`) and in each chunk's metadata (`piiRedacted`).

Try it with fake data:

```powershell
curl.exe -H "Authorization: Bearer $token" -F "file=@samples\pii-demo-customer-escalation.txt" -F "docType=CHAT_THREAD" http://localhost:8082/api/v1/documents
docker exec -it akiip-postgres psql -U akiip -d akiip -c "select content, metadata from chunk where chunk_level = 'CHILD' order by created_at desc limit 1;"
```

**Delete** (platform admins only, e.g. carol):

```powershell
$admin = (Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/akiip/protocol/openid-connect/token -Body @{client_id='akiip-cli'; grant_type='password'; username='carol'; password='carol'}).access_token
Invoke-RestMethod -Method Delete http://localhost:8082/api/v1/documents/<documentId> -Headers @{ Authorization = "Bearer $admin" }
```

1. **Hide** (in the request, one transaction): document and versions `DELETED`, all chunks
   `is_latest = false`, unfinished jobs `CANCELLED`, event `document.deleted.v1`. It is out of search
   the moment the request returns (`202 Accepted`).
2. **Delete** (purge worker, group `akiip-purger`): chunk rows and their vectors, matching
   `embedding_cache` rows, the parsed JSON and the raw file (unless another document shares it) are removed.
   Document and version rows stay as an audit trail.

Deleting twice is harmless; another tenant gets `404`; uploading the same file again restores the
document as a new version.

### 9. Search: keyword + vector + fusion + rerank (Days 10-12)

`POST /api/v1/search` (query-service, port 8081) finds the chunks that best answer a question, only
from the caller's tenant, only current versions of non-deleted documents.

```
question -> redact PII -> keyword search (top 50) ---+
                       -> embed -> vector search (top 50) --+-> RRF fusion (top 50) -> reranker -> top 8
                                                                                     \-> retrieval_log row
```

| Step | How | Why |
|---|---|---|
| Keyword (Day 10) | PostgreSQL full-text search on `chunk.search_tsv` (generated column + GIN index, migration V4). Words are OR-ed and ranked with `ts_rank`; section path and detected error codes / alert names weigh more | Exact identifiers: `ERR-1042`, `U30`, `UpiSwitchTimeoutHigh` |
| Vector (Day 10) | Question embedded with `nomic-embed-text` (`search_query:` prefix), cosine distance on the HNSW index, pgvector iterative scans so filters never leave you with fewer than 50 rows | Meaning: "same refund twice" finds "paid twice" |
| Fusion (Day 11) | Reciprocal Rank Fusion, `score = sum 1/(60 + rank)` | The two scores are on different scales; ranks are not |
| Rerank (Day 12) | Cross-encoder `BAAI/bge-reranker-base` (Hugging Face TEI container) reads question + chunk together and scores 0..1 | Much better ordering; slow, so only for the 50 candidates |
| Abstain (Day 12) | Best rerank score below `akiip.search.abstain-below` (0.10) -> `"abstained": true` | Day 13 answers "not found" instead of guessing |

Personal data in the question is replaced exactly like in documents (same key), so asking about
`rahul.k@okaxis` still finds chunks containing its `<VPA:...>` placeholder; the real value never
reaches the model or the log.

**Start the reranker** (optional; the first start downloads ~1.1 GB):

```powershell
docker compose -f deploy/docker-compose/docker-compose.yml --profile rerank up -d
docker logs -f akiip-reranker          # wait for "Ready"
```

**Search** (start query-service; it needs Postgres, Ollama and a token from step 3):

```powershell
$body = '{"query": "ERR-1042 after a deployment"}'
Invoke-RestMethod -Method Post http://localhost:8081/api/v1/search -Headers @{ Authorization = "Bearer $token" } -ContentType "application/json" -Body $body | ConvertTo-Json -Depth 5
```

Optional fields: `"docTypes": ["RUNBOOK", "POSTMORTEM"]`, `"mode": "KEYWORD" | "VECTOR" | "HYBRID"`,
`"rerank": false` (return all fused candidates, Day 11 view), `"limit": 20`.

Every result shows how each stage ranked it: `keywordRank`, `vectorRank` (null = that method did not
find it), `fusedRank`, `rrfScore`, `rerankScore`. The response also has `reranked`, `rerankFallback`
(why the reranker was skipped), `abstained`, `warnings` and `timingsMs`.

| Something is down | What search does |
|---|---|
| Reranker stopped, slow (> 8 s) or failing | Fused order, `"reranked": false`, `rerankFallback` says why; skipped for 30 s after a failure |
| Ollama stopped | HYBRID: keyword results only + a warning. VECTOR: `503 search-unavailable` |
| PostgreSQL stopped | `503 database-unavailable` |

**Compare the stages** on 5 test questions (expected document's rank per stage):

```powershell
powershell -ExecutionPolicy Bypass -File samples\compare-search.ps1
```

**What was searched** (one row per search; query stored after redaction):

```powershell
docker exec -it akiip-postgres psql -U akiip -d akiip -c "select created_at, query_text, mode, keyword_hits, vector_hits, reranked, abstained, round(top_score::numeric, 3) as top, latency_ms from retrieval_log order by created_at desc limit 5;"
```

Tests: `mvn -pl query-service -am test` (unit tests for fusion, search flow and the reranker client;
search SQL and the API against a real PostgreSQL + pgvector in Docker, using ingestion-service's migrations).

### 10. Ask the LLM through Spring AI (Day 2, model: qwen3:4b)

```powershell
mvn -pl query-service spring-boot:run
curl.exe -H "Authorization: Bearer $token" "http://localhost:8081/api/v1/dev/ask?q=What%20is%20Apache%20Kafka%3F"
```

### Service ports

| Service | Port |
|---|---|
| query-service | 8081 |
| ingestion-service | 8082 |
| reranker (TEI, optional) | 8089 |

### Troubleshooting

| Symptom | Fix |
|---|---|
| `Could not find a valid Docker environment` (tests) | Start Docker Desktop and wait until it is running |
| `Connection refused: localhost:5433` | Start the compose stack; wait for postgres to be healthy |
| Port already in use | Change the left side of `ports:` in the compose file |
| `model "qwen3:4b"` or `"nomic-embed-text" not found` | `ollama pull qwen3:4b` / `ollama pull nomic-embed-text`; check with `ollama list` |
| Flyway `checksum mismatch` | An applied migration was edited. Add a new V2 instead; for a local reset: `docker compose -f deploy/docker-compose/docker-compose.yml down -v` |
| Eclipse shows red imports after pulling changes | Right-click project → Maven → Update Project (Alt+F5) |
| `401` even with a token | Token expired (30 min): get a new one. Or it came from another issuer: use `localhost:8180`, not `127.0.0.1` |
| `401` and log says it can't reach the issuer | Keycloak isn't running: start the compose stack |
| Login works but `/api/v1/me` gives `403 missing-tenant` | The token has no `tenant_id`: recreate Keycloak so the realm file is re-imported |
| `503 storage-unavailable` on upload | RustFS isn't running or the keys don't match: `docker compose -f deploy/docker-compose/docker-compose.yml up -d object-store` |
| `403 unknown-tenant` on upload | Your token's `tenant_id` has no row in `tenant`. The dev tenant is seeded by `db/dev/R__dev_seed.sql` when ingestion-service starts |
| `curl: (26) Failed to open/read local data` | The `-F "file=@..."` path is wrong; use a full path like `@C:\docs\runbook.md` |
| Uploads stay `QUEUED` forever | Redpanda isn't running (the relay logs `Outbox relay could not publish`): start the compose stack. Nothing is lost; they go out once Kafka is back |
| Job `FAILED` with "No text found" | The PDF is a scanned image without a text layer. OCR isn't supported yet |
| `rpk: command not found` | Run it inside the container: `docker exec -it akiip-redpanda rpk ...` |
| Version stuck at `PARSED` | The chunk worker failed: check the job's `errorSample` (`"stage": "CHUNK"`) and `document.parsed.v1.dlq` |
| Jobs `FAILED` with `"stage": "EMBED"` | Ollama isn't running or `nomic-embed-text` isn't pulled. Start Ollama, then re-upload (the cache keeps any work already done) |
| `/api/v1/dev/ask` answer starts with `<think>` | Shouldn't happen (it is stripped); check `akiip.llm.disable-thinking=true` in query-service |
| `DELETE /documents/{id}` returns 403 | Only the `platform-admins` group may delete: use carol's token, not alice's |
| A deleted document's files are still in RustFS | Look for `Purged document ...` in the ingestion-service log; failures go to `document.deleted.v1.dlq` |
| `/search` results have `"reranked": false` | Read `rerankFallback`. Usually the reranker isn't started (`--profile rerank`) or is still downloading the model (`docker logs akiip-reranker`) |
| Reranking always times out | CPU reranking of 50 chunks can take several seconds on a laptop: raise `akiip.rerank.timeout` or lower `akiip.search.candidates` |
| `/search` finds nothing for a word that is in a document | Only current versions of ACTIVE documents in your tenant are searched, and the document must be `INDEXED` (check its ingestion job) |
| `/search` gives `503 database-unavailable`, log says `column c.search_tsv does not exist` or `relation "retrieval_log" does not exist` | Restart ingestion-service once: it owns the database migrations, and V4/V5 add the search column and `retrieval_log` |
