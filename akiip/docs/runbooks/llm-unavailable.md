# Runbook: LLM errors or slow LLM

Alerts: `AkiipLlmErrors` (more than 20% of model calls fail for 5 min), `AkiipSlowLlm` (p95 above 90 s).
Service: llm-gateway-service (port 8083), model host Ollama (port 11434).

## Impact
Answers, briefings and postmortem drafts fail with `503 llm-unavailable` or time out. Search, documents, incidents
and tools keep working; briefings fall back to an LLM-free summary of similar incidents and documents.

## Diagnose
1. `curl http://localhost:11434/api/tags`: Ollama running? `ollama list` shows `qwen3:4b` and `nomic-embed-text`?
2. llm-gateway log: `status=ERROR` lines name the route and the cause (connection refused, model not found,
   timeout). `GET /api/v1/admin/usage` → errors and fallbacks per purpose.
3. Slow, not failing: several streams at once on a CPU queue behind each other (Ollama serves one request per model
   at a time by default). Grafana "LLM p95 latency by purpose" and "Tokens per minute".
4. Memory: Task Manager / `docker stats`. A swapping machine makes everything slow.
5. Containers (`--profile apps`) can't reach the host: from the container,
   `curl http://host.docker.internal:11434/api/tags`. On Windows set `OLLAMA_HOST=0.0.0.0` and restart Ollama.

## Mitigate
- Ollama down: start it (`ollama serve`) or restart the Ollama app; pull a missing model.
- Overloaded: lower `akiip.edge.llm-requests-per-minute` at the gateway; route REWRITE to a smaller model
  (`akiip.gateway.routes.REWRITE.model=qwen3:1.7b`); turn off `akiip.contextual.enabled` during bulk uploads;
  set `OLLAMA_NUM_PARALLEL=2` if memory allows.
- Quota errors (`429 quota-exceeded`) are not outages: raise `akiip.gateway.user-daily-tokens` / `akiip.gateway.tenant-daily-tokens` if the usage is legitimate.

## Verify
`akiip_llm_requests_total{status="ERROR"}` stops increasing; ask a question in the web app and watch it stream.
