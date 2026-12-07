# TLS Certificate Expiry Runbook

## Alert
`alert: TlsCertificateExpiringSoon` fires 14 days before expiry; `alert: TlsCertificateExpired` fires after expiry.

## Impact
An expired certificate on the partner gateway breaks every bank connection: clients see `SSLHandshakeException` and HTTP 502.

## Renewal steps
1. Find the certificate: the alert label `domain` names it.
2. Internal domains renew automatically through cert-manager. Check `kubectl describe certificate <name>`; a failing ACME challenge is the usual cause.
3. Partner-facing certificates are issued by the bank's CA and must be renewed by hand. Generate a CSR with the security team, submit it to the bank, and install the new certificate in the vault path `secret/gateway/partner-tls`.
4. Restart the gateway pods so they load the new certificate.

## Verify
`openssl s_client -connect partner-gw.paygrid.internal:443 -servername partner-gw.paygrid.internal | openssl x509 -noout -dates`
