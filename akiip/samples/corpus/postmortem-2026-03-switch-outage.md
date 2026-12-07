# Postmortem: UPI Switch Outage, 14 March 2026

Severity: SEV-1. Duration: 47 minutes. Customer impact: 38% of UPI collect requests failed.

## Summary
A configuration change reduced the adapter's TLS session cache to zero. Every request then performed a full TLS handshake with the switch, CPU rose to 100%, and requests timed out with ERR-1042 and HTTP 504.

## Timeline (IST)
- 18:02 Config change deployed to all adapter pods at once.
- 18:05 `UpiSwitchTimeoutHigh` fired.
- 18:20 On-call restarted pods (no effect: the config was still bad).
- 18:41 Change identified from the deploy log and rolled back.
- 18:49 Error rate back to normal.

## Root cause
A refactoring renamed `tls.session.cache.size` to `tls.sessionCacheSize`. The old key in the config was silently ignored and the default (0) applied.

## What went well
The alert fired within 3 minutes.

## What went wrong
- The change went to all pods at once instead of a canary.
- Restarting pods was tried before checking recent changes.

## Action items
1. Fail startup on unknown configuration keys (owner: Platform, due 30 April).
2. Canary deployments for the adapter (owner: Payments SRE).
3. Add "check recent deploys" as step 1 in the switch timeout runbook.
