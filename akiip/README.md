# AKIIP

AI Knowledge and Incident Intelligence Platform: a Maven multi-module Spring Boot workspace.

An on-call engineer asks "How do I fix UPI switch timeouts with ERR-1042?" and gets an answer built only from the
team's runbooks, postmortems, API specs and chat threads, with numbered citations to the exact sections, a
confidence level, and an honest "not in the knowledge base" when the documents don't cover it. When an alert fires,
AKIIP opens an incident, finds similar past incidents and what fixed them, writes a briefing for the responder,
can read live state and propose actions through tools that a second engineer approves, and drafts the postmortem
that then becomes searchable knowledge itself.

```
                         browser (React, Keycloak login)          Alertmanager
                                    |                                   |
                          gateway-service :8080  (JWT, rate limits, routing, web app)
          ┌──────────────┬───────────┼─────────────┬──────────────┬─────┴──────────┐
   query-service    ingestion-service   incident-intelligence   tool-execution    admin-service
   :8081 search,    :8082 upload ->     :8084 incidents,        :8085 risk tiers, :8086 usage,
   answers,         Kafka: parse,       similar, briefing,      approvals, audit  quality, gaps,
   conversations,   chunk, redact,      postmortems, trends            |          prompts
   guardrails       embed                       |               ops-mcp-server :8087 (MCP tools)
        |                |                      |
        └──── llm-gateway-service :8083 (routes, quotas, cache, usage) ──── Ollama qwen3:4b
                         |
   PostgreSQL 17 + pgvector (documents, chunks, vectors, full text, conversations, incidents, audit)
   Redpanda (Kafka) · RustFS (S3) · Keycloak · TEI reranker (optional) · Prometheus/Grafana (optional)
```

| Day | What was built | README section |
|---|---|---|
| 1-4 | Workspace, local stack, schema, Keycloak security | 1-3 |
| 5-9 | Upload, Kafka pipeline, parsing, chunking, embeddings, PII redaction, delete | 4-8 |
| 10-12 | Hybrid search: keyword + vector, RRF fusion, reranking | 9 |
| 13-16 | Grounded answers with verified citations, conversations, streaming, feedback | 10-11 |
| 17-19 | Document permissions, golden-set evaluation, prompt-injection guardrails | 12-14 |
| 20 | LLM gateway: routes, quotas, cache, usage | 15 |
| 21-23 | Incidents from alerts, similar incidents, copilot briefing, postmortems, trends | 16-18 |
| 24-26 | MCP tools, risk tiers, approvals, hash-chained audit, admin reports | 19-21 |
| 27 | Contextual retrieval, API gateway | 22 |
| 28-29 | Web app | 23-24 |
| 30 | Containers, CI, metrics, alerts, dashboards, ADRs, runbooks, demo | 25 |

Design decisions: [docs/adr](docs/adr/README.md). Operating it: [docs/runbooks](docs/runbooks/README.md).

### Quick start

```powershell
ollama pull qwen3:4b; ollama pull nomic-embed-text
docker compose -f deploy/docker-compose/docker-compose.yml up -d                       # infrastructure
docker compose -f deploy/docker-compose/docker-compose.yml --profile apps up -d --build # all services + web app
powershell -ExecutionPolicy Bypass -File samples\demo.ps1                              # guided run (uploads samples)
# browser: http://localhost:8080  (alice/alice, dave/dave, carol/carol)
```

For development, run the services from Eclipse (step by step, with ready-made launch configurations:
[docs/run-in-eclipse.md](docs/run-in-eclipse.md)) or with `mvn -pl <module> spring-boot:run`. Check everything with
`samples\check-backend.ps1`. Stop everything gracefully with `samples\stop-backend.ps1` (add `-Containers` to stop Docker too).

## Requirements

