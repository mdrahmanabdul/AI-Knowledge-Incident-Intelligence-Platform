# AKIIP

AI Knowledge and Incident Intelligence Platform: a Maven multi-module Spring Boot workspace.

## Requirements

- Java 21
- Maven 3.9+
- Docker Desktop (running): local stack + Testcontainers
- Ollama (native Windows install) with `ollama pull llama3.2:3b`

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

It stays `QUEUED` until the outbox relay and parser exist (Day 6+). In one database transaction the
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

### 5. Ask the LLM through Spring AI (Day 2)

```powershell
mvn -pl query-service spring-boot:run
curl.exe -H "Authorization: Bearer $token" "http://localhost:8081/api/v1/dev/ask?q=What%20is%20Apache%20Kafka%3F"
```

### Service ports

| Service | Port |
|---|---|
| query-service | 8081 |
| ingestion-service | 8082 |

### Troubleshooting

| Symptom | Fix |
|---|---|
| `Could not find a valid Docker environment` (tests) | Start Docker Desktop and wait until it is running |
| `Connection refused: localhost:5433` | Start the compose stack; wait for postgres to be healthy |
| Port already in use | Change the left side of `ports:` in the compose file |
| `model "llama3.2:3b" not found` | `ollama pull llama3.2:3b` |
| Flyway `checksum mismatch` | An applied migration was edited. Add a new V2 instead; for a local reset: `docker compose -f deploy/docker-compose/docker-compose.yml down -v` |
| Eclipse shows red imports after pulling changes | Right-click project → Maven → Update Project (Alt+F5) |
| `401` even with a token | Token expired (30 min): get a new one. Or it came from another issuer: use `localhost:8180`, not `127.0.0.1` |
| `401` and log says it can't reach the issuer | Keycloak isn't running: start the compose stack |
| Login works but `/api/v1/me` gives `403 missing-tenant` | The token has no `tenant_id`: recreate Keycloak so the realm file is re-imported |
| `503 storage-unavailable` on upload | RustFS isn't running or the keys don't match: `docker compose -f deploy/docker-compose/docker-compose.yml up -d object-store` |
| `403 unknown-tenant` on upload | Your token's `tenant_id` has no row in `tenant`. The dev tenant is seeded by `db/dev/R__dev_seed.sql` when ingestion-service starts |
| `curl: (26) Failed to open/read local data` | The `-F "file=@..."` path is wrong; use a full path like `@C:\docs\runbook.md` |
