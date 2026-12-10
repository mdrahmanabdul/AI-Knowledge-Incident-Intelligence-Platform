# Running the AKIIP backend from Eclipse

Eight Spring Boot services, started from Eclipse, on top of Docker containers (database, Kafka, file store, login)
and Ollama (the language model). Part A is done once; part B every time you start working.

Project folder: `C:\Users\abdul\OneDrive\Desktop\ProjectJobSwitch\Projects\akiip`

## Part A: one-time setup

**A1. Check the tools**
- Eclipse uses a JDK 21: Window → Preferences → Java → Installed JREs. A JDK 21 must be listed and ticked.
  If not: Add… → Standard VM → Directory = your JDK 21 folder → Finish → tick it → Apply and Close.
- Docker Desktop is installed.
- Ollama is installed. In PowerShell:
  ```powershell
  ollama pull qwen3:4b
  ollama pull nomic-embed-text
  ollama list          # both must be listed
  ```

**A2. Import the two modules added after your first import**
1. File → Import… → Maven → Existing Maven Projects → Next.
2. Root Directory: Browse… → choose the project folder above → Select Folder.
3. The list shows every `pom.xml`. The modules already in Eclipse are greyed out.
   Tick `/mcp-servers/ops-mcp-server/pom.xml` and `/evaluation/retrieval-eval/pom.xml` → Finish.

**A3. Let Maven download the new libraries**
1. In Project Explorer press Ctrl+A (select all projects) → right-click → Maven → Update Project… (Alt+F5).
2. Tick "Force Update of Snapshots/Releases" → OK.
3. Wait until "Building workspace" in the bottom-right corner disappears (a few minutes the first time).
4. Window → Show View → Problems: there must be no errors (warnings are fine).

**A4. Make the ready-made launch configurations appear**
Right-click the `akiip` project (the parent one) → Refresh (F5). The folder `eclipse/` holds nine launch
configurations. Check: Run → Run Configurations… shows
- under **Java Application**: `AKIIP 1 ingestion-service` … `AKIIP 8 gateway-service`
- under **Launch Group**: `AKIIP 0 start all services`

## Part B: every time

**B1. Start Docker Desktop** and wait until it says "Engine running".

**B2. Start the containers.** PowerShell:
```powershell
cd C:\Users\abdul\OneDrive\Desktop\ProjectJobSwitch\Projects\akiip
docker compose -f deploy/docker-compose/docker-compose.yml up -d
docker compose -f deploy/docker-compose/docker-compose.yml ps
```
Wait until `akiip-postgres` and `akiip-redpanda` show `(healthy)` (about 30-60 s).

Only the first time after the 30-day update, also run this once (it reloads users and login settings):
```powershell
docker compose -f deploy/docker-compose/docker-compose.yml up -d --force-recreate keycloak
```

**B3. Make sure Ollama is running**: its icon is in the system tray, or `ollama list` answers.

**B4. Start the eight services in Eclipse**
Run → Run Configurations… → Launch Group → `AKIIP 0 start all services` → Run.
(After the first time it is also in the drop-down arrow next to the green Run button.)

It starts `ingestion-service` first and waits until its console says `Started IngestionServiceApplication`
(it creates and updates the database tables), then starts the other seven, 4 seconds apart. Allow 1-2 minutes.

| # | Service | Port | Main class |
|---|---|---|---|
| 1 | ingestion-service | 8082 | `com.akiip.ingestion.IngestionServiceApplication` |
| 2 | llm-gateway-service | 8083 | `com.akiip.llmgatewayservice.LlmGatewayServiceApplication` |
| 3 | query-service | 8081 | `com.akiip.query.QueryServiceApplication` |
| 4 | ops-mcp-server | 8087 | `com.akiip.mcp.OpsMcpServerApplication` |
| 5 | tool-execution-service | 8085 | `com.akiip.toolexecutionservice.ToolExecutionServiceApplication` |
| 6 | incident-intelligence-service | 8084 | `com.akiip.incidentintelligenceservice.IncidentIntelligenceServiceApplication` |
| 7 | admin-service | 8086 | `com.akiip.adminservice.AdminServiceApplication` |
| 8 | gateway-service | 8080 | `com.akiip.gatewayservice.GatewayServiceApplication` |

