# Postmortem: Internal DNS Failure, 21 August 2026

Severity: SEV-2. Duration: 22 minutes.

## Summary
CoreDNS pods were scheduled on a single node that ran out of memory. Name resolution inside the cluster failed, services logged `UnknownHostException`, and calls between services failed with HTTP 503.

## Impact
Card authorisations kept working (they use IP-pinned connections), but UPI and refunds failed.

## Root cause
The CoreDNS deployment had no pod anti-affinity, so both replicas landed on the same node. The node was then overloaded by a batch job without memory limits.

## Fixes
- Anti-affinity and a PodDisruptionBudget for CoreDNS.
- NodeLocal DNSCache on every node.
- Memory limits are now mandatory (admission policy rejects pods without them).
- New alert `alertname=CoreDnsErrorsHigh`.
