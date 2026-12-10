# Runbook: the audit log hash chain is broken

Symptom: `GET /api/v1/audit/verify` (Admin → audit) returns `{"intact": false, "firstBrokenEventId": N}`.

## Why it matters
Every tool action (proposed, confirmed, approved, rejected, executed) is a row in `audit_event` holding the SHA-256
of the previous row. A trigger forbids UPDATE and DELETE. A broken chain means rows were changed or removed by
someone who bypassed the trigger (superuser, trigger disabled, restore from a partial backup). Treat it as a
security incident until proven otherwise.

## Do
1. Don't "fix" the rows. Take a copy first: `pg_dump -t audit_event akiip > audit-$(date +%F).sql`.
2. Look at the rows around `firstBrokenEventId`: `SELECT * FROM audit_event WHERE id BETWEEN N-2 AND N+2;`
   compare `prev_hash` of row N with `hash` of row N-1.
3. Was the trigger disabled? `SELECT tgenabled FROM pg_trigger WHERE tgname = 'trg_audit_append_only';` (`D` = disabled).
4. Check PostgreSQL logs and who had superuser access at that time; compare with the actions table
   (`tool_action`) and the MCP server logs to reconstruct what really ran.
5. Open an incident (severity by what the affected actions were) and inform security.

## Prevent
The application database user should not be the table owner or a superuser in production; ship the audit rows to
append-only storage (object lock) daily.
