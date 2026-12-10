# 0007. Tools through MCP, with risk tiers, four-eyes approval and a hash-chained audit log

Status: Accepted (Days 24-26)

## Context
The copilot is more useful if it can read live state (metrics, deploys, pods) and propose actions (restart a
deployment, open a ticket). An LLM deciding to restart production on its own is not acceptable.

## Decision
- Tools are served by MCP servers (JSON-RPC 2.0 over HTTP; `ops-mcp-server` here). `tool-execution-service` syncs
  their catalogue and is the only caller of `tools/call`.
- Risk tiers: 0 read-only (runs at once), 1 reversible write (runs after the requester confirms), 2 production change
  (needs approval by a member of the approver groups who is not the requester). Tier, enablement and groups are
  per tenant and editable by admins.
- Arguments are validated against the tool's JSON schema before anything runs; Idempotency-Key makes retries safe;
  pending actions expire (30 min).
- Every step (proposed, confirmed, approved, rejected, executed, failed) is appended to `audit_event`, where each row
  holds the SHA-256 of the previous row. A trigger forbids UPDATE and DELETE; `/api/v1/audit/verify` recomputes the
  chain.
- The answer model may only propose tools from the caller's visible catalogue; proposals become actions in the same
  workflow as manual requests.

## Consequences
- Nothing destructive happens without a human, and who approved what is provable after the fact.
- Tier-2 actions wait for a second person, which is slow at 3 a.m.; that trade-off is deliberate.
- The demo tools simulate writes (`k8s.restart_deployment`, `jira.create_ticket`); real ones go behind the same API.

## Alternatives considered
- Spring AI tool calling inside the query service: the model would invoke tools directly, with no approval step.
