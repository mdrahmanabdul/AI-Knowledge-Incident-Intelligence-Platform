# UPI Switch Timeout Runbook

Owner: Payments SRE. Applies to the PayGrid UPI switch adapter (`upi-switch-adapter`).

## Symptoms
- Alert `alertname=UpiSwitchTimeoutHigh` fires when more than 2% of collect requests time out over 5 minutes.
- Customers see "payment pending"; the gateway returns HTTP 504 and logs ERR-1042.
- Issuer responses arrive with response code U30 after the 30 second deadline.

## Diagnosis
1. Open the "UPI Switch" dashboard and compare acquirer latency with issuer latency.
2. If only one issuer bank is slow, the problem is outside PayGrid: post in #payments-incidents and follow the bank escalation matrix.
3. If every bank is slow, check the adapter's connection pool: `paygrid_switch_pool_active` close to the maximum means the pool is exhausted.
4. Search adapter logs for `java.net.SocketTimeoutException` and for TLS handshake errors.

## Mitigation
- Restart one adapter pod at a time: `kubectl rollout restart deploy/upi-switch-adapter -n payments`.
- If the pool is exhausted, raise `switch.pool.max` from 200 to 300 temporarily and open a ticket to find the leak.
- Never retry collect requests manually: duplicate debits are possible. Use the reconciliation job instead.

## Escalation
Page the Payments SRE on-call. After 30 minutes without recovery, start a SEV-2 incident.
