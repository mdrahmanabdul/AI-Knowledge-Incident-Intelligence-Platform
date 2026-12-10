# Runbooks for operating AKIIP

The alert rules in `deploy/observability/prometheus/akiip-alerts.yml` link here. These files are plain Markdown on
purpose: upload them as `RUNBOOK` documents and AKIIP's own copilot cites them when AKIIP alerts on itself.

| Runbook | Alerts |
|---|---|
| [high-abstain-rate.md](high-abstain-rate.md) | AkiipHighAbstainRate, AkiipNegativeFeedbackSpike |
| [llm-unavailable.md](llm-unavailable.md) | AkiipLlmErrors, AkiipSlowLlm |
| [service-errors.md](service-errors.md) | AkiipServerErrors, AkiipSlowSearch |
| [ingestion-failures.md](ingestion-failures.md) | ingestion jobs FAILED, documents stuck in PARSING/CHUNKING/EMBEDDING |
| [audit-chain-broken.md](audit-chain-broken.md) | `/api/v1/audit/verify` returns `intact: false` |
