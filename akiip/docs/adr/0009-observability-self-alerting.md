# 0009. Micrometer + Prometheus; the platform's own alerts become its incidents

Status: Accepted (Day 30)

## Context
AKIIP is itself a production service for on-call engineers. Its failure modes are specific: retrieval that finds
nothing, a model that errors or slows down, answers users reject.

## Decision
- Every service exposes `/actuator/prometheus` (Micrometer). Besides HTTP and JVM metrics, domain meters:
  `akiip_answers_total{abstained,reason,confidence}`, `akiip_feedback_total{rating}`,
  `akiip_search_requests_total`, `akiip_search_latency_seconds`, `akiip_llm_requests_total{purpose,model,status}`,
  `akiip_llm_tokens_total`, `akiip_llm_latency_seconds`. Users are never a label (unbounded cardinality); per-user
  figures stay in `llm_usage` and the admin reports.
- Alert rules (`deploy/observability/prometheus/akiip-alerts.yml`): high abstain rate, thumbs-down spike, LLM errors,
  slow LLM, 5xx share, slow search, each linked to a runbook in `docs/runbooks`.
- Alertmanager sends them to AKIIP's own Alertmanager webhook, so a platform problem opens an incident with a
  briefing that cites those runbooks: the product is tested by its own operations.
- Logs carry tenant and user (MDC); the gateway sets `X-Request-Id` and forwards it to the services.

## Consequences
- One Grafana dashboard ("AKIIP overview") shows quality and cost next to latency and errors.
- If incident-intelligence-service itself is down, its own alerts can't open incidents; Alertmanager should also
  notify a second channel (e-mail or Slack) in production.
- Distributed tracing (OpenTelemetry) is not set up yet; request ids are the correlation for now.