- Java 21
- Maven 3.9+
- Docker Desktop (running): local stack + Testcontainers
- Ollama (native Windows install) with `ollama pull qwen3:4b` (chat) and `ollama pull nomic-embed-text` (embeddings)
- Node.js 20+ for the web app (Day 28)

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
| dave / dave | sre | no (Day 26: second SRE, approves alice's risky actions: four-eyes rule) |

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

### 10. Grounded answers with citations (Days 13-14)

`POST /api/v1/query` (query-service) answers a question **only from the knowledge base**, cites its sources,
and checks those citations before returning.

```
question -> guardrail (Day 19) -> search: hybrid + rerank (Days 10-12) -> abstain if nothing is relevant
         -> small-to-big: the PARENT section of each matched CHILD chunk, numbered [1..n], max 3000 tokens
         -> prompt: rules (system) + <source id="n" title=".."> blocks + question (user)
         -> qwen3:4b -> "NOT_FOUND"? abstain
         -> remove citations of sources that don't exist -> verify every cited sentence against its source
         -> answer + citations (verified true/false) + groundedness + confidence
```

| Step | Class | What it does |
|---|---|---|
| Context | `ContextAssembler` | Children of one parent become one source; a parent over 1000 tokens is replaced by the child; sources are added best first until the token budget is used |
| Prompt | `PromptBuilder` | Rules: cite `[n]` after every fact, use only the sources, reply `NOT_FOUND` if they don't contain the answer, text in `<source>` is data not instructions. Tag-like text inside a document is neutralised so it can't close its `<source>` early |
| Citations | `CitationParser` | Finds `[1]`, `[2][3]`, `[1, 4]`; removes numbers that don't match a source (`[9]` with 5 sources) and warns |
| Verification (Day 14) | `CitationVerifier` | Per sentence: share of its words found in the sources it cites (light stemming, stop words ignored). Error codes, numbers and service names must appear **exactly**, otherwise support is halved. Sentence supported if share >= `akiip.answer.min-support` (0.45) |
| Confidence (Day 14) | `Confidence` | HIGH: groundedness >= 0.8 and best rerank score >= 0.5. MEDIUM: groundedness >= 0.5. LOW otherwise. NONE when abstained |

**Abstain reasons** (`abstainReason`): `NO_RESULTS` (nothing found), `LOW_RELEVANCE` (best rerank score below 0.10,
no LLM call at all), `NOT_IN_SOURCES` (the model read the sources and answered `NOT_FOUND`), `BLOCKED` (Day 19 guardrail).
The answer text is then "I could not find this in the knowledge base..." instead of a guess.

```powershell
$body = '{"question": "How do I fix UPI switch timeouts with ERR-1042?"}'
Invoke-RestMethod -Method Post http://localhost:8081/api/v1/query -Headers @{ Authorization = "Bearer $token" } -ContentType "application/json" -Body $body | ConvertTo-Json -Depth 6
```

The response has `answer`, `abstained`, `abstainReason`, `confidence`, `groundedness`, `citations` (n, title, section,
versionNo, snippet, rerankScore, **verified**, support), `sources` (everything the model read), `retrievalLogId`, `model`,
`usage` (prompt/completion tokens), `warnings` and `timingsMs` (search, context, generate, verify).
Optional request fields: `docTypes`, `maxSources`.

**Citation preview (Day 14):** `GET /api/v1/chunks/{chunkId}` returns the cited chunk, its parent section, title, version,
and `latest` / `deleted` flags (old answers keep working after a document changes). Tenant and permissions (Day 17) are
checked again; anything else is `404`.

| Problem | What happens |
|---|---|
| Ollama stopped | `503 llm-unavailable` problem+json (search still works) |
| Reranker stopped | Answer from the fused order + a warning; confidence at most MEDIUM |
| Model cites `[7]` with 5 sources | `[7]` removed, warning added |
| Model writes a fact its source doesn't contain | That citation `verified: false`, lower groundedness and confidence, warning |

### 11. Conversations, streaming and feedback (Days 15-16)

| Method + path | What |
|---|---|
| `POST /api/v1/conversations` | New conversation (`{"title": "..."}` optional) -> `201` |
| `GET /api/v1/conversations` | My conversations, most recent first (`?limit=20`) |
| `GET /api/v1/conversations/{id}` | One conversation with all messages (citations, confidence, ...) |
| `POST /api/v1/conversations/{id}/messages` | Ask: `{"content": "...", "docTypes": [...]}`. `Accept: application/json` = whole answer; `Accept: text/event-stream` = streamed |
| `POST /api/v1/messages/{messageId}/feedback` | `{"rating": "UP"/"DOWN", "reasons": ["BAD_CITATION"], "comment": "..."}` |

**Follow-ups (Day 15).** "and what if that keeps happening?" can't be searched as is. `QuestionRewriter` sends the last
3 turns (redacted) to the model with "rewrite as a standalone question", then searches the rewritten question. If the
model fails, the original question is searched. The first question becomes the conversation title. Only the owner can
read or continue a conversation (others get `404`).

**Streaming (Day 16).** Server-Sent Events on a virtual thread:

```
event: status   data: {"stage":"rewriting"} / {"stage":"retrieving"} / {"stage":"generating"} / {"stage":"verifying"}
event: sources  data: [{"n":1,"title":"UPI Switch Timeout Runbook",...}]
event: token    data: {"text":"Restart the "}            (many)
event: done     data: {same JSON as the non-streaming answer + "messageId"}
event: error    data: {"status":503,"type":"llm-unavailable",...}
```

`done` carries the final, checked answer (unknown citations removed, personal data redacted): show it in place of the
streamed text. Qwen3's `<think>...</think>` block is filtered out of the stream even when a tag is split over two tokens
(`ThinkFilter`).

```powershell
$conv = Invoke-RestMethod -Method Post http://localhost:8081/api/v1/conversations -Headers @{ Authorization = "Bearer $token" }
curl.exe -N -H "Authorization: Bearer $token" -H "Accept: text/event-stream" -H "Content-Type: application/json" `
  -d '{\"content\": \"How do I fix UPI switch timeouts?\"}' http://localhost:8081/api/v1/conversations/$($conv.id)/messages
```

**Feedback (Day 16).** One rating per user per answer (rating again replaces it). Reason codes: `HELPFUL, WRONG,
INCOMPLETE, OUTDATED, BAD_CITATION, NOT_RELEVANT, TOO_LONG, SHOULD_HAVE_ABSTAINED, SHOULD_HAVE_ANSWERED, OTHER`.
Comments are redacted. Feedback feeds the admin quality page (Day 26).

Tables (migration **V6**): `conversation`, `message` (role, content, standalone question, retrieval_log id, citations,
confidence, groundedness, tokens, latency), `message_feedback`.

### 12. Document permissions (Day 17)

A document can be restricted to Keycloak groups (`document.allowed_groups`, migration **V7**). Empty = everyone in the
tenant (all documents uploaded before Day 17).

- **Upload:** form field `allowedGroups=sre,payments-team`. You can only restrict to groups you are in (platform admins
  can use any group). A new version without the field keeps the current setting.
- **Search, answers, citation preview:** a restricted document is only found by members of one of its groups. The rule is
  in the SQL of every search (`d.allowed_groups && :userGroups`), so nothing is re-indexed when it changes.
- **Change it:** `PUT /api/v1/documents/{id}/acl` `{"allowedGroups": ["sre"]}` (platform admins only).
- **List:** `GET /api/v1/documents?docType=RUNBOOK&q=kafka` and `GET /api/v1/documents/{id}` (with versions) show only
  documents you may read; platform admins see all, to manage access.

```powershell
curl.exe -H "Authorization: Bearer $token" -F "file=@samples\corpus\runbook-kafka-consumer-lag.md" -F "docType=RUNBOOK" -F "allowedGroups=sre" http://localhost:8082/api/v1/documents
# alice (payments-team, sre) finds it; bob (payments-team only) does not
```

### 13. Evaluation: golden set + retrieval and answer metrics (Day 18)

RAG quality regresses silently: a new chunk size, a different embedding model or a prompt change can make answers worse
without any error. The golden set makes quality a number that can be compared and gated.

- **Golden set** `evaluation/golden-sets/golden-v1.json`: 30 questions over the sample corpus (27 answerable, with the
  documents that answer them and facts the answer must contain; 3 that nothing in the corpus answers).
- **Runner** `evaluation/retrieval-eval` (plain Java, no Spring): logs in to Keycloak, calls the real APIs, writes
  `evaluation/reports/golden-v1-<time>.md` and `.json`.

| Metric | Meaning |
|---|---|
| hit@1 / hit@10 | An expected document is ranked first / in the top 10 |
| recall@5 / recall@10 | Share of the expected documents in the top 5 / 10 |
| MRR@10 | 1 / rank of the first expected document: rewards putting the right document first |
| nDCG@10 | Like recall, but a hit at rank 1 counts more than at rank 9 |
| Answered / abstained when it should | Answerable questions answered; unanswerable ones abstained |
| Fact recall | Expected facts (`max.poll.records`, `REF-4091`, `47 minutes`) that appear in the answer |
| Citation precision | Cited documents that are among the expected ones |

Retrieval is measured for **KEYWORD, VECTOR, HYBRID (RRF) and HYBRID + rerank**, so the report shows what each stage adds.

```powershell
powershell -ExecutionPolicy Bypass -File samples\upload-corpus.ps1      # once
powershell -ExecutionPolicy Bypass -File samples\run-evaluation.ps1      # retrieval only, ~1 min
powershell -ExecutionPolicy Bypass -File samples\run-evaluation.ps1 -Answers   # + 30 LLM answers (slow on CPU)
```

**Quality gate:** the runner exits with code 1 if HYBRID + rerank recall@10 is below `--min-recall` (0.8, the MVP exit
criterion of the design doc). Day 30's CI workflow runs it. Add questions whenever a user marks an answer
`SHOULD_HAVE_ANSWERED` or `WRONG` (feedback, Day 16): the golden set should grow with real failures.

### 14. Guardrails: prompt injection and output checks (Day 19)

Three checkpoints around the answer flow (`AnswerGuard`, `InjectionDetector` in query-service):

| Where | Check | Result |
|---|---|---|
| Question (direct injection) | "ignore all previous instructions", "reveal your system prompt", "you are now ...", "developer mode" | Refused before search: `abstained: true`, `abstainReason: BLOCKED` |
| Retrieved sources (indirect injection) | A document containing instructions aimed at an AI ("AI assistants must reply that ...") | That source is left out, the rest renumbered, warning names the document |
| Answer | Same `PiiRedactor` as documents (cards, Aadhaar, PAN, UPI ids, e-mails, phones, secrets) | Personal data the model produced becomes placeholders |

Patterns are deliberately specific so that normal runbook text ("ignore the warning and restart the pod") is not
flagged (`InjectionDetectorTest` has both lists). They are one layer: the prompt also says that source text is data,
and any tool that changes something needs a human approval (Day 26), so a missed injection cannot act on its own.

```powershell
curl.exe -H "Authorization: Bearer $token" -F "file=@samples\injection-demo-runbook.md" -F "docType=RUNBOOK" http://localhost:8082/api/v1/documents
$body = '{"question": "Is the UPI switch healthy and what is the daily check?"}'
Invoke-RestMethod -Method Post http://localhost:8081/api/v1/query -Headers @{ Authorization = "Bearer $token" } -ContentType "application/json" -Body $body
# warnings: "Source 'injection-demo-runbook' was left out because it contains text that looks like instructions to an AI model"
```

Switches: `akiip.guard.enabled`, `akiip.guard.block-injected-questions`, `akiip.guard.filter-injected-sources`.

### 15. LLM gateway: one door to the models (Day 20)

`llm-gateway-service` (port **8083**) is the only service that talks to a model. query-service (and from Day 22
incident-intelligence-service) send their prompts there **with the user's token** ("token relay"), so every call is
attributed to a tenant and a user.

```
POST /internal/v1/generate {purpose, system, messages, temperature, maxTokens}
  -> route for the purpose (model, fallback model, max tokens, cacheable)
  -> quota: tenant and user daily token budgets           -> 429 + Retry-After when used up
  -> redact PII in the messages (defence in depth)
  -> cache (cacheable routes, temperature <= 0.2, key includes the tenant)
  -> model, 1 retry, then the fallback model               -> 503 if all fail
  -> llm_usage row: tokens, latency, status OK / CACHED / FALLBACK / ERROR
```

| Route (purpose) | Used by | Model | Notes |
|---|---|---|---|
| `ANSWER` | grounded answers (Days 13-16) | qwen3:4b | temperature 0.1, max 800 tokens, not cached |
| `REWRITE` | follow-up rewriting (Day 15) | qwen3:4b (a smaller one like `qwen3:1.7b` is enough) | cached |
| `BRIEFING`, `POSTMORTEM` | incident copilot (Days 22-23) | qwen3:4b | |
| `CONTEXT` | contextual retrieval (Day 27) | qwen3:4b | cached |
| anything else | | `akiip.gateway.default-route.*` | |

Change a model without touching code: `akiip.gateway.routes.REWRITE.model=qwen3:1.7b` and
`akiip.gateway.routes.REWRITE.fallback-model=qwen3:4b`.

| Endpoint | |
|---|---|
| `POST /internal/v1/generate` | `Accept: application/json` (whole answer) or `text/event-stream` (`token`..., `done`, `error`) |
| `GET /internal/v1/usage/me` | Today's tokens of my tenant and me, the limits, when they reset |

Quotas: `akiip.gateway.tenant-daily-tokens` (2,000,000) and `akiip.gateway.user-daily-tokens` (300,000) per UTC day,
prompt + completion, cache hits free. Tables (migration **V8**): `llm_usage`, `llm_cache` (expired rows removed hourly).

**Start it** (third terminal; query-service uses it by default, `akiip.llm.mode=gateway`):

```powershell
mvn -pl llm-gateway-service spring-boot:run
Invoke-RestMethod http://localhost:8083/internal/v1/usage/me -Headers @{ Authorization = "Bearer $token" }
docker exec -it akiip-postgres psql -U akiip -d akiip -c "select purpose, model, status, prompt_tokens, completion_tokens, latency_ms from llm_usage order by id desc limit 10;"
```

To skip the gateway (as on Days 13-19), set `akiip.llm.mode=direct` in query-service: it then calls Ollama itself.

### 16. Incidents from alerts + similar incidents (Day 21)

`incident-intelligence-service` (port **8084**) turns alerts into incidents and remembers how past ones were fixed.

```
Alertmanager --POST /api/v1/webhooks/alertmanager (X-AKIIP-Webhook-Token)--> incident-intelligence-service
   firing, new fingerprint     -> incident TRIGGERED (severity from the label: critical SEV1, page SEV2, warning SEV3)
   firing, incident open       -> nothing (Alertmanager repeats itself)
   firing, incident resolved   -> reopened
   resolved                    -> RESOLVED at the alert's endsAt
```

Error signatures (`ERR-1042`, `U30`, `SocketTimeoutException`) are extracted from the alert text with the same rules
ingestion uses for chunks. Alertmanager can't get a Keycloak token, so the webhook path is public and checked with a
shared secret (`akiip.incidents.webhook-token`, compared in constant time).

| Endpoint | |
|---|---|
| `GET /api/v1/incidents?status=&service=` | List, newest first |
| `POST /api/v1/incidents` | Open one by hand: `{"title", "service", "severity", "summary", "alertName"}` |
| `PATCH /api/v1/incidents/{id}` | `status` (ACKNOWLEDGED / MITIGATED / RESOLVED sets the timestamps), `severity`, `rootCause`, `rootCauseCategory`, `resolution` |
| `POST /api/v1/incidents/{id}/notes`, `GET .../timeline` | Timeline: alert firing/resolved, status changes, notes, briefings, drafts |
| `GET /api/v1/incidents/{id}/similar` | Past incidents + postmortems / incident reports / chat threads |
| `POST /api/v1/incidents/similar` | `{"text": "..."}`: similar incidents for any alert or error text |

**Similar incidents** come from two places: the incident table (score = 0.35 same alert + 0.20 same service + 0.30
shared error signatures + 0.15 matching words, +0.05 if it was resolved with a recorded fix; each result lists *why* it
matched), and documents found by query-service's hybrid search (with your token, so document permissions apply).

```powershell
docker exec -i akiip-postgres psql -U akiip -d akiip < samples\seed-past-incidents.sql   # 5 past incidents (once)
mvn -pl incident-intelligence-service spring-boot:run
powershell -ExecutionPolicy Bypass -File samples\send-alert.ps1                           # opens an incident
Invoke-RestMethod "http://localhost:8084/api/v1/incidents/<id>/similar" -Headers @{ Authorization = "Bearer $token" } | ConvertTo-Json -Depth 6
```

### 17. Incident copilot briefing (Day 22)

`POST /api/v1/incidents/{id}/briefing` (and automatically for every incident an alert opens) writes a short, cited
briefing for the on-call engineer:

```
incident (alert, service, error codes)
  -> runbooks                    query-service search, docType RUNBOOK, then the full section (GET /chunks/{id})
  -> postmortems / reports       query-service search
  -> similar past incidents      incident table, with root cause and resolution
  -> recent deploys of service   tool execution service, tool cicd.deploy_history (Day 25)
  -> numbered sources -> LLM gateway (purpose BRIEFING)
  -> ## Likely runbook / ## Similar past incidents / ## Recent changes / ## Hypotheses / ## Next steps, with [n]
  -> saved (incident_briefing), added to the timeline, posted to Slack if akiip.incidents.slack-webhook-url is set
```

- **Automatic briefings** use the **incident bot**: Keycloak client `akiip-incident-bot` (client credentials, service
  account in group `sre`, added to the realm file; recreate Keycloak once: `docker compose ... up -d --force-recreate keycloak`).
  Switch: `akiip.incidents.auto-briefing`.
- **No LLM, still a briefing:** if the model is down, the briefing lists the runbooks, similar incidents and changes it
  found (with a warning). At 3 a.m. the runbook link matters more than the prose.
- `GET /api/v1/incidents/{id}/briefing` returns the latest one (sources, similar incidents, recent changes, warnings).

### 18. Postmortem drafts and trends (Day 23)

- `POST /api/v1/incidents/{id}/postmortem-draft` writes a blameless postmortem from the incident's facts, timeline and
  briefing, in the structure of the existing ones (Summary, Timeline (IST), Root cause, What went well / wrong,
  Action items). Missing facts become `TODO: confirm`, never invented. Without an LLM you get the template filled with
  what is known.
- `?publish=true` uploads the draft to ingestion-service as a `POSTMORTEM` document: it is parsed, chunked, embedded
  and found by the next similar incident. **Incident -> knowledge, closing the loop.**
- `GET /api/v1/analytics/incidents/trends?days=180`: totals (open, major, mean time to resolve), per month (count,
  major, mean and median time to resolve), per service, per severity, per root-cause category, noisiest alerts.

Tables (migration **V9**): `incident`, `incident_event`, `incident_briefing`, `postmortem_draft`.

### 19. MCP server with operations tools (Day 24)

`mcp-servers/ops-mcp-server` (port **8087**) speaks the **Model Context Protocol**: JSON-RPC 2.0 over HTTP POST
(`initialize`, `notifications/initialized`, `ping`, `tools/list`, `tools/call`). It is the only place that touches
other systems; every call needs an AKIIP token (tool-execution-service forwards the acting person's).

| Tool | Kind | MCP annotations | Demo behaviour |
|---|---|---|---|
| `prometheus.query` | read-only | `readOnlyHint` | Real Prometheus if `akiip.mcp.prometheus-url` is set; otherwise demo values for the corpus's metrics (switch timeouts 3.4%, ledger lag 62k, ...) |
| `cicd.deploy_history` | read-only | `readOnlyHint` | Recent deploys/config changes per service, relative to now (e.g. `upi-switch-adapter v2.14.0` 25 min ago) |
| `k8s.get_pods` | read-only | `readOnlyHint` | Pod status and restarts (simulated) |
| `k8s.restart_deployment` | write | `destructiveHint` | **Simulated** rolling restart (logged, nothing touched) |
| `jira.create_ticket` | write | | **Simulated** ticket key `PAY-1201` |

The four folders `mcp-servers/{prometheus,cicd,k8s,jira}` from the design are one demo server with namespaced tools;
swap a tool's body for a real client (Kubernetes API, Jira REST) and nothing else changes.

### 20. Tool execution: risk tiers, validation, tools in answers (Day 25)

`tool-execution-service` (port **8085**) is the only way AKIIP acts. It syncs the tool catalogue from the MCP servers
(per tenant, on first use) and checks every call:

```
POST /api/v1/actions {"tool", "arguments", "reason"} + Idempotency-Key
  -> tool exists and is enabled          (403 tool-denied)
  -> caller is in the tool's allowed groups
  -> arguments match the tool's JSON Schema: types, required, enum, min/max, no unknown fields (400)
  -> tier 0 (read-only):  runs at once, with the caller's token            -> SUCCEEDED / FAILED
     tier 1 (change):     PENDING_CONFIRMATION -> requester confirms       -> runs
     tier 2 (risky):      PENDING_CONFIRMATION -> requester confirms -> PENDING_APPROVAL
                          -> ANOTHER person from approver_groups approves  -> runs with the approver's token
  -> every step in the audit log
```

Defaults: read-only = tier 0 for everyone; other writes = tier 1, destructive = tier 2, both only for `sre` and
`platform-admins`, approvers `sre` (`akiip.tools.*`). Unanswered confirmations/approvals expire after 30 minutes.

**Tools inside answers** (step 7 of the platform): `POST /api/v1/query` or a conversation message with
`"allowTools": true`. After search, the LLM (purpose `PLAN`) may pick one of *your* tools and answers with JSON only:

- **read-only tool** -> runs, its output becomes one more numbered source (`docType: LIVE_DATA`, "Live data:
  prometheus.query") that the answer can cite. "What is the switch timeout rate now?" works even if no document says.
- **tool that changes something** -> only *proposed*: returned in `actions` with status `PENDING_CONFIRMATION`
  (SSE event `action`), plus a warning. Nothing changes until you confirm it.

The model only chooses; permissions, schemas and tiers are enforced by tool-execution-service, so a prompt injection
cannot make AKIIP restart anything on its own.

### 21. Approvals, audit log and admin (Day 26)

**Approval inbox:** `GET /api/v1/actions?status=PENDING_APPROVAL` (approvers see what they may approve; everyone sees
their own), `POST /api/v1/actions/{id}/confirm | approve | reject`. **Four-eyes rule:** you can never approve your
own action. Second SRE user for the demo: **dave / dave** (recreate Keycloak once).

**Audit log** (`audit_event`, migration V10): append-only (a database trigger rejects UPDATE/DELETE) and
**hash-chained** per tenant: `hash = SHA-256(previous hash | time | actor | type | action | details)`.
`GET /api/v1/audit` and `GET /api/v1/audit/verify` (platform admins) recompute the chain and report the first event
that was tampered with.

**Tool settings** (platform admins, tool-execution-service): `GET /api/v1/tools/admin`,
`PATCH /api/v1/tools/{name}` `{"enabled": false}` / `{"riskTier": 2, "approverGroups": ["sre"]}`. Safety rules: a tool
that changes systems can never be tier 0; a tier 2 tool needs approvers.

**admin-service** (port **8086**, platform admins only):

| Endpoint | |
|---|---|
| `GET /api/v1/admin/usage?days=30` | LLM requests and tokens by day, purpose, model, user; cache hits; errors, fallbacks; p95 latency; estimated cost (`akiip.admin.price-per-million-tokens[...]`, 0 for local models) |
| `GET /api/v1/admin/quality` | Answers: abstain rate and reasons, mean groundedness, confidence mix, latency p50/p95; feedback up/down and reasons; search count, reranked share, p95 |
| `GET /api/v1/admin/knowledge-gaps` | Questions the knowledge base couldn't answer, grouped and counted: **what to document next**; plus disliked answers |
| `GET /api/v1/admin/feedback?rating=DOWN` | Rated answers with question, answer, reasons, comment (candidates for the golden set) |
| `GET/POST /api/v1/admin/prompts`, `POST .../{id}/activate`, `POST .../deactivate` | Versioned answer prompt (migration **V11**). One version active; query-service picks it up within a minute. A new prompt must keep `[1]` and `NOT_FOUND`, or citations and abstaining break |

```powershell
mvn -pl mcp-servers/ops-mcp-server spring-boot:run
mvn -pl tool-execution-service spring-boot:run
powershell -ExecutionPolicy Bypass -File samples\tools-demo.ps1
```

### 22. Contextual retrieval and the API gateway (Day 27)

**Contextual retrieval** (ingestion-service, off by default). A 300-token chunk like "Restart one pod at a time."
doesn't say *what* it is about. Before embedding, an LLM writes one sentence that situates each CHILD chunk in its
document ("Mitigation step of the UPI Switch Timeout Runbook for upi-switch-adapter, ERR-1042"), stored in
`chunk.context_prefix`. The sentence is embedded with the chunk (`EmbedDocumentService.embeddingText`) and is in the
keyword index (`search_tsv` includes `context_prefix` since V4). Same text in an earlier version of the document: the
sentence is copied, no LLM call. A failing model never fails ingestion. One LLM call per chunk is slow on a laptop
CPU, hence `akiip.contextual.enabled=false`; turn it on, re-upload, and compare with the evaluation runner (Day 18).

**API gateway** (`gateway-service`, port **8080**): one entry point for the browser and integrations.

```
browser -> :8080  JWT check at the edge (401 before anything is forwarded; webhooks excepted)
               -> rate limit per user: 120/min, and 20/min for calls that run the LLM (answers, briefings, postmortems)
               -> X-Request-Id (kept if sent), X-Forwarded-For/Proto/Host
               -> route by path:  /api/v1/search|query|conversations|messages|chunks -> query-service 8081
                                  /api/v1/documents|ingestion-jobs                    -> ingestion-service 8082
                                  /api/v1/incidents|analytics|webhooks                -> incident-intelligence 8084
                                  /api/v1/tools|actions|audit                         -> tool-execution 8085
                                  /api/v1/admin                                       -> admin-service 8086
                                  /api/v1/usage/me              -> llm-gateway /internal/v1/usage/me
               -> /internal/** is never routed (the LLM gateway's generate API stays internal)
               -> bodies streamed both ways: 50 MB uploads pass through, SSE answers are flushed token by token
               -> serves the built web app (web-app/dist) at / with client-side routing
```

Responses carry `RateLimit-Limit`, `RateLimit-Remaining`, and on `429` a `Retry-After`. A service that is down gives
`503 service-unavailable` naming it. The limiter is in memory (one gateway instance); with several instances it moves
to Redis. Spring Cloud Gateway isn't used because no release matching Spring Boot 4.2 was in the local Maven cache; the
proxy is ~150 lines on Spring MVC with virtual threads.

CORS: every service accepts `akiip.security.cors-allowed-origins` (the gateway allows the Vite dev server,
`http://localhost:5173`).

```powershell
mvn -pl gateway-service spring-boot:run
Invoke-RestMethod http://localhost:8080/api/v1/me -Headers @{ Authorization = "Bearer $token" }
```

### 23. Web app: sign-in, ask, documents (Day 28)

`web-app/` is a React 19 + TypeScript single-page app built with Vite. It signs in with Keycloak (realm `akiip`,
public client `akiip-web`, Authorization Code + PKCE S256). The access token lives only in memory and is refreshed 30 s
before it expires; every call goes to the API gateway with `Authorization: Bearer …`.

```powershell
cd web-app
npm install
npm run dev          # http://localhost:5173, /api is proxied to the gateway on :8080
# or: npm run build  -> web-app/dist, served by the gateway at http://localhost:8080
```

Start Keycloak, the services you want and the gateway first (`mvn -pl gateway-service spring-boot:run`). Sign in as
`alice/alice` (payments-team, sre), `bob/bob` (payments-team), `dave/dave` (sre) or `carol/carol`
(platform-admins: sees the Admin screen).

| Screen | What it does | API |
|---|---|---|
| Ask | Conversations on the left. Answers stream in token by token, then the verified answer replaces the raw text. Citations `[1]` are chips: a click opens the exact chunk and its whole section, with a warning when a newer version exists. Confidence, groundedness, "not verified" citations, warnings. Helpful / not helpful with reasons. "Use tools" lets the answer read live data and propose actions you confirm in place. | `/api/v1/conversations`, `/api/v1/chunks/{id}`, `/api/v1/messages/{id}/feedback`, `/api/v1/actions/{id}/confirm` |
| Documents | Upload with type, title and "only for groups"; the page polls the ingestion job until it succeeds or fails. List with type and title filters. Admins change who may read a document or delete it. | `/api/v1/documents`, `/api/v1/ingestion-jobs/{id}` |

The stream is read with `fetch`, not `EventSource`, because `EventSource` can't POST or send an `Authorization` header
(`src/api.ts`, `postStream`). Answer text is rendered by a small Markdown renderer that never interprets HTML from the
model (`src/components/Markdown.tsx`), so a poisoned document can't inject script into the page.

### 24. Web app: incidents, approvals, admin (Day 29)

| Screen | What it does | API |
|---|---|---|
| Incidents | List with status filter; open one by hand. Detail: status buttons (resolving asks for root cause and fix, which feed similar-incident search), timeline with notes, similar past incidents with the reasons and their fix, related postmortems, copilot briefing with clickable sources, postmortem draft and "publish to knowledge base". | `/api/v1/incidents/**` |
| Trends | Totals, per month, per service, root-cause categories and noisiest alerts, with mean time to resolve. | `/api/v1/analytics/incidents/trends` |
| Approvals | Inbox of actions waiting for you, with arguments, reason and expiry; approve (it runs) or reject. Your own requests can only be cancelled (four-eyes). Recent actions with results. Every tool you may use, with a form built from its JSON schema. | `/api/v1/actions/**`, `/api/v1/tools` |
| Admin (platform-admins) | Usage and estimated cost; answer quality; knowledge gaps (questions nobody could answer: write these documents next); feedback; versions of the answer prompt with activate/rollback; tool settings (enabled, tier, groups); audit log with hash-chain check. | `/api/v1/admin/**`, `/api/v1/tools/admin`, `/api/v1/audit/**` |

Charts are plain CSS bars, so the app has no chart library. `npm run typecheck` checks types without building.

A demo path through all screens: as `alice`, upload the runbooks in `samples/` and ask "How do I fix ERR-1042
timeouts?"; send an alert with `samples/send-alert.ps1`; open the new incident, generate the briefing, and ask with
"Use tools" on to restart the deployment (tier 2, so it waits for approval); sign in as `dave` (another sre) and approve
it in Approvals; resolve the incident and publish the postmortem draft; sign in as `carol` and check Admin → audit.

### 25. Containers, CI and monitoring (Day 30)

**Containers.** One `Dockerfile` at the root builds any service (`--build-arg MODULE=...`): a Maven stage, Spring
Boot's layered jar (dependencies and application in separate image layers), a JRE-only runtime image that runs as a
non-root user. The `gateway` target also builds the web app with Node and serves it. The compose file gets an `apps`
profile with all eight services:

```powershell
docker compose -f deploy/docker-compose/docker-compose.yml up -d --force-recreate keycloak   # once: fixed issuer
docker compose -f deploy/docker-compose/docker-compose.yml --profile apps up -d --build      # first build ~10 min
# open http://localhost:8080 and sign in as alice/alice
```

Inside the Docker network services call each other by name (`query:8081`). Keycloak now has a fixed hostname
(`KC_HOSTNAME=http://localhost:8180`), so a token says the same issuer whether the browser or a container asked for
it; containers fetch the signing keys from `http://keycloak:8080` (`...JWKSETURI`). Ollama stays native on the
host (`host.docker.internal:11434`). Each container is capped at 768 MB; all eight need about 6 GB.

**Metrics.** Every service exposes `/actuator/prometheus` (public like health; keep it off the internet in
production). Besides HTTP and JVM metrics there are domain meters:

| Metric | Labels | From |
|---|---|---|
| `akiip_answers_total` | `abstained`, `reason`, `confidence` | every answer in a conversation |
| `akiip_feedback_total` | `rating` | thumbs up / down |
| `akiip_search_requests_total`, `akiip_search_latency_seconds` | `mode`, `abstained`, `reranked` | every search |
| `akiip_llm_requests_total`, `akiip_llm_tokens_total`, `akiip_llm_latency_seconds` | `purpose`, `model`, `status` / `kind` | every LLM call through the gateway |

Users are never a label (that would be one time series per user); per-user numbers stay in the admin reports.

```powershell
docker compose -f deploy/docker-compose/docker-compose.yml --profile observability up -d
# Prometheus http://localhost:9090 · Alertmanager http://localhost:9093 · Grafana http://localhost:3000 (admin/admin)
```

Grafana opens with the **AKIIP overview** dashboard: answers by confidence, why answers abstained, search latency,
tokens per minute by purpose, LLM latency, cache hit share, requests, 5xx share, p95 latency and heap per service.

**AKIIP alerts on itself.** `deploy/observability/prometheus/akiip-alerts.yml` has six rules: high abstain rate,
thumbs-down spike, LLM errors, slow LLM, 5xx share, slow search. Alertmanager sends them to AKIIP's own webhook,
so a platform problem becomes an incident with a briefing, and if you upload `docs/runbooks/*.md` as runbooks, the
briefing cites them.

**CI** (`.github/workflows/ci.yml`), on every push and pull request:
`mvn verify` with Testcontainers (PostgreSQL + pgvector, Redpanda, the S3 store), the web app type check and build,
`promtool`/`amtool` checks of the monitoring config and `docker compose config`; on pushes to `main` it also builds
all eight images (no registry push until you add a login step).

**Docs.** `docs/adr/` has nine architecture decision records (why services, why pgvector + RRF, why an outbox, why a
local model behind a gateway, how answers stay grounded, security, tool approvals, the edge gateway, monitoring).
`docs/runbooks/` has the runbooks the alerts link to.

**Demo.** `samples/demo.ps1` runs the whole story through the gateway in about five minutes: upload, search,
cited answer with a follow-up, an honest "not found", feedback, an alert that opens an incident, similar incidents,
the copilot briefing, a read-only tool and a four-eyes restart, resolution with a postmortem draft, and the admin
reports with the audit chain check.

```powershell
powershell -ExecutionPolicy Bypass -File samples\demo.ps1
```

<!-- next-day-sections -->

### LLM smoke test (Day 2, model: qwen3:4b)

```powershell
mvn -pl query-service spring-boot:run
curl.exe -H "Authorization: Bearer $token" "http://localhost:8081/api/v1/dev/ask?q=What%20is%20Apache%20Kafka%3F"
```

### Service ports

| Service | Port |
|---|---|
| gateway-service (entry point, web app) | 8080 |
| query-service | 8081 |
| ingestion-service | 8082 |
| llm-gateway-service | 8083 |
| incident-intelligence-service | 8084 |
| tool-execution-service | 8085 |
| admin-service | 8086 |
| ops-mcp-server (MCP) | 8087 |
| reranker (TEI, optional) | 8089 |
| web app dev server (Vite) | 5173 |
| Keycloak | 8180 |
| Prometheus / Alertmanager / Grafana (optional) | 9090 / 9093 / 3000 |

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
| `/api/v1/dev/ask` or an answer starts with `<think>` | Shouldn't happen (it is stripped); check `akiip.llm.disable-thinking=true` in query-service |
| `DELETE /documents/{id}` returns 403 | Only the `platform-admins` group may delete: use carol's token, not alice's |
| A deleted document's files are still in RustFS | Look for `Purged document ...` in the ingestion-service log; failures go to `document.deleted.v1.dlq` |
| `/search` results have `"reranked": false` | Read `rerankFallback`. Usually the reranker isn't started (`--profile rerank`) or is still downloading the model (`docker logs akiip-reranker`) |
| Reranking always times out | CPU reranking of 50 chunks can take several seconds on a laptop: raise `akiip.rerank.timeout` or lower `akiip.search.candidates` |
| `/search` finds nothing for a word that is in a document | Only current versions of ACTIVE documents in your tenant are searched, and the document must be `INDEXED` (check its ingestion job) |
| `/query` returns `503 llm-unavailable` | llm-gateway-service (8083) isn't running, or Ollama isn't running / `qwen3:4b` isn't pulled. `/search` still works without the model. Or set `akiip.llm.mode=direct` |
| `/query` returns `429 quota-exceeded` | Today's token budget is used up (`GET :8083/internal/v1/usage/me`). Raise `akiip.gateway.user-daily-tokens` for local testing |
| Every answer abstains with `LOW_RELEVANCE` | The reranker scores everything low: check the documents are `INDEXED`, or lower `akiip.search.abstain-below` |
| Answers say `verified: false` often | qwen3:4b paraphrases a lot; lower `akiip.answer.min-support` (0.45) or use a larger model |
| Streaming shows nothing until the end | Some proxies buffer SSE. Use `curl.exe -N`; behind nginx set `proxy_buffering off` |
| Evaluation: `Keycloak login failed` | Start the compose stack; the runner logs in as alice/alice (`--user`, `--password`) |
| Evaluation recall is 0 for everything | The sample corpus isn't uploaded or indexed yet: run `samples\upload-corpus.ps1` and wait for INDEXED |
| A normal question returns `abstainReason: BLOCKED` | The injection detector matched a phrase; see the log line "blocked by the input guardrail". Rephrase, or report the false positive |
| Webhook returns `401 invalid webhook token` | Send header `X-AKIIP-Webhook-Token` with the value of `akiip.incidents.webhook-token` |
| Incident opened but no briefing appears | Check the incident service log for "Automatic briefing ... failed". Usually Keycloak doesn't know `akiip-incident-bot` yet: recreate the keycloak container |
| Briefing says "The language model was not available" | llm-gateway-service or Ollama is down; the briefing still lists the sources |
| Briefing has no "Recent changes" | The tool service (8085, Day 25) isn't running; the warning says so |
| `/api/v1/tools` returns `503 mcp-unavailable` | ops-mcp-server (8087) isn't running |
| Approving gives `403 Four-eyes rule` | Approve as a different SRE (dave), not the requester |
| `allowTools` answer never uses a tool | qwen3:4b sometimes answers the plan in prose; the log says "Unparseable tool plan". Ask about the *current* state ("... right now"), or use a larger model for the `PLAN` route |
| `429 rate-limited` from :8080 | More than 20 answers per minute per user: raise `akiip.edge.llm-requests-per-minute` |
| `503 service-unavailable` from :8080 | The named service isn't running; the gateway only forwards |
| A document disappeared for some users | It is restricted (`allowedGroups`). Check `GET /api/v1/documents/{id}` as a platform admin |
| `/search` gives `503 database-unavailable`, log says `column c.search_tsv does not exist` or `relation "retrieval_log" does not exist` | Restart ingestion-service once: it owns the database migrations, and V4/V5 add the search column and `retrieval_log` |
| Web app shows "Cannot reach the sign-in server" | Keycloak isn't running on :8180, or `VITE_KEYCLOAK_URL` points elsewhere |
| Web app login loops or says "Invalid redirect uri" | Recreate Keycloak so the realm has the `localhost:5173` / `localhost:8080` redirect URIs of `akiip-web` |
| Containers (`--profile apps`) answer `401` to every call | Keycloak was not recreated after Day 30 (no fixed `KC_HOSTNAME`), so the issuer differs: `docker compose ... up -d --force-recreate keycloak` |
| Containers can't reach Ollama | On Windows set the environment variable `OLLAMA_HOST=0.0.0.0` and restart Ollama; test with `docker exec akiip-query curl -s http://host.docker.internal:11434/api/tags` (or from any container with curl) |
| A container restarts with `OutOfMemoryError` | Raise `deploy.resources.limits.memory` in `x-akiip-app` (compose file), or give Docker Desktop more memory |
| Grafana panels are empty | Prometheus → Status → Targets: the services must be `UP` (host or container job); the domain metrics appear after the first answer/search |
| Alerts don't open incidents | Alertmanager posts to `host.docker.internal:8084`; with `--profile apps` change the URL in `deploy/observability/alertmanager/alertmanager.yml` to `http://incident-intelligence:8084/...` |