If the launch group doesn't work, start them one by one in this order: Run → Run Configurations… →
`AKIIP 1 ingestion-service` → Run, wait for `Started IngestionServiceApplication` in the Console, then
`AKIIP 2` … `AKIIP 8`. Without the launch files: open each main class above in Project Explorer
(`<service>/src/main/java/...`) → right-click the file → Run As → Java Application.

**B5. Check that everything is up**
- Console view: the monitor icon ("Display Selected Console") switches between the eight consoles. Each one ends with
  `Tomcat started on port 808x` and `Started …Application in … seconds`.
- PowerShell, in the project folder:
  ```powershell
  powershell -ExecutionPolicy Bypass -File samples\check-backend.ps1
  ```
  It checks Docker, Ollama, Keycloak, all eight services and a call through the gateway, and prints the fix for
  anything that fails.

**B6. Use it**
- Browser: http://localhost:8080 → sign in as `alice` / `alice` (or `dave`/`dave`, admin `carol`/`carol`).
- The first time, load the 20 sample documents:
  `powershell -ExecutionPolicy Bypass -File samples\upload-corpus.ps1`
- Or run the guided tour of every feature: `powershell -ExecutionPolicy Bypass -File samples\demo.ps1`

## Part C: stopping

**Graceful (recommended)**, in PowerShell from the project folder:
```powershell
powershell -ExecutionPolicy Bypass -File samples\stop-backend.ps1              # the 8 services
powershell -ExecutionPolicy Bypass -File samples\stop-backend.ps1 -Containers  # the services, then Docker too
```
It logs in as the platform admin `carol` and calls `POST /actuator/shutdown` on each service, gateway first and
ingestion last. Each service stops taking new requests, lets running ones finish (up to 20 s), stops its Kafka
consumers and scheduled jobs, and closes its database connections. In Eclipse the consoles then show
`<terminated>` on their own. Containers keep their data; `up -d` starts them again.

**Eclipse's red Terminate button** (Console view, or Debug view → select all → Terminate) kills the JVM at once on
Windows: none of the steps above run. Nothing is lost (database writes are transactions, unsent events wait in the
outbox, Kafka redelivers unfinished messages), but answers being streamed are cut off and Kafka takes up to a minute
to notice the consumer is gone when you start again. Use it when a service hangs or `stop-backend.ps1` can't run
(Keycloak already stopped).

**Containers**: `docker compose -f deploy/docker-compose/docker-compose.yml stop` keeps all data. `down` removes the
containers but keeps the data volumes; `down -v` also deletes the data (database, documents, Keycloak users).

## When something goes wrong

| What you see (Eclipse console or Problems view) | Fix |
|---|---|
| `Port 808x was already in use` | That service is still running from before: Debug view → Terminate all, start again. Still busy: PowerShell `Get-NetTCPConnection -LocalPort 8082 \| Select OwningProcess`, then `Stop-Process -Id <that number>` |
| `Connection to localhost:5433 refused` | The containers aren't running: step B2 |
| `The import io.micrometer… cannot be resolved`, `Missing artifact`, red X on projects | Step A3 (Maven → Update Project with Force Update). Window → Preferences → Maven: "Offline" must be unticked |
| `Project 'ops-mcp-server' does not exist` | Step A2 |
| Launch configurations don't appear | Step A4 (refresh the `akiip` project) or start the main classes by hand (B4) |
| `Selection does not contain a main type` | Right-click the `…Application.java` file itself, not the project |
| `UnsupportedClassVersionError` or `release 21 not supported` | Step A1: Eclipse must use JDK 21 |
| Ingestion stops with `Flyway … checksum mismatch` | A migration file changed after it ran. Local reset (deletes local data): `docker compose -f deploy/docker-compose/docker-compose.yml down -v`, then B2 |
| Every API call returns `401` | Run the `--force-recreate keycloak` command in B2, then restart the services |
| Services start, but answers say the language model is unavailable | Ollama isn't running or a model is missing: step A1 / B3 |
| Uploaded documents stay `QUEUED` | Kafka isn't healthy: `docker compose -f deploy/docker-compose/docker-compose.yml ps`, restart `redpanda` |
| `stop-backend.ps1` says `refused to stop (HTTP 404)` | That service was started before the shutdown endpoint existed: Terminate it once in Eclipse; next time the script works |
| `java.lang.OutOfMemoryError` in one console | Raise `-Xmx` for that service: Run Configurations → that entry → Arguments → VM arguments |
